package com.phoneprint.app.print;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import com.phoneprint.app.MainActivity;
import com.phoneprint.app.R;

/**
 * 打印期间的前台服务：避免切后台/息屏被系统杀掉，同时给用户可见进度。
 * 真正的打印仍跑在应用的后台线程里，这里只负责保活与通知。
 */
public class PrintKeepAliveService extends Service {

    private static final String CHANNEL = "print_progress";
    private static final int NOTIFICATION_ID = 1001;

    private static final String ACTION_START = "com.phoneprint.app.PRINT_START";
    private static final String ACTION_UPDATE = "com.phoneprint.app.PRINT_UPDATE";
    private static final String ACTION_STOP = "com.phoneprint.app.PRINT_STOP";

    private static final String EXTRA_TEXT = "text";
    private static final String EXTRA_PROGRESS = "progress";

    private String title = "正在打印";

    public static void start(Context context, String title) {
        Intent intent = new Intent(context, PrintKeepAliveService.class);
        intent.setAction(ACTION_START);
        intent.putExtra(EXTRA_TEXT, title);
        try {
            context.startService(intent);
        } catch (Exception ignored) {
        }
    }

    public static void update(Context context, String text, int progress) {
        Intent intent = new Intent(context, PrintKeepAliveService.class);
        intent.setAction(ACTION_UPDATE);
        intent.putExtra(EXTRA_TEXT, text);
        intent.putExtra(EXTRA_PROGRESS, progress);
        try {
            context.startService(intent);
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context context) {
        Intent intent = new Intent(context, PrintKeepAliveService.class);
        intent.setAction(ACTION_STOP);
        try {
            context.startService(intent);
        } catch (Exception ignored) {
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        String text = intent.getStringExtra(EXTRA_TEXT);
        if (ACTION_START.equals(action) && text != null && !text.isEmpty()) {
            title = text;
        }
        int progress = intent.getIntExtra(EXTRA_PROGRESS, -1);
        Notification notification = build(text == null ? "准备中…" : text, progress);
        if (ACTION_START.equals(action)) {
            startForeground(NOTIFICATION_ID, notification);
        } else {
            NotificationManager manager =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.notify(NOTIFICATION_ID, notification);
        }
        return START_NOT_STICKY;
    }

    private Notification build(String text, int progress) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null && manager.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL, "打印进度", NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
            }
        }

        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flag = Build.VERSION.SDK_INT >= 23
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, open, flag);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_print)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
        if (progress >= 0 && progress <= 100) {
            builder.setProgress(100, progress, false);
        } else {
            builder.setProgress(0, 0, true);
        }
        return builder.build();
    }
}
