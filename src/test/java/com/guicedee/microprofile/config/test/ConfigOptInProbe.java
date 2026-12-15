package com.guicedee.microprofile.config.test;

import com.google.inject.Key;
import com.google.inject.Inject;
import com.google.inject.TypeLiteral;
import com.google.inject.name.Names;
import com.guicedee.client.services.IGuiceDiscovery;
import com.guicedee.client.IGuiceContext;
import com.guicedee.guicedinjection.GuiceContext;
import com.guicedee.microprofile.config.MicroProfileConfigContext;
import io.smallrye.config.SmallRyeConfig;
import jakarta.inject.Provider;
import org.eclipse.microprofile.config.inject.ConfigProperties;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.config.spi.ConfigSource;
import org.eclipse.microprofile.config.spi.Converter;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;
import org.eclipse.microprofile.config.spi.ConfigProviderResolver;
import java.nio.file.Files;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Real config integration, activated only by adding the config module and its SPI providers. */
public class ConfigOptInProbe {
    public static class Index implements IGuiceDiscovery<Index> {
        public Collection<Class<?>> classes() {
            return List.of(ConfigTest.class, BindingCases.class, MappedConfig.class);
        }
    }

    public static class Source implements ConfigSource {
        public Map<String, String> getProperties() {
            return Map.of("config.source.spi", "from-spi", "config.converted", "123");
        }

        public Set<String> getPropertyNames() {
            return getProperties().keySet();
        }

        public String getValue(String name) {
            return getProperties().get(name);
        }

        public String getName() {
            return "fixture-spi-source";
        }
    }

    public record Converted(int value) {}

    public static class ValueConverter implements Converter<Converted> {
        public Converted convert(String value) {
            return new Converted(Integer.parseInt(value));
        }
    }

    @ConfigProperties(prefix = "coverage.mapping.default")
    public static class MappedConfig {
        @ConfigProperty(name = "port-number", defaultValue = "17")
        public int port;

        public Optional<String> comment;
    }

    public static class BindingCases {
        final int number;

        @ConfigProperty(defaultValue = "implicit field")
        public String implicitName;

        @ConfigProperty(name = "coverage.collection", defaultValue = "4,7,4")
        public List<Integer> list;

        @ConfigProperty(name = "coverage.collection", defaultValue = "4,7,4")
        public Set<Integer> set;

        @ConfigProperty(name = "coverage.number", defaultValue = "12")
        public Provider<Integer> provider;

        @ConfigProperty(name = "coverage.number", defaultValue = "12")
        public Supplier<Integer> supplier;

        @ConfigProperty(name = "coverage.absent")
        public OptionalInt absent;

        @ConfigProperty(name = "coverage.absent")
        public org.eclipse.microprofile.config.ConfigValue metadata;

        @Inject
        @ConfigProperties
        public MappedConfig defaultMapping;

        @Inject
        @ConfigProperties(prefix = "coverage.mapping.override")
        public MappedConfig overrideMapping;

        String methodValue;

        @Inject
        @jakarta.inject.Inject
        public BindingCases(@ConfigProperty(name = "coverage.number", defaultValue = "12") int number) {
            this.number = number;
        }

        @Inject
        public void setMethodValue(@ConfigProperty(name = "coverage.method", defaultValue = "injected") String value) {
            methodValue = value;
        }

        public void ignored(@ConfigProperty(name = "coverage.unused") int value) {
            throw new AssertionError("Undesignated method was called");
        }
    }

