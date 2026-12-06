package com.guicedee.microprofile.config.implementations;

import com.google.inject.gee.BindingAnnotationProvider;

import java.lang.annotation.Annotation;
import java.util.List;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.lang.reflect.Parameter;
import jakarta.enterprise.util.AnnotationLiteral;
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

    private static final class PropertyLiteral extends AnnotationLiteral<ConfigProperty> implements ConfigProperty {
        private final String name;
        private final String defaultValue;

        PropertyLiteral(String name, String defaultValue) {
            this.name = name;
            this.defaultValue = defaultValue;
        }

        public String name() { return name; }
        public String defaultValue() { return defaultValue; }
    }
}
