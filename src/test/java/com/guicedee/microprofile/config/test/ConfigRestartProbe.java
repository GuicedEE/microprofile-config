package com.guicedee.microprofile.config.test;

import com.guicedee.client.services.IGuiceDiscovery;
import com.guicedee.client.utils.Discovery;
import com.guicedee.guicedinjection.GuiceContext;
import com.guicedee.microprofile.config.MicroProfileConfigContext;
import io.smallrye.config.ConfigSourceInterceptor;
import io.smallrye.config.ConfigSourceInterceptorContext;
import io.smallrye.config.ConfigSourceInterceptorFactory;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigProviderResolver;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.config.spi.ConfigBuilder;
import org.eclipse.microprofile.config.spi.ConfigProviderResolver;
import org.eclipse.microprofile.config.spi.ConfigSource;
import org.eclipse.microprofile.config.spi.Converter;

import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/**
 * Repeatable A/B restart fixture for the configuration lifecycle. It runs in its own JVM so that the
 * module-path, class-path, scan and SPI rows do not share static state. Every credential below is a fake
 * disposable value; the driver verifies none of them reach the process output.
 */
public class ConfigRestartProbe {
    /** Switches the restart SPI fixtures on, so other tests in the module never see them. */
    public static final class Fixture {
        static volatile boolean active;
        static volatile boolean failing;
        static volatile String generation = "";
        static volatile int ordinal;
        static final Map<String, List<Object>> sources = new java.util.concurrent.ConcurrentHashMap<>();
        static final Map<String, List<Object>> converters = new java.util.concurrent.ConcurrentHashMap<>();
        static final Map<String, List<Object>> interceptors = new java.util.concurrent.ConcurrentHashMap<>();
        static final AtomicInteger resolverGets = new AtomicInteger();
        static final AtomicInteger resolverReleases = new AtomicInteger();

        static void begin(String generation, int ordinal) {
            Fixture.generation = generation;
            Fixture.ordinal = ordinal;
            active = true;
        }

        static void track(Map<String, List<Object>> registry, Object instance) {
            registry.computeIfAbsent(generation, key -> new java.util.concurrent.CopyOnWriteArrayList<>())
                    .add(instance);
        }
    }

    public static class Index implements IGuiceDiscovery<Index> {
        public Collection<Class<?>> classes() {
            return List.of(RestartBean.class);
        }
    }

    /** Ordinary SPI source whose content and ordinal are fixed when SmallRye instantiates it. */
    public static class RestartSource implements ConfigSource {
        private final Map<String, String> values;
        private final int ordinal;
        private final String generation;

        public RestartSource() {
            generation = Fixture.generation;
            ordinal = Fixture.ordinal;
            if (Fixture.active && Fixture.failing) throw new IllegalStateException("fixture-source-failure");
            if (!Fixture.active) {
                values = Map.of();
                return;
            }
            values = generation.equals("B")
                    ? Map.of("restart.pair", "source-B", "restart.converted", "7")
                    : Map.of(
                            "restart.pair", "source-A",
                            "restart.removed", "present-A",
                            "restart.converted", "7",
                            "restart.secret", "FAKE-SECRET-SOURCE-A");
            Fixture.track(Fixture.sources, this);
        }

        public Map<String, String> getProperties() {
            return values;
        }

        public Set<String> getPropertyNames() {
            return values.keySet();
        }

        public String getValue(String name) {
            return values.get(name);
        }

        public String getName() {
            return "restart-source-" + generation;
        }

        public int getOrdinal() {
            return ordinal;
        }
    }

    public record Converted(String generation, int value) {}

    public static class RestartConverter implements Converter<Converted> {
        private final String generation = Fixture.generation;

        public RestartConverter() {
            if (Fixture.active) Fixture.track(Fixture.converters, this);
        }

        public Converted convert(String value) {
            return new Converted(generation, Integer.parseInt(value));
        }
    }

