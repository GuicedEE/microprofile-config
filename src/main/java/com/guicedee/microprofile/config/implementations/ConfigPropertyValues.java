package com.guicedee.microprofile.config.implementations;

import com.google.inject.TypeLiteral;
import io.smallrye.config.Converters;
import io.smallrye.config.SmallRyeConfig;
import jakarta.inject.Provider;
import org.eclipse.microprofile.config.ConfigValue;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.config.spi.Converter;

import java.io.Serializable;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;

final class ConfigPropertyValues {
    private ConfigPropertyValues() {}

    static Object resolve(SmallRyeConfig config, Type type, ConfigProperty property) {
        Class<?> raw = TypeLiteral.get(type).getRawType();
        if (raw == Provider.class || raw == Supplier.class) {
            Type element = elementType(type);
            return new DynamicValue(config, element, property);
        }
        var value = config.getConfigValue(property.name());
        if (value.getRawValue() == null && !value.hasProblems()
                && !ConfigProperty.UNCONFIGURED_VALUE.equals(property.defaultValue())) {
            value = value.withValue(property.defaultValue());
        }
        if (raw == ConfigValue.class) return value.noProblems();
        if (raw == OptionalInt.class || raw == OptionalLong.class || raw == OptionalDouble.class) {
            value = value.noProblems();
        }
        return config.convertValue(value, converter(config, type));
    }

    private static Type elementType(Type type) {
        return ((ParameterizedType) type).getActualTypeArguments()[0];
    }

    private static Converter<?> converter(SmallRyeConfig config, Type type) {
        Class<?> raw = TypeLiteral.get(type).getRawType();
        if (raw == Optional.class) return Converters.newOptionalConverter(converter(config, elementType(type)));
        if (raw == List.class) return Converters.newCollectionConverter(converter(config, elementType(type)), ArrayList::new);
        if (raw == Set.class) return Converters.newCollectionConverter(converter(config, elementType(type)), LinkedHashSet::new);
        return config.requireConverter(raw);
    }

    static void validate(SmallRyeConfig config, Type type, ConfigProperty property) {
        Object value = resolve(config, type, property);
        if (value instanceof DynamicValue dynamic) dynamic.get();
    }

    private record DynamicValue(SmallRyeConfig config, Type type, ConfigProperty property)
            implements Provider<Object>, Supplier<Object>, Serializable {
        @Override
        public Object get() {
            return resolve(config, type, property);
        }
    }
}
