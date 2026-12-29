package de.robv.android.xposed;

public final class XposedBridge {
    public static Object invokeOriginalMethod(java.lang.reflect.Member method, Object thisObject, Object[] args)
            throws Throwable { throw new RuntimeException("stub"); }

    public static java.util.Set<XC_MethodHook.Unhook> hookAllMethods(Class<?> c, String method, XC_MethodHook callback) {
        throw new RuntimeException("stub");
    }

    public static java.util.Set<XC_MethodHook.Unhook> hookAllConstructors(Class<?> c, XC_MethodHook callback) {
        throw new RuntimeException("stub");
    }

    public static void log(String text) { throw new RuntimeException("stub"); }

    public static void log(Throwable t) { throw new RuntimeException("stub"); }
}
