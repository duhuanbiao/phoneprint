package com.phoneprint.app.util;

import android.os.Handler;
import android.os.Looper;

/** 极简后台任务：后台线程执行，回到主线程回调。 */
public final class Bg {

    public interface Task<T> {
        T run() throws Exception;
    }

    public interface Done<T> {
        void onDone(T value, Exception error);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Bg() {
    }

    public static <T> void run(final Task<T> task, final Done<T> done) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                T value = null;
                Exception error = null;
                try {
                    value = task.run();
                } catch (Exception e) {
                    error = e;
                }
                final T v = value;
                final Exception e = error;
                if (done != null) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            done.onDone(v, e);
                        }
                    });
                }
            }
        }, "phoneprint-bg").start();
    }

    public static void post(Runnable r) {
        MAIN.post(r);
    }
}
