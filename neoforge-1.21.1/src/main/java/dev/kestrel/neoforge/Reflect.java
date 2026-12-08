package dev.kestrel.neoforge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Reflection into Minecraft, NeoForge and FML internals that have no public API for
 * late changes. Names are Mojang's (NeoForge 1.21.1 runs with Mojang names in production).
 */
final class Reflect {
    private Reflect() {}

    static Field field(Class<?> owner, String name) {
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException("Kestrel can't access " + owner.getName() + "." + name
                    + "; this NeoForge version may not be supported", e);
        }
    }

    @SuppressWarnings("unchecked")
    static <T> T get(Class<?> owner, Object instance, String name) {
        try {
            return (T) field(owner, name).get(instance);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    static void set(Class<?> owner, Object instance, String name, Object value) {
        try {
            field(owner, name).set(instance, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** First field of the given type, for internals whose field names are less stable. */
    @SuppressWarnings("unchecked")
    static <T> T getByType(Class<?> owner, Object instance, Class<?> type) {
        for (Field f : owner.getDeclaredFields()) {
            if (type.isAssignableFrom(f.getType())) {
                try {
                    f.setAccessible(true);
                    return (T) f.get(instance);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    throw new IllegalStateException("Kestrel can't access " + owner.getName() + "." + f.getName(), e);
                }
            }
        }
        throw new IllegalStateException("No " + type.getSimpleName() + " field in " + owner.getName());
    }

    static Object call(Class<?> owner, Object instance, String name, Class<?>[] types, Object... args) {
        try {
            Method m = owner.getDeclaredMethod(name, types);
            m.setAccessible(true);
            return m.invoke(instance, args);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalStateException("Kestrel can't call " + owner.getName() + "." + name, e);
        }
    }
}
