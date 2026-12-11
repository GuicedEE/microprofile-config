package com.guicedee.microprofile.config.implementations;

import com.google.inject.AbstractModule;
import com.google.inject.Key;
import com.google.inject.TypeLiteral;
import com.google.inject.name.Names;
import com.google.inject.util.Types;
import com.guicedee.client.services.lifecycle.IGuiceModule;
import com.guicedee.client.utils.Discovery;
import com.guicedee.microprofile.config.MicroProfileConfigContext;
import io.smallrye.config.ConfigMappings;
import io.smallrye.config.SmallRyeConfig;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.enterprise.inject.spi.DeploymentException;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.inject.ConfigProperties;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Parameter;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/** Registers discovered Config injection points with the application's SmallRye Config. */
public class MicroProfileConfigBinder extends AbstractModule implements IGuiceModule<MicroProfileConfigBinder> {
    // Earlier releases also exposed named Optional bindings for these scalar types.
    private static final Set<Class<?>> NAMED_SCALARS =
            Set.of(String.class, Boolean.class, Integer.class, Double.class, Float.class, Long.class);

    @Override
    protected void configure() {
        bind(SmallRyeConfig.class).toProvider(SmallRyeConfigProvider.class);
        bind(Config.class).to(SmallRyeConfig.class);
        SmallRyeConfig config = MicroProfileConfigContext.getConfig();
        Set<Key<?>> bound = new HashSet<>();
        Set<ConfigMappings.ConfigClass> mappings = new LinkedHashSet<>();
        try {
            for (Class<?> type : Discovery.annotatedClasses(ConfigProperties.class)) {
                bindMapping(type, new ConfigPropertiesLiteral(ConfigProperties.UNCONFIGURED_PREFIX), config, bound, mappings);
            }
            var fields = new LinkedHashSet<>(Discovery.classesWithFieldAnnotation(ConfigProperty.class));
            fields.addAll(Discovery.classesWithFieldAnnotation(ConfigProperties.class));
            for (Class<?> owner : fields) {
                if (owner.isAnnotationPresent(ConfigProperties.class)) continue;
                for (Field field : owner.getDeclaredFields()) {
                    register(field, field.getGenericType(), (field.isAnnotationPresent(Inject.class)
                            || field.isAnnotationPresent(com.google.inject.Inject.class)), config, bound, mappings);
                }
            }
            var owners = new LinkedHashSet<>(Discovery.classesWithParameterAnnotation(ConfigProperty.class));
            owners.addAll(Discovery.classesWithParameterAnnotation(ConfigProperties.class));
            for (Class<?> owner : owners) {
                Stream.concat(Arrays.stream(owner.getDeclaredConstructors()), Arrays.stream(owner.getDeclaredMethods()))
                        .filter(MicroProfileConfigBinder::isInjectionMethod).forEach(executable -> {
                            for (Parameter parameter : executable.getParameters()) {
                                register(parameter, parameter.getParameterizedType(), true, config, bound, mappings);
                            }
                        });
            }
            ConfigMappings.registerConfigClasses(config, mappings, false);
        } catch (RuntimeException failure) {
            String message = "Invalid MicroProfile Config injection: " + failure.getMessage();
            throw CdiInjection.AVAILABLE ? CdiInjection.deploymentFailure(message, failure)
                    : new IllegalArgumentException(message, failure);
        }
    }

    private static boolean isInjectionMethod(Executable method) {
        return method.isAnnotationPresent(Inject.class)
                || method.isAnnotationPresent(com.google.inject.Inject.class)
                || CdiInjection.AVAILABLE && CdiInjection.isInjectionMethod(method);
    }

    private static final class CdiInjection {
        private static final boolean AVAILABLE = available();

        private static boolean available() {
            try {
                return Produces.class != null;
            } catch (NoClassDefFoundError absent) {
                return false;
            }
        }

        private static boolean isInjectionMethod(Executable method) {
            return method.isAnnotationPresent(Produces.class)
                    || Arrays.stream(method.getParameters()).anyMatch(parameter ->
                    parameter.isAnnotationPresent(Observes.class)
                            || parameter.isAnnotationPresent(ObservesAsync.class)
                            || parameter.isAnnotationPresent(Disposes.class));
        }

        private static RuntimeException deploymentFailure(String message, RuntimeException cause) {
            return new DeploymentException(message, cause);
        }
    }

    private record ConfigPropertiesLiteral(String prefix) implements ConfigProperties {
        @Override public Class<? extends Annotation> annotationType() { return ConfigProperties.class; }

        @Override
        public boolean equals(Object value) {
            return value instanceof ConfigProperties properties && prefix.equals(properties.prefix());
        }

        @Override public int hashCode() { return (127 * "prefix".hashCode()) ^ prefix.hashCode(); }
    }

    private void register(AnnotatedElement point, Type type, boolean validate, SmallRyeConfig config,
                          Set<Key<?>> bound, Set<ConfigMappings.ConfigClass> mappings) {
        ConfigProperties prefix = point.getAnnotation(ConfigProperties.class);
        if (prefix != null) bindMapping(TypeLiteral.get(type).getRawType(), prefix, config, bound, mappings);
        ConfigProperty annotation = point.getAnnotation(ConfigProperty.class);
        if (annotation == null) return;
        ConfigProperty property = ConfigPropertyBindingAnnotationProvider.resolve(annotation, point);
        var key = Key.get(TypeLiteral.get(type), property);
        if (validate) ConfigPropertyValues.validate(config, type, property);
        bindValue(key, config, property, bound);
        if (NAMED_SCALARS.contains(key.getTypeLiteral().getRawType())) {
            var named = Names.named(property.name());
            // Programmatic lookups have no injection site from which to take a default.
            ConfigProperty namedProperty = ConfigPropertyBindingAnnotationProvider.withoutDefault(property);
            bindValue(Key.get(key.getTypeLiteral(), named), config, namedProperty, bound);
            Type optional = Types.newParameterizedType(Optional.class, key.getTypeLiteral().getType());
            bindValue(Key.get(TypeLiteral.get(optional), named), config, namedProperty, bound);
        }
    }

    private <T> void bindValue(Key<T> key, SmallRyeConfig config, ConfigProperty property, Set<Key<?>> bound) {
        if (bound.add(key)) {
            @SuppressWarnings("unchecked")
            com.google.inject.Provider<T> provider = () -> (T) ConfigPropertyValues.resolve(config, key.getTypeLiteral().getType(), property);
            bind(key).toProvider(provider);
        }
    }

    private <T> void bindMapping(Class<T> type, ConfigProperties annotation, SmallRyeConfig config,
                                 Set<Key<?>> bound, Set<ConfigMappings.ConfigClass> mappings) {
        ConfigProperties declaration = type.getAnnotation(ConfigProperties.class);
        if (declaration == null) return;
        String prefix = annotation.prefix().equals(ConfigProperties.UNCONFIGURED_PREFIX) ? declaration.prefix() : annotation.prefix();
        String effective = prefix.equals(ConfigProperties.UNCONFIGURED_PREFIX) ? "" : prefix;
        var effectiveKey = Key.get(type, new ConfigPropertiesLiteral(effective));
        if (bound.add(effectiveKey)) {
            mappings.add(new ConfigMappings.ConfigClass(type, effective));
            bind(effectiveKey).toProvider(() -> config.getConfigMapping(type, effective));
        }
        var requestedKey = Key.get(type, annotation);
        if (bound.add(requestedKey)) bind(requestedKey).to(effectiveKey);
    }
}
