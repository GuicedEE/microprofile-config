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
                bindMapping(type, ConfigProperties.Literal.NO_PREFIX, config, bound, mappings);
            }
            var fields = new LinkedHashSet<>(Discovery.classesWithFieldAnnotation(ConfigProperty.class));
            fields.addAll(Discovery.classesWithFieldAnnotation(ConfigProperties.class));
            for (Class<?> owner : fields) {
                if (owner.isAnnotationPresent(ConfigProperties.class)) continue;
                for (Field field : owner.getDeclaredFields()) {
                    register(field, field.getGenericType(), field.isAnnotationPresent(Inject.class), config, bound, mappings);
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
            throw new DeploymentException("Invalid MicroProfile Config injection: " + failure.getMessage(), failure);
        }
    }

    private static boolean isInjectionMethod(Executable method) {
        return method.isAnnotationPresent(Inject.class) || method.isAnnotationPresent(Produces.class)
                || Arrays.stream(method.getParameters()).anyMatch(p -> p.isAnnotationPresent(Observes.class)
                || p.isAnnotationPresent(ObservesAsync.class) || p.isAnnotationPresent(Disposes.class));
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
        var effectiveKey = Key.get(type, ConfigProperties.Literal.of(effective));
        if (bound.add(effectiveKey)) {
            mappings.add(new ConfigMappings.ConfigClass(type, effective));
            bind(effectiveKey).toProvider(() -> config.getConfigMapping(type, effective));
        }
        var requestedKey = Key.get(type, annotation);
        if (bound.add(requestedKey)) bind(requestedKey).to(effectiveKey);
    }
}
