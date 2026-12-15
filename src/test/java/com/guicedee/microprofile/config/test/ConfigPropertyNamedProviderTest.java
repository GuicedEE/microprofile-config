package com.guicedee.microprofile.config.test;

import com.google.inject.gee.NamedAnnotationProvider;
import com.google.inject.name.Named;
import com.google.inject.name.Names;
import com.guicedee.microprofile.config.MicroProfileConfigContext;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ConfigPropertyNamedProviderTest {
    @ConfigProperty(name = "coverage.named")
    String named;

    @ConfigProperty(name = "coverage.named", defaultValue = "")
    String explicitEmptyDefault;

    @Test
    void onlyConfigPropertiesWithoutDefaultsBecomeNamedBindings() throws NoSuchFieldException {
        var provider = ServiceLoader.load(NamedAnnotationProvider.class).stream()
                .filter(candidate -> candidate.type().getModule() == MicroProfileConfigContext.class.getModule())
                .findFirst().orElseThrow().get();
        var fields = ConfigPropertyNamedProviderTest.class;
        assertEquals(Names.named("coverage.named"),
                provider.getNamedAnnotation(fields.getDeclaredField("named").getAnnotation(ConfigProperty.class)));
        assertNull(provider.getNamedAnnotation(
                fields.getDeclaredField("explicitEmptyDefault").getAnnotation(ConfigProperty.class)));
        assertNull(provider.getNamedAnnotation(Names.named("coverage.named")));
        assertEquals(Names.named("configProperty"), provider.getNamedAnnotation(ConfigProperty.class));
        assertNull(provider.getNamedAnnotation(Named.class));
    }
}
