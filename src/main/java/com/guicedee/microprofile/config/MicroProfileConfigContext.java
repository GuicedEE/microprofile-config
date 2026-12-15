package com.guicedee.microprofile.config;

import com.guicedee.client.services.lifecycle.IGuicePreStartup;
import com.guicedee.client.services.lifecycle.IGuicePreDestroy;
import com.guicedee.vertx.spi.VertXPreStartup;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigProviderResolver;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.spi.ConfigProviderResolver;
import io.vertx.core.Future;
import lombok.extern.log4j.Log4j2;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Initializes and exposes the {@link SmallRyeConfig} instance used by the
 * application during Guice pre-startup.
 */
@Log4j2
public class MicroProfileConfigContext implements IGuicePreStartup<MicroProfileConfigContext>,
        IGuicePreDestroy<MicroProfileConfigContext> {
    /**
     * Shared configuration instance built at startup.
     */
    private static final AtomicReference<SmallRyeConfig> CONFIG = new AtomicReference<>();
    private static Config ownedConfig;
    private static ConfigProviderResolver owningResolver;

    /** Returns the shared configuration for the current startup cycle. */
    public static SmallRyeConfig getConfig() {
        return CONFIG.get();
    }

    /**
     * Builds the {@link SmallRyeConfig} on a Vert.x worker thread so startup
     * does not block the event loop.
     *
     * @return a list containing the asynchronous startup task
     */
    @Override
    public List<Future<Boolean>> onStartup() {
        ClassLoader applicationLoader = Thread.currentThread().getContextClassLoader();
        return List.of(VertXPreStartup.getVertx().executeBlocking(() -> {
            log.debug("Starting MicroProfileConfigContext");
            try {
                initialize(applicationLoader);
            } catch (RuntimeException e) {
                throw enrich(e);
            }
            return true;
        }));
    }

    private static synchronized void initialize(ClassLoader loader) {
        ConfigProviderResolver resolver = ConfigProviderResolver.instance();
        if (resolver instanceof SmallRyeConfigProviderResolver smallRye) {
            try {
                CONFIG.set(smallRye.get(loader));
                return;
            } catch (IllegalArgumentException missingRegistration) {
                // SmallRye get() checks the registration without creating a configuration.
            }
            ownedConfig = resolver.getConfig(loader);
            owningResolver = resolver;
            CONFIG.set(ownedConfig.unwrap(SmallRyeConfig.class));
        } else {
            CONFIG.set(resolver.getConfig(loader).unwrap(SmallRyeConfig.class));
        }
    }

    @Override
    public void onDestroy() {
        releaseConfig();
    }

    private static synchronized void releaseConfig() {
        CONFIG.set(null);
        try {
            if (ownedConfig != null) owningResolver.releaseConfig(ownedConfig);
        } finally {
            ownedConfig = null;
            owningResolver = null;
        }
    }

    @Override
    public Integer shutdownSortOrder() {
        return Integer.MAX_VALUE - 50;
    }

    /**
     * SmallRye loads every {@code META-INF/microprofile-config.properties} on the class path with
     * {@link java.util.Properties#load(java.io.InputStream)} but discards the URL when the parse
     * fails, producing a bare {@code Malformed \\uxxxx encoding.} with no indication of the file at
     * fault. This re-scans the same resources and appends the offending file, line and column to
     * the failure so it can actually be diagnosed.
     *
     * @param cause the original configuration build failure
     * @return the original exception when nothing could be pin-pointed, otherwise an enriched one
     */
    private static RuntimeException enrich(RuntimeException cause) {
        List<String> problems;
        try {
            problems = ConfigPropertiesValidator.validateDefaultSources();
        } catch (RuntimeException scanFailure) {
            return cause;
        }

        if (problems.isEmpty()) {
            return cause;
        }

        StringBuilder message = new StringBuilder(String.valueOf(cause.getMessage()))
                .append(System.lineSeparator())
                .append("Invalid ")
                .append(ConfigPropertiesValidator.DEFAULT_RESOURCE)
                .append(" file(s) detected on the class path:");
        for (String problem : problems) {
            message.append(System.lineSeparator()).append("  - ").append(problem);
        }

        log.error(message);
        return new IllegalStateException(message.toString(), cause);
    }
}
