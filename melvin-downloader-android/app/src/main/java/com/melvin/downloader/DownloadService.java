package com.melvin.downloader;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** Foreground service: keeps downloads alive in the background and shows progress. */
public class DownloadService extends Service {
    static volatile boolean running;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            Manager m = Manager.get(DownloadService.this);
            if (m.activeCount() == 0) {
                stopForeground(true);
                stopSelf();
                return;
            }
            ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(1, build(m));
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        Util.channels(this);
        Notification n = build(Manager.get(this));
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(1, n);
        handler.postDelayed(loop, 1000);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "PAUSE_ALL".equals(intent.getAction())) Manager.get(this).pauseAll();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(loop);
        super.onDestroy();
    }

    private Notification build(Manager m) {
        int active = 0;
        long speed = 0, done = 0, total = 0;
        for (Task t : m.tasks) {
            if (t.state.equals("Downloading") || t.state.equals("Connecting") || t.state.equals("Saving")) {
                active++;
                speed += (long) t.speed;
                done += t.done();
                total += t.size;
            }
        }
        int pct = total > 0 ? (int) (done * 100 / total) : 0;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent pa = new Intent(this, DownloadService.class).setAction("PAUSE_ALL");
        PendingIntent pause = PendingIntent.getService(this, 1, pa,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Util.builder(this, "progress")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Melvin Downloader")
                .setContentText(active + " active  \u2022  " + Util.fmt(speed) + "/s")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .setProgress(100, pct, total == 0)
                .addAction(android.R.drawable.ic_media_pause, "Pause all", pause);
        return b.build();
    }
}
