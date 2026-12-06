package com.guicedee.microprofile.config.implementations;

import io.smallrye.config.ConfigMappingHandler;
import org.eclipse.microprofile.config.inject.ConfigProperties;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.lang.reflect.Field;

public class ConfigPropertiesMapping implements ConfigMappingHandler {
    @Override
    public boolean handles(Class<?> type) {
        return type.isAnnotationPresent(ConfigProperties.class);
    }

    @Override
    public String getPrefix(Class<?> type) {
        String prefix = type.getAnnotation(ConfigProperties.class).prefix();
        return ConfigProperties.UNCONFIGURED_PREFIX.equals(prefix) ? "" : prefix;
    }

    @Override
    public FieldMember processField(Field field) {
        ConfigProperty property = field.getAnnotation(ConfigProperty.class);
        if (property == null) return FieldMember.EMPTY;
        return new FieldMember(property.name().isEmpty() ? null : property.name(),
                ConfigProperty.UNCONFIGURED_VALUE.equals(property.defaultValue()) ? null : property.defaultValue(), null);
    }

    @Override
    public boolean ignoreUnmappedProperties() {
        return true;
    }
}
