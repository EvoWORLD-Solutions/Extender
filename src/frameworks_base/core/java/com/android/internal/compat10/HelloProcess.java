package com.android.internal.compat10;

import android.os.Build;
import android.os.Process;
import android.system.Os;
import android.util.Log;

import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * Android 10 zygote start it as normal app user. log who it is, then end. zygote can start only class from
 * boot class path
 * @hide
 */
public class HelloProcess {
    public static void main(String[] args) throws Exception {
        String context = "?";
        try {
            context = new String(Files.readAllBytes(Paths.get("/proc/self/attr/current"))).trim();
        } catch (Exception e) {
            context = e.toString();
        }
        Log.i("compat10", "HELLO_PROCESS pid " + Process.myPid() + " parent " + Os.getppid() + " uid " + Process.myUid()
                + " SDK " + Build.VERSION.SDK_INT + " context " + context);
        Thread.sleep(args.length > 0 ? Long.parseLong(args[0]) : 1000);
        Log.i("compat10", "HELLO_PROCESS end");
        System.exit(0);
    }
}
