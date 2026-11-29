package com.guicedee.microprofile.config.test;

import io.smallrye.config.AbstractLocationConfigSourceLoader;
import io.smallrye.config.PropertiesConfigSource;
import org.eclipse.microprofile.config.spi.ConfigSource;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.util.Collections;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SpiJrtConfigSourceTest {
    @Test
    void spiLoadsJrtResourceReturnedByClassLoader() throws Exception {
        String previous = System.getProperty("GUICEDEE_DISCOVERY_MODE");
        System.setProperty("GUICEDEE_DISCOVERY_MODE", "spi");
        try {
            URL resource = URI.create("jrt:/java.base/sun/net/www/content-types.properties")
                    .toURL();
            ClassLoader loader = new ClassLoader(null) {
                @Override
                public java.util.Enumeration<URL> getResources(String name) {
                    return Collections.enumeration(
                            name.equals("application.properties") ? List.of(resource) : List.of());
                }
            };
            class Loader extends AbstractLocationConfigSourceLoader {
                @Override
                protected String[] getFileExtensions() {
                    return new String[] {".properties"};
                }

                @Override
                protected ConfigSource loadConfigSource(URL url, int ordinal) throws IOException {
                    return new PropertiesConfigSource(url, ordinal);
                }

                List<ConfigSource> read() {
                    return tryClassPath(URI.create("application.properties"), 100, loader);
                }
            }
            var sources = new Loader().read();
            assertFalse(sources.isEmpty());
            assertTrue(sources.getFirst().getName().contains("jrt:/java.base/"));
            assertFalse(sources.getFirst().getPropertyNames().isEmpty());
        } finally {
            if (previous == null) System.clearProperty("GUICEDEE_DISCOVERY_MODE");
            else System.setProperty("GUICEDEE_DISCOVERY_MODE", previous);
        }
    }
}
