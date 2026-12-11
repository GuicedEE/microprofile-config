package com.guicedee.microprofile.config.implementations;

import com.google.inject.gee.BindingAnnotationProvider;

import java.lang.annotation.Annotation;
import java.util.List;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.Parameter;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Registers {@code jakarta.inject.Qualifier} as a binding annotation type
 * so that {@code @ConfigProperty} (which is meta-annotated with {@code @Qualifier})
 * is recognized by Guice as a valid binding annotation.
 */
public class ConfigPropertyBindingAnnotationProvider implements BindingAnnotationProvider {
    @Override
    public List<Class<? extends Annotation>> getBindingAnnotations() {
        return List.of(jakarta.inject.Qualifier.class);
    }

    @Override
    public Annotation atInjectionPoint(Annotation qualifier, AnnotatedElement point) {
        return qualifier instanceof ConfigProperty property ? resolve(property, point) : qualifier;
    }

    static ConfigProperty resolve(ConfigProperty property, AnnotatedElement point) {
        if (!property.name().isEmpty()) return property;
        String name;
        if (point instanceof Field field) {
            name = field.getDeclaringClass().getCanonicalName() + "." + field.getName();
        } else if (point instanceof Parameter parameter && parameter.isNamePresent()) {
            name = parameter.getDeclaringExecutable().getDeclaringClass().getCanonicalName() + "." + parameter.getName();
        } else {
            throw new IllegalArgumentException("Explicit config property name required for " + point);
        }
        return new PropertyLiteral(name, property.defaultValue());
    }

    static ConfigProperty withoutDefault(ConfigProperty property) {
        return ConfigProperty.UNCONFIGURED_VALUE.equals(property.defaultValue())
                ? property : new PropertyLiteral(property.name(), ConfigProperty.UNCONFIGURED_VALUE);
    }

    private record PropertyLiteral(String name, String defaultValue) implements ConfigProperty {
        @Override public Class<? extends Annotation> annotationType() { return ConfigProperty.class; }

        @Override
        public boolean equals(Object value) {
            return value instanceof ConfigProperty property && name.equals(property.name())
                    && defaultValue.equals(property.defaultValue());
        }

        @Override
        public int hashCode() {
            return ((127 * "name".hashCode()) ^ name.hashCode())
                    + ((127 * "defaultValue".hashCode()) ^ defaultValue.hashCode());
        }
    }
}