    public static class RestartInterceptorFactory implements ConfigSourceInterceptorFactory {
        public ConfigSourceInterceptor getInterceptor(ConfigSourceInterceptorContext context) {
            String generation = Fixture.generation;
            Object instance = new Object();
            if (Fixture.active) Fixture.track(Fixture.interceptors, instance);
            return new ConfigSourceInterceptor() {
                public ConfigValue getValue(ConfigSourceInterceptorContext next, String name) {
                    if (Fixture.active && name.equals("restart.intercepted"))
                        return ConfigValue.builder()
                                .withName(name)
                                .withValue("intercepted-" + generation)
                                .build();
                    return next.proceed(name);
                }
            };
        }
    }

    /** Child-first fixture whose class definition must be reclaimable once its cycle ends. */
    public static class LoaderSource implements ConfigSource {
        public Map<String, String> getProperties() {
            return Map.of("restart.loader", "loaded");
        }

        public Set<String> getPropertyNames() {
            return Set.of("restart.loader");
        }

        public String getValue(String name) {
            return name.equals("restart.loader") ? "loaded" : null;
        }

        public String getName() {
            return "restart-loader-source";
        }
    }

    public static class RestartBean {
        @ConfigProperty(name = "restart.pair", defaultValue = "none")
        public String pair;

        @ConfigProperty(name = "restart.removed")
        public Optional<String> removed;

        @ConfigProperty(name = "restart.profiled", defaultValue = "none")
        public String profiled;

        @ConfigProperty(name = "restart.converted", defaultValue = "0")
        public Converted converted;
    }

