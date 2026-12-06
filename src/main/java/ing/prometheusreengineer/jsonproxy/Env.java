package ing.prometheusreengineer.jsonproxy;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Little utility to write to the system environment
 */
public final class Env {
    private static final Logger logger = LogManager.getLogger("jsonproxy");

    /** sun.misc.Unsafe, used through reflection: javac's --release 8 doesn't expose it. */
    private static final Unsafe unsafe;

    static {
        Unsafe u;
        try {
            u = unsafe();
        } catch (Exception e) {
            logger.error("failed to get Unsafe", e);
            u = null;
        }
        unsafe = u;
    }

    private Env() {}

    /**
     * Set a variable for {@link System#getenv()}
     *
     * @throws IllegalStateException if the write failed
     */
    public static void setenv(String name, String value) {
        if (name == null || value == null) throw new IllegalArgumentException("name and value are required");
        String original = System.getenv(name);

        Throwable primary = null;
        try {
            inPlace(name, value);
        } catch (Throwable t) {
            primary = t;
            try {
                swapField(name, value);
            } catch (Throwable fallback) {
                throw new IllegalStateException("setenv failed: in-place=" + t + " swap=" + fallback, t);
            }
        }

        try {
            caseInsensitive(name, value);
        } catch (Throwable t) {
            if (primary == null) primary = t;
        }

        String now = System.getenv(name);
        if (!value.equals(now)) {
            throw new IllegalStateException("setenv did not set env " + name + "=" + now +
                    (original == null || original.isEmpty() ? "" :  "(was: "+original+")") +
                    (primary == null ? "" : " (in-place threw " + primary + ")"));
        }
    }

    /** Modify an UnmodifiableMap */
    @SuppressWarnings("unchecked")
    private static void inPlace(String name, String value) throws Exception {
        if (unsafe == null) throw new IllegalStateException("cannot setenv via inPlace: Unsafe unavailable");
        Map<String, String> ro = System.getenv();
        Field m = Class.forName("java.util.Collections$UnmodifiableMap").getDeclaredField("m");
        Map<String, String> backing = (Map<String, String>) unsafe.getObject(ro, unsafe.objectFieldOffset(m));
        // invokeinterface Map.put -- the impl (ProcessEnvironment$StringEnvironment on unix,
        // ProcessEnvironment itself on Windows) stays inaccessible, which is fine.
        backing.put(name, value);
    }

    /**
     * Windows only: System.getenv(String) reads ProcessEnvironment.theCaseInsensitiveEnvironment,
     * a separate TreeMap copy, not the map behind System.getenv(). No-op elsewhere.
     */
    @SuppressWarnings("unchecked")
    private static void caseInsensitive(String name, String value) throws Exception {
        Field f;
        try {
            f = Class.forName("java.lang.ProcessEnvironment").getDeclaredField("theCaseInsensitiveEnvironment");
        } catch (NoSuchFieldException e) {
            return;
        }
        Unsafe u = unsafe != null ? unsafe : unsafe();
        Map<String, String> ci = (Map<String, String>) u.getObject(u.staticFieldBase(f), u.staticFieldOffset(f));
        ci.put(name, value);
    }

    /** Fallback: replace ProcessEnvironment.theUnmodifiableEnvironment entirely. */
    @SuppressWarnings("unchecked")
    private static void swapField(String name, String value) throws Exception {
        Unsafe u = unsafe();
        Field f = Class.forName("java.lang.ProcessEnvironment").getDeclaredField("theUnmodifiableEnvironment");
        Object base = u.staticFieldBase(f);
        long off = u.staticFieldOffset(f);
        Map<String, String> copy = new HashMap<>((Map<String, String>) u.getObject(base, off));
        copy.put(name, value);
        u.putObject(base, off, Collections.unmodifiableMap(copy));
    }

    private static Unsafe unsafe() throws Exception {
        Class<?> type = Class.forName("sun.misc.Unsafe");
        Object instance;
        try {
            // 1: .theUnsafe (getUnsafe() refuses callers outside the boot class path)
            Field f = type.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            instance = f.get(null);
        } catch (Exception e) {
            // 2: System class loader .theUnsafe
            Field f = ClassLoader.getSystemClassLoader().loadClass("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            f.setAccessible(true);
            instance = f.get(null);
            type = instance.getClass();
        }
        return new Unsafe(type, instance);
    }

    /** The few sun.misc.Unsafe methods this needs. */
    private static final class Unsafe {
        private final Object instance;
        private final Method getObject, putObject, objectFieldOffset, staticFieldBase, staticFieldOffset;

        Unsafe(Class<?> type, Object instance) throws NoSuchMethodException {
            this.instance = instance;
            getObject = type.getMethod("getObject", Object.class, long.class);
            putObject = type.getMethod("putObject", Object.class, long.class, Object.class);
            objectFieldOffset = type.getMethod("objectFieldOffset", Field.class);
            staticFieldBase = type.getMethod("staticFieldBase", Field.class);
            staticFieldOffset = type.getMethod("staticFieldOffset", Field.class);
        }

        Object getObject(Object base, long offset) throws Exception { return getObject.invoke(instance, base, offset); }
        void putObject(Object base, long offset, Object value) throws Exception { putObject.invoke(instance, base, offset, value); }
        long objectFieldOffset(Field field) throws Exception { return (Long) objectFieldOffset.invoke(instance, field); }
        Object staticFieldBase(Field field) throws Exception { return staticFieldBase.invoke(instance, field); }
        long staticFieldOffset(Field field) throws Exception { return (Long) staticFieldOffset.invoke(instance, field); }
    }
}
