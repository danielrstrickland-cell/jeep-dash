package com.strickland.jeepdash;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Runs something on the main thread and waits for its answer (MapLibre's offline manager is used from the main thread only). */
final class MainCall {
    private MainCall() { }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static <T> T call(Callable<T> c) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) return c.call();
        FutureTask<T> f = new FutureTask<>(c);
        MAIN.post(f);
        return f.get(20, TimeUnit.SECONDS);
    }

    static void run(Runnable r) throws Exception {
        call(() -> { r.run(); return null; });
    }
}