    static final class ChildFirst extends URLClassLoader {
        ChildFirst(URL[] urls, ClassLoader parent) {
            super(urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(LoaderSource.class.getName())) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> type = findLoadedClass(name);
                if (type == null) type = findClass(name);
                if (resolve) resolveClass(type);
                return type;
            }
        }
    }

    /** A non-SmallRye resolver that only delegates: GuicedEE cannot tell whether it owns a result. */
    static final class ForeignResolver extends ConfigProviderResolver {
        final SmallRyeConfigProviderResolver delegate = new SmallRyeConfigProviderResolver();

        public Config getConfig() {
            return delegate.getConfig();
        }

        public Config getConfig(ClassLoader loader) {
            Fixture.resolverGets.incrementAndGet();
            return delegate.getConfig(loader);
        }

        public ConfigBuilder getBuilder() {
            return delegate.getBuilder();
        }

        public void registerConfig(Config config, ClassLoader loader) {
            delegate.registerConfig(config, loader);
        }

        public void releaseConfig(Config config) {
            Fixture.resolverReleases.incrementAndGet();
            delegate.releaseConfig(config);
        }
    }

    /** A SmallRye subclass: ownership is detectable, so GuicedEE releases what it registered. */
    static final class CountingResolver extends SmallRyeConfigProviderResolver {
        @Override
        public io.smallrye.config.Config getConfig(ClassLoader loader) {
            Fixture.resolverGets.incrementAndGet();
            return super.getConfig(loader);
        }

        @Override
        public void releaseConfig(Config config) {
            Fixture.resolverReleases.incrementAndGet();
            super.releaseConfig(config);
        }
    }

    private static boolean classpath;

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        classpath = args[1].equals("classpath");
        System.setProperty("GUICEDEE_DISCOVERY_MODE", mode);
        System.setProperty("restart.caller", "caller-owned");
        System.setProperty("smallrye.config.locations", "jrt:/java.base/sun/net/www/content-types.properties");
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        var context = GuiceContext.instance();

        // Cycle A: high-ordinal SPI source beats the system property, develop profile, a removed-later value.
        write("restart.password=FAKE-PASSWORD-FILE-A\n%develop.restart.profiled=profile-develop\n"
                + "%qa.restart.profiled=profile-qa\nrestart.file=file-A\n");
        System.setProperty("mp.config.profile", "develop");
        System.setProperty("restart.pair", "sys-A");
        System.setProperty("restart.sysprop.secret", "FAKE-SECRET-SYSPROP-A");
        Fixture.begin("A", 500);
        Generation a = cycle(context, "A", original);
        require(a.config.getValue("restart.pair", String.class).equals("source-A"), "A: source must outrank system property");
        require(a.bean.pair.equals("source-A") && a.bean.removed.equals(Optional.of("present-A")), "A: injected values");
        require(a.bean.profiled.equals("profile-develop"), "A: develop profile");
        require(a.config.getValue("restart.password", String.class).equals("FAKE-PASSWORD-FILE-A"), "A: filesystem value");
        require(a.config.getValue("restart.intercepted", String.class).equals("intercepted-A"), "A: interceptor override");
        require(a.bean.converted.generation().equals("A") && a.bean.converted.value() == 7, "A: converter generation");
        require(a.config.getValue("restart.file", String.class).equals("file-A"), "A: file source");
        require(Fixture.sources.get("A") != null && Fixture.converters.get("A") != null, "A: SPI instances created");
        require(Set.copyOf(a.sources).stream().anyMatch(s -> s.getName().equals("restart-source-A")), "A: source listed");
        afterDestroy(context, "A", a);

        // Cycle B: precedence flips (source ordinal below the system property), qa profile, removed properties.
        write("restart.file.b=file-B\n%develop.restart.profiled=stale-develop\n%qa.restart.profiled=profile-qa\n"
                + "restart.pair=file-B\n");
        System.setProperty("mp.config.profile", "qa");
        System.setProperty("restart.pair", "sys-B");
        System.clearProperty("restart.sysprop.secret");
        Fixture.begin("B", 50);
        Generation b = cycle(context, "B", original);
        require(b.config != a.config && b.sr != a.sr, "B: a new configuration generation");
        require(b.config.getValue("restart.pair", String.class).equals("sys-B"), "B: system property must now outrank the source");
        require(b.bean.pair.equals("sys-B") && b.bean.removed.isEmpty(), "B: injected values and removed property");
        require(b.bean.profiled.equals("profile-qa"), "B: qa profile");
        require(b.config.getOptionalValue("restart.password", String.class).isEmpty(), "B: removed credential must not survive");
        require(b.config.getOptionalValue("restart.secret", String.class).isEmpty(), "B: removed source credential survived");
        require(b.config.getOptionalValue("restart.sysprop.secret", String.class).isEmpty(), "B: cleared property survived");
        require(b.config.getOptionalValue("restart.file", String.class).isEmpty(), "B: old file value survived");
        require(b.config.getValue("restart.file.b", String.class).equals("file-B"), "B: new file value");
        require(b.config.getValue("restart.intercepted", String.class).equals("intercepted-B"), "B: interceptor generation");
        require(b.bean.converted.generation().equals("B"), "B: converter rediscovered, not retained");
        require(Collections.disjoint(identity(Fixture.sources.get("A")), identity(Fixture.sources.get("B"))), "SPI sources shared between cycles");
        require(Collections.disjoint(identity(Fixture.converters.get("A")), identity(Fixture.converters.get("B"))), "Converters shared between cycles");
        require(Collections.disjoint(identity(Fixture.interceptors.get("A")), identity(Fixture.interceptors.get("B"))), "Interceptors shared between cycles");
        // The A snapshot is a retained object only through this probe; it was not rewritten by B.
        require(a.config.getValue("restart.removed", String.class).equals("present-A"), "A snapshot mutated by B");
        require(a.config.getValue("restart.intercepted", String.class).equals("intercepted-A"), "A interceptor mutated by B");
        afterDestroy(context, "B", b);

        // Cycle C: A's inputs again. No hysteresis from B.
        write("restart.password=FAKE-PASSWORD-FILE-A\n%develop.restart.profiled=profile-develop\n"
                + "%qa.restart.profiled=profile-qa\nrestart.file=file-A\n");
        System.setProperty("mp.config.profile", "develop");
        System.setProperty("restart.pair", "sys-A");
        Fixture.begin("A", 500);
        Generation c = cycle(context, "A", original);
        require(c.config != a.config && c.config != b.config, "C: generations must differ");
        require(c.bean.pair.equals("source-A") && c.bean.removed.equals(Optional.of("present-A")), "C: back to A values");
        require(c.config.getOptionalValue("restart.file.b", String.class).isEmpty(), "C: B value survived");
        afterDestroy(context, "C", c);
        require("caller-owned".equals(System.getProperty("restart.caller")), "Caller-owned system property was changed");
        require("sys-A".equals(System.getProperty("restart.pair")), "Caller-owned override was changed");

        // Failure rollback and recovery: sources that cannot be built or parsed must leave nothing behind.
        failedStartup(context, original);

        // Class loader reclamation: a cycle whose provider class is defined by a throwaway loader. Everything
        // GuicedEE and Config own must be collectable once the cycle ends.
        Reclaim reclaim = loaderCycle(context, original);
        require(collected(reclaim.config), "Destroyed configuration generation is still reachable");
        require(collected(reclaim.source), "Config source instance from a destroyed cycle is still reachable");
        if (collected(reclaim.loader)) {
            System.out.println("CLASSLOADER_RECLAIMED");
        } else {
            require(vertxRetainsStoppedRuntime(), "Cycle class loader is retained outside Vert.x state");
            System.out.println("CLASSLOADER_PINNED_BY_STOPPED_VERTX_RUNTIME");
        }

        // Custom resolvers.
        resolvers(context, original);

        // A scan to SPI switch inside one JVM resets the configurator-owned scanning flags.
        if (!classpath && mode.equals("scan")) {
            System.setProperty("GUICEDEE_DISCOVERY_MODE", "spi");
            Fixture.begin("A", 500);
            Generation d = cycle(context, "A", original);
            require(context.getScanner() == null, "SPI cycle after scan kept the ClassGraph scanner");
            require(d.bean.pair.equals("source-A"), "SPI cycle after scan lost the SPI-registered bean");
            afterDestroy(context, "D", d);
        }
        System.out.println("CONFIG_RESTART_OK " + mode);
    }

    private record Generation(Config config, SmallRyeConfig sr, RestartBean bean, List<ConfigSource> sources) {}

    private static Generation cycle(GuiceContext<?> context, String label, ClassLoader loader) throws Exception {
        Thread.currentThread().setContextClassLoader(loader);
        var injector = context.inject();
        awaitStartup(context);
        var config = injector.getInstance(Config.class);
        var sr = MicroProfileConfigContext.getConfig();
        require(config == sr && ConfigProvider.getConfig() == sr, label + ": one shared generation");
        var bean = injector.getInstance(RestartBean.class);
        var sources = new ArrayList<ConfigSource>();
        sr.getConfigSources().forEach(sources::add);
        return new Generation(config, sr, bean, sources);
    }

    private static void afterDestroy(GuiceContext<?> context, String label, Generation generation) {
        context.destroy();
        require(MicroProfileConfigContext.getConfig() == null, label + ": configuration retained after destroy");
        require(context.existingInjector().isEmpty(), label + ": injector retained after destroy");
        var resolver = (SmallRyeConfigProviderResolver) ConfigProviderResolver.instance();
        try {
            resolver.get(Thread.currentThread().getContextClassLoader());
            throw new AssertionError(label + ": GuicedEE-owned registration retained after destroy");
        } catch (IllegalArgumentException expected) {
            // released
        }
        // The destroyed generation is only reachable through this object; it must be a different instance next time.
        require(generation.config != null, label);
        // A second destroy, and a destroy of a stand-alone hook, must not disturb anything.
        context.destroy();
        new MicroProfileConfigContext().onDestroy();
        require(MicroProfileConfigContext.getConfig() == null, label + ": repeated destroy resurrected configuration");
    }

    private static void failedStartup(GuiceContext<?> context, ClassLoader original) throws Exception {
        // Failure one, in every discovery mode: an SPI source that cannot be built. Nothing may be registered.
        Fixture.begin("A", 500);
        Fixture.failing = true;
        try {
            expectStartupFailure(context, "fixture-source-failure");
        } finally {
            Fixture.failing = false;
        }
        requireNoRegistration("failing source", Thread.currentThread().getContextClassLoader());
        recover(context, original, "after failing source");

        // Failure two, SPI mode only: location sources (application.properties, META-INF files) come from the
        // ClassGraph scope in scan mode, so a class loader that adds a malformed file only matters in SPI mode.
        if (!Discovery.isSpiOnly()) return;
        Path bad = Files.createDirectories(Path.of("bad/META-INF"));
        Files.writeString(bad.resolve("microprofile-config.properties"),
                "restart.ok=1\nrestart.password=FAKE-PASSWORD-MALFORMED\\uZZ\n");
        try (var loader = new URLClassLoader(new URL[] {Path.of("bad").toUri().toURL()}, original)) {
            Thread.currentThread().setContextClassLoader(loader);
            Fixture.begin("A", 500);
            String chain = expectStartupFailure(context, "microprofile-config.properties");
            require(chain.contains("line 2"), "Failure did not locate the line: " + chain);
            requireNoRegistration("malformed source", loader);
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
        recover(context, original, "after malformed source");
    }

    /** Starts, expects failure, and verifies the rollback left nothing behind. Returns the failure chain. */
    private static String expectStartupFailure(GuiceContext<?> context, String expected) {
        Throwable failure = null;
        try {
            context.inject();
            awaitStartup(context);
        } catch (Throwable thrown) {
            failure = thrown;
        }
        require(failure != null, "Startup did not fail: " + expected);
        StringBuilder chain = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) chain.append(t).append('\n');
        require(chain.toString().contains(expected), "Failure did not mention " + expected + ": " + chain);
        require(!chain.toString().contains("FAKE-"), "Failure message leaked a configuration value");
        require(MicroProfileConfigContext.getConfig() == null, "Failed startup retained configuration");
        require(context.existingInjector().isEmpty(), "Failed startup retained injector");
        return chain.toString();
    }

    private static void requireNoRegistration(String label, ClassLoader loader) {
        var resolver = (SmallRyeConfigProviderResolver) ConfigProviderResolver.instance();
        try {
            resolver.get(loader);
            throw new AssertionError(label + ": a failed startup left a registered configuration");
        } catch (IllegalArgumentException expected) {
            // nothing was registered
        }
    }

    private static void recover(GuiceContext<?> context, ClassLoader original, String label) throws Exception {
        write("restart.file=file-after-failure\n");
        Fixture.begin("B", 50);
        Generation recovered = cycle(context, "R", original);
        require(recovered.config.getValue("restart.file", String.class).equals("file-after-failure"), "Recovery value " + label);
        require(recovered.config.getOptionalValue("restart.ok", String.class).isEmpty(), "Malformed source survived the failure " + label);
        require(recovered.config.getOptionalValue("restart.password", String.class).isEmpty(), "Credential survived the failure " + label);
        afterDestroy(context, "R", recovered);
    }

    private record Reclaim(WeakReference<ClassLoader> loader, WeakReference<Object> config, WeakReference<Object> source) {}

    private static Reclaim loaderCycle(GuiceContext<?> context, ClassLoader original) throws Exception {
        Path jar = Path.of("loader.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry(LoaderSource.class.getName().replace('.', '/') + ".class"));
            try (InputStream in = ConfigRestartProbe.class.getResourceAsStream("ConfigRestartProbe$LoaderSource.class")) {
                out.write(in.readAllBytes());
            }
            out.closeEntry();
            out.putNextEntry(new JarEntry("META-INF/services/" + ConfigSource.class.getName()));
            out.write((LoaderSource.class.getName() + "\n").getBytes());
            out.closeEntry();
        }
        var loader = new ChildFirst(new URL[] {jar.toUri().toURL()}, original);
        WeakReference<Object> config;
        WeakReference<Object> source;
        try {
            Fixture.begin("B", 50);
            Thread.currentThread().setContextClassLoader(loader);
            var injector = context.inject();
            awaitStartup(context);
            var current = MicroProfileConfigContext.getConfig();
            require(current.getValue("restart.loader", String.class).equals("loaded"), "Loader source not discovered");
            var loaderSource = java.util.stream.StreamSupport.stream(current.getConfigSources().spliterator(), false)
                    .filter(s -> s.getClass().getClassLoader() == loader)
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("Loader source not defined by the cycle loader"));
            require(injector.getInstance(Config.class) == current, "Config injection");
            config = new WeakReference<>(current);
            source = new WeakReference<>(loaderSource);
        } finally {
            try {
                context.destroy();
            } finally {
                Thread.currentThread().setContextClassLoader(original);
                loader.close();
            }
        }
        require(MicroProfileConfigContext.getConfig() == null, "Loader cycle retained configuration");
        return new Reclaim(new WeakReference<>(loader), config, source);
    }

    private static boolean collected(WeakReference<?> reference) throws InterruptedException {
        for (int attempt = 0; attempt < 40 && reference.get() != null; attempt++) {
            System.gc();
            Thread.sleep(100);
        }
        return reference.get() == null;
    }

    /**
     * Older Vert.x runtimes keep the closed instance in {@code VertXPreStartup.starting}, and its timer thread
     * remembers the class loader that was current when it was created. That is a Vert.x-owned retention.
     */
    private static boolean vertxRetainsStoppedRuntime() {
        try {
            var field = com.guicedee.vertx.spi.VertXPreStartup.class.getDeclaredField("starting");
            field.setAccessible(true);
            return field.get(null) != null;
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return false;
        }
    }

    private static void resolvers(GuiceContext<?> context, ClassLoader original) throws Exception {
        ConfigProviderResolver standard = ConfigProviderResolver.instance();
        try {
            // A SmallRye subclass: acquire on start, release on destroy, a fresh generation each time.
            ConfigProviderResolver.setInstance(new CountingResolver());
            Fixture.resolverGets.set(0);
            Fixture.resolverReleases.set(0);
            write("restart.file=resolver-A\n");
            Fixture.begin("A", 500);
            Generation first = cycle(context, "S1", original);
            require(Fixture.resolverGets.get() >= 1, "Custom SmallRye resolver was bypassed");
            afterDestroy(context, "S1", first);
            require(Fixture.resolverReleases.get() == 1, "Custom SmallRye resolver registration not released: " + Fixture.resolverReleases);
            write("restart.file.b=resolver-B\n");
            Fixture.begin("B", 50);
            Generation second = cycle(context, "S2", original);
            require(second.config != first.config, "Custom SmallRye resolver served a stale generation");
            require(second.config.getOptionalValue("restart.file", String.class).isEmpty(), "Custom SmallRye resolver kept removed value");
            afterDestroy(context, "S2", second);
            require(Fixture.resolverReleases.get() == 2, "Second custom registration not released");

            // A foreign resolver owns its own caching. GuicedEE reads through it and never releases for it.
            var foreign = new ForeignResolver();
            ConfigProviderResolver.setInstance(foreign);
            Fixture.resolverGets.set(0);
            Fixture.resolverReleases.set(0);
            write("restart.file=foreign-A\n");
            Fixture.begin("A", 500);
            Thread.currentThread().setContextClassLoader(original);
            var injector = context.inject();
            awaitStartup(context);
            var firstForeign = MicroProfileConfigContext.getConfig();
            require(firstForeign.getValue("restart.file", String.class).equals("foreign-A"), "Foreign resolver value");
            context.destroy();
            require(MicroProfileConfigContext.getConfig() == null, "Foreign resolver: configuration retained after destroy");
            require(Fixture.resolverReleases.get() == 0, "Foreign resolver registration was released by GuicedEE");
            require(foreign.getConfig(original) == firstForeign, "Foreign resolver caching changed: update the documented limitation");
            // Unsupported: the foreign resolver's own cache outlives the GuicedEE lifecycle. Release it explicitly.
            foreign.releaseConfig(firstForeign);
            write("restart.file.b=foreign-B\n");
            Fixture.begin("B", 50);
            injector = context.inject();
            awaitStartup(context);
            var secondForeign = MicroProfileConfigContext.getConfig();
            require(secondForeign != firstForeign, "Foreign resolver released explicitly, yet generation was reused");
            require(secondForeign.getOptionalValue("restart.file", String.class).isEmpty(), "Foreign resolver kept removed value");
            context.destroy();
            foreign.releaseConfig(secondForeign);
        } finally {
            Thread.currentThread().setContextClassLoader(original);
            ConfigProviderResolver.setInstance(standard);
        }
    }

    private static List<Object> identity(List<Object> values) {
        require(values != null && !values.isEmpty(), "Fixture generation was never instantiated");
        Set<Object> set = Collections.newSetFromMap(new IdentityHashMap<>());
        set.addAll(values);
        return new ArrayList<>(set);
    }

    private static void write(String content) throws Exception {
        Files.createDirectories(Path.of("config"));
        Files.writeString(Path.of("config/application.properties"), content);
    }

    private static void awaitStartup(GuiceContext<?> context) throws Exception {
        context.getLoadingFinished().toCompletionStage().toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
