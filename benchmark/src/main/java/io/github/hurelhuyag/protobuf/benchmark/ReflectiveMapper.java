package io.github.hurelhuyag.protobuf.benchmark;

import com.google.protobuf.Timestamp;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What applications often put between their own records and protobuf-java: a generic mapper that matches record
 * components to message fields by name and goes through the generated getters and builders reflectively. Record
 * components are cached, message and builder methods are looked up on every call. It covers what {@code bench.Order}
 * needs and no more.
 */
final class ReflectiveMapper {

    private static final ClassValue<RecordComponent[]> COMPONENTS = new ClassValue<>() {
        @Override
        protected RecordComponent[] computeValue(Class<?> type) {
            return type.getRecordComponents();
        }
    };

    private ReflectiveMapper() {
    }

    /** Maps a record, or one value of it, to the protobuf-java type the message declares for it. */
    static Object toMessage(Object value, Class<?> target) throws ReflectiveOperationException {
        if (value instanceof Instant instant) {
            return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
        }
        if (value instanceof Enum<?> constant) {
            return target.getMethod("valueOf", String.class).invoke(null, constant.name());
        }
        if (!value.getClass().isRecord()) return value;
        Object builder = target.getMethod("newBuilder").invoke(null);
        for (RecordComponent component : COMPONENTS.get(value.getClass())) {
            Object member = component.getAccessor().invoke(value);
            String name = capitalized(component);
            if (member == null) continue;
            if (member instanceof List<?> items) {
                Class<?> type = target.getMethod("get" + name, int.class).getReturnType();
                for (Object item : items) {
                    builder.getClass().getMethod("add" + name, type).invoke(builder, toMessage(item, type));
                }
            } else if (member instanceof Map<?, ?>) {
                builder.getClass().getMethod("putAll" + name, Map.class).invoke(builder, member);
            } else {
                Class<?> type = target.getMethod("get" + name).getReturnType();
                builder.getClass().getMethod("set" + name, type).invoke(builder, toMessage(member, type));
            }
        }
        return builder.getClass().getMethod("build").invoke(builder);
    }

    /** Maps a message, or one value of it, to the type the record declares for it. */
    static Object toRecord(Object value, Class<?> target) throws ReflectiveOperationException {
        if (value instanceof Timestamp timestamp) {
            return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
        }
        if (target.isEnum()) return target.getMethod("valueOf", String.class).invoke(null, ((Enum<?>) value).name());
        if (!target.isRecord()) return value;
        RecordComponent[] components = COMPONENTS.get(target);
        Class<?>[] types = new Class<?>[components.length];
        Object[] arguments = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            String name = capitalized(components[i]);
            if (types[i] == List.class) {
                Class<?> type = (Class<?>) ((ParameterizedType) components[i].getGenericType())
                    .getActualTypeArguments()[0];
                int count = (int) value.getClass().getMethod("get" + name + "Count").invoke(value);
                List<Object> items = new ArrayList<>(count);
                for (int j = 0; j < count; j++) {
                    items.add(toRecord(value.getClass().getMethod("get" + name, int.class).invoke(value, j), type));
                }
                arguments[i] = items;
            } else if (types[i] == Map.class) {
                arguments[i] = value.getClass().getMethod("get" + name + "Map").invoke(value);
            } else if (types[i] != Integer.class || (boolean) value.getClass().getMethod("has" + name).invoke(value)) {
                arguments[i] = toRecord(value.getClass().getMethod("get" + name).invoke(value), types[i]);
            }
        }
        return target.getDeclaredConstructor(types).newInstance(arguments);
    }

    private static String capitalized(RecordComponent component) {
        return Character.toUpperCase(component.getName().charAt(0)) + component.getName().substring(1);
    }
}