    public static void main(String[] args) throws Exception {
        boolean spi = args[0].equals("spi");
        System.setProperty("GUICEDEE_DISCOVERY_MODE", args[0]);
        System.setProperty("mp.config.profile", "develop");
        System.setProperty("smallrye.config.locations", "jrt:/java.base/sun/net/www/content-types.properties");
        System.setProperty("booleanTest", "true");
        System.setProperty("coverage.mapping.override.port-number", "31");
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (var resources = new URLClassLoader(
                new java.net.URL[] {
                    Path.of("base").toUri().toURL(),
                    Path.of("companion.jar").toUri().toURL(),
                    Path.of("orphan").toUri().toURL()
                },
                original)) {
            if (spi) Thread.currentThread().setContextClassLoader(resources);
            var context = GuiceContext.instance();
            Config first;
            try {
                var injector = context.inject();
                context.getLoadingFinished()
                        .toCompletionStage()
                        .toCompletableFuture()
                        .get(15, TimeUnit.SECONDS);
                var bean = injector.getInstance(ConfigTest.class);
                require(bean.getTest().equals("32K") && bean.getTest2().equals("64K"), "String injection");
                require(bean.isBooleanTest(), "Boolean injection");
                require(
                        bean.getNumeric1() == 64L
                                && bean.getNumeric2() == 64
                                && bean.getNumeric3() == 64
                                && bean.getNumeric4() == 64d
                                && bean.getNumeric5() == 64f,
                        "Numeric injection");
                var config = MicroProfileConfigContext.getConfig();
                first = config;
                require(injector.getInstance(org.eclipse.microprofile.config.Config.class) == config,
                        "Config must resolve to the startup configuration");
                require(injector.getInstance(SmallRyeConfig.class) == config, "SmallRye provider returned another instance");
                verifyBindings(injector);
                require(org.eclipse.microprofile.config.ConfigProvider.getConfig() == config,
                        "Programmatic and injected configuration must share an instance");
                for (String kind : List.of("filesystem", "application", "microprofile"))
                    require(
                            config.getValue("config.source." + kind, String.class)
                                    .equals(kind),
                            kind + " source");
                require(
                        config.getValue("config.source.precedence", String.class)
                                .equals("filesystem"),
                        "Source precedence");
                require(
                        config.getValue("config.source.application.profile", String.class)
                                .equals("application-develop"),
                        "Application profile");
                require(
                        config.getValue("config.source.microprofile.profile", String.class)
                                .equals("microprofile-develop"),
                        "MicroProfile profile");
                require(config.getValue("config.source.spi", String.class).equals("from-spi"), "ConfigSource SPI");
                require(config.getValue("config.converted", Converted.class).value() == 123, "Converter SPI");
                require(
                        java.util.stream.StreamSupport.stream(
                                        config.getConfigSources().spliterator(), false)
                                .anyMatch(source -> source.getName()
                                        .contains("jrt:/java.base/sun/net/www/content-types.properties")),
                        "JRT source");
                if (spi) {
                    require(context.getScanner() == null, "SPI mode created ClassGraph");
                    require(
                            config.getValue("config.pair", String.class).equals("profile-high"),
                            "Profile escaped its base source");
                    require(config.getValue("config.jar.profile", String.class).equals("jar-profile"), "JAR profile");
                    require(
                            config.getOptionalValue("config.orphan", String.class)
                                    .isEmpty(),
                            "Orphan profile was loaded");
                } else require(context.getScanner() != null, "Scan compatibility path was not exercised");
                System.out.println("CONFIG_OPT_IN_OK " + args[0]);
            } finally {
                context.destroy();
            }
            require(MicroProfileConfigContext.getConfig() == null, "Config retained after destroy");
            Files.writeString(Path.of("config/application.properties"), "config.source.precedence=second-file\n");
            System.clearProperty("mp.config.profile");
            System.setProperty("booleanTest", "false");
            try {
                var injector = context.inject();
                awaitStartup(context);
                var second = injector.getInstance(Config.class);
                require(second != first && second == ConfigProvider.getConfig(), "Wrong config generation");
                require(!injector.getInstance(ConfigTest.class).isBooleanTest(), "Stale Boolean injection");
                require(second.getValue("config.source.precedence", String.class).equals("second-file"), "Stale source");
                require(second.getOptionalValue("config.source.filesystem", String.class).isEmpty(), "Removed value survived");
                require(second.getOptionalValue("config.source.application.profile", String.class).isEmpty(), "Old profile survived");
                require(second.getValue("config.converted", Converted.class).value() == 123, "Converter not rediscovered");
            } finally {
                context.destroy();
            }
            require(MicroProfileConfigContext.getConfig() == null, "Second config retained after destroy");

            var failInjector = new AtomicBoolean(true);
            IGuiceContext.registerModule(binder -> {
                if (failInjector.get()) binder.addError("fixture-config-rollback");
            });
            try {
                context.inject();
                throw new AssertionError("Expected injector failure after config startup");
            } catch (RuntimeException expected) {
                require(expected.getCause() != null && expected.getCause().getMessage().contains("fixture-config-rollback"),
                        "Unexpected startup failure");
            } finally {
                failInjector.set(false);
            }
            require(MicroProfileConfigContext.getConfig() == null, "Failed startup retained config");
            require(context.existingInjector().isEmpty(), "Failed startup retained injector");

            System.setProperty("coverage.number", "invalid-number");
            try {
                context.inject();
                throw new AssertionError("Invalid numeric config was accepted");
            } catch (RuntimeException expected) {
                require(hasBindingFailure(expected),
                        "Wrong validation failure: " + expected);
            } finally {
                System.clearProperty("coverage.number");
            }
            require(MicroProfileConfigContext.getConfig() == null, "Invalid binding retained config");
            require(context.existingInjector().isEmpty(), "Invalid binding retained injector");

            var resolver = ConfigProviderResolver.instance();
            var loader = Thread.currentThread().getContextClassLoader();
            var borrowed = resolver.getBuilder().forClassLoader(loader).build();
            resolver.registerConfig(borrowed, loader);
            try {
                var injector = context.inject();
                awaitStartup(context);
                require(injector.getInstance(Config.class) == borrowed, "Borrowed config replaced");
            } finally {
                try {
                    context.destroy();
                    require(ConfigProvider.getConfig() == borrowed, "Borrowed config released");
                } finally {
                    resolver.releaseConfig(borrowed);
                }
            }
            System.out.println("CONFIG_RESET_OK " + args[0]);
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

    private static void verifyBindings(com.google.inject.Injector injector) {
        var bean = injector.getInstance(BindingCases.class);
        require(bean.number == 12 && "injected".equals(bean.methodValue), "Constructor or method value missing");
        require("implicit field".equals(bean.implicitName), "Implicit field name did not resolve");
        require(List.of(4, 7, 4).equals(bean.list), "List conversion lost order or duplicates");
        require(List.of(4, 7).equals(new ArrayList<>(bean.set)), "Set conversion lost order or kept duplicates");
        require(bean.absent.isEmpty() && bean.metadata.getValue() == null
                && "coverage.absent".equals(bean.metadata.getName()), "Missing optional or metadata value");
        var optionalKey = Key.get(new TypeLiteral<Optional<Integer>>() {}, Names.named("coverage.number"));
        require(injector.getInstance(optionalKey).isEmpty(), "Named lookup inherited an injection-site default");
        require(bean.defaultMapping.port == 17 && bean.defaultMapping.comment.isEmpty(), "Declared config prefix");
        require(bean.overrideMapping.port == 31, "Injection-site prefix did not override the declaration");
        require(bean.provider.get() == 12 && bean.supplier.get() == 12, "Dynamic default did not resolve");
        System.setProperty("coverage.number", "23");
        try {
            require(bean.number == 12 && bean.provider.get() == 23 && bean.supplier.get() == 23,
                    "Dynamic lookup did not read the current value");
            require(injector.getInstance(optionalKey).equals(Optional.of(23)), "Named optional missed a present value");
        } finally {
            System.clearProperty("coverage.number");
        }
    }

    private static boolean hasBindingFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.contains("Invalid MicroProfile Config injection")
                    && message.contains("coverage.number")) return true;
        }
        return false;
    }

    private static void awaitStartup(GuiceContext<?> context) throws Exception {
        context.getLoadingFinished().toCompletionStage().toCompletableFuture().get(15, TimeUnit.SECONDS);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
