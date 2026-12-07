package com.guicedee.microprofile.config.implementations;

import com.google.inject.gee.InjectionPointProvider;
import org.eclipse.microprofile.config.inject.ConfigProperties;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;

/**
 * Supplies the {@link ConfigProperty} annotation type for Guice injection
 * point processing.
 */
public class InjectionPointProvision implements InjectionPointProvider {
    /**
     * Returns the annotation class used to mark configuration injection points.
     *
     * @param member the annotated element being inspected
     * @return the injection marker, or {@code null} for a mapped property
     */
    @Override
    public Class<? extends Annotation> injectionPoint(AnnotatedElement member) {
        // SmallRye populates mapped fields using the selected prefix.
        if (member instanceof Field field && field.getDeclaringClass().isAnnotationPresent(ConfigProperties.class)) {
            return null;
        }
        return ConfigProperty.class;
    }
}
