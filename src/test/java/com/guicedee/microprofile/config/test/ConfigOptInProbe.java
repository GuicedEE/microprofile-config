package com.guicedee.microprofile.config.test;

import com.guicedee.client.services.IGuiceDiscovery;
import com.guicedee.client.IGuiceContext;
import com.guicedee.guicedinjection.GuiceContext;
import com.guicedee.microprofile.config.MicroProfileConfigContext;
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

/** Real config integration, activated only by adding the config module and its SPI providers. */
public class ConfigOptInProbe {
    public static class Index implements IGuiceDiscovery<Index> {
        public Collection<Class<?>> classes() {
            return List.of(ConfigTest.class);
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

    public static void main(String[] args) throws Exception {
        boolean spi = args[0].equals("spi");
        System.setProperty("GUICEDEE_DISCOVERY_MODE", args[0]);
        System.setProperty("mp.config.profile", "develop");
        System.setProperty("smallrye.config.locations", "jrt:/java.base/sun/net/www/content-types.properties");
        System.setProperty("booleanTest", "true");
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

    private static void awaitStartup(GuiceContext<?> context) throws Exception {
        context.getLoadingFinished().toCompletionStage().toCompletableFuture().get(15, TimeUnit.SECONDS);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
