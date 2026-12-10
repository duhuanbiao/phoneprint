package com.phoneprint.app;

import android.app.Application;

import com.phoneprint.app.util.CrashHandler;

/** 应用入口：安装崩溃捕获，便于用户导出诊断日志。 */
public class PrintApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        CrashHandler.install(this);
    }
}
