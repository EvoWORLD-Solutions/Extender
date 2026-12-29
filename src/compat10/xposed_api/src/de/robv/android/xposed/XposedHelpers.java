package de.robv.android.xposed;

public class XposedHelpers {
    public static Class<?> findClass(String name, ClassLoader loader) { throw new RuntimeException("stub"); }

    public static XC_MethodHook.Unhook findAndHookMethod(Class<?> c, String method, Object... typesAndCallback) {
        throw new RuntimeException("stub");
    }

    public static XC_MethodHook.Unhook findAndHookMethod(String c, ClassLoader loader, String method, Object... typesAndCallback) {
        throw new RuntimeException("stub");
    }

    public static Object callStaticMethod(Class<?> c, String name, Object... args) { throw new RuntimeException("stub"); }

    public static Object getObjectField(Object o, String name) { throw new RuntimeException("stub"); }

    public static Object callMethod(Object o, String name, Object... args) { throw new RuntimeException("stub"); }

    public static Object callMethod(Object o, String name, Class<?>[] types, Object... args) { throw new RuntimeException("stub"); }

    public static Object callStaticMethod(Class<?> c, String name, Class<?>[] types, Object... args) { throw new RuntimeException("stub"); }

    public static Object newInstance(Class<?> c, Class<?>[] types, Object... args) { throw new RuntimeException("stub"); }

    public static Object getStaticObjectField(Class<?> c, String name) { throw new RuntimeException("stub"); }

    public static void setStaticIntField(Class<?> c, String name, int value) { throw new RuntimeException("stub"); }

    public static void setIntField(Object o, String name, int value) { throw new RuntimeException("stub"); }

    public static int getIntField(Object o, String name) { throw new RuntimeException("stub"); }

    public static void setObjectField(Object o, String name, Object value) { throw new RuntimeException("stub"); }
}
