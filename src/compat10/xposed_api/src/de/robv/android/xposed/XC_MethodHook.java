package de.robv.android.xposed;

import de.robv.android.xposed.callbacks.XCallback;

public abstract class XC_MethodHook extends XCallback {
    public static class MethodHookParam extends XCallback.Param {
        public java.lang.reflect.Member method;
        public Object thisObject;
        public Object[] args;

        public Object getResult() { throw new RuntimeException("stub"); }

        public boolean hasThrowable() { throw new RuntimeException("stub"); }

        public void setResult(Object result) { throw new RuntimeException("stub"); }

        public void setThrowable(Throwable throwable) { throw new RuntimeException("stub"); }
    }

    public class Unhook { }

    protected void beforeHookedMethod(MethodHookParam param) throws Throwable { }

    protected void afterHookedMethod(MethodHookParam param) throws Throwable { }
}
