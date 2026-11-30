package com.melvin.downloader;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.CopyOnWriteArrayList;

/** Owns every download: queue, persistence, notifications. One instance per process. */
final class Manager {
    private static Manager instance;

    static synchronized Manager get(Context c) {
        if (instance == null) instance = new Manager(c.getApplicationContext());
        return instance;
    }

    final Context ctx;
    final CopyOnWriteArrayList<Task> tasks = new CopyOnWriteArrayList<>();
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final File sessionFile;
    private int ticks;

    private final Runnable tickRun = new Runnable() {
        @Override
        public void run() {
            try {
                tick();
            } catch (Throwable ignored) {
            }
            handler.postDelayed(this, 700);
        }
    };

    private Manager(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("cfg", 0);
        sessionFile = new File(c.getFilesDir(), "session.json");
        Util.channels(c);
        load();
        handler.postDelayed(tickRun, 700);
    }

    // ---------- settings ----------
    int conns() {
        return prefs.getInt("conns", 16);
    }

    int maxActive() {
        return prefs.getInt("max", 3);
    }

    void setSettings(int conns, int max) {
        prefs.edit().putInt("conns", conns).putInt("max", max).apply();
    }

    // ---------- queue ----------
    private static boolean running(String s) {
        return s.equals("Connecting") || s.equals("Downloading") || s.equals("Saving");
    }

    int activeCount() {
        int n = 0;
        for (Task t : tasks) if (running(t.state) || t.state.equals("Queued")) n++;
        return n;
    }

    boolean has(String url) {
        for (Task t : tasks) if (t.url.equals(url) && !t.state.equals("Done")) return true;
        return false;
    }

    boolean add(String url, String referer) {
        url = url.trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false;
        if (has(url)) return false;
        tasks.add(new Task(ctx, url, referer, conns()));
        save();
        ensureService();
        return true;
    }

    void resume(Task t) {
        if (t.state.equals("Paused") || t.state.equals("Error")) {
            t.error = "";
            t.state = "Queued";
            ensureService();
        }
    }

    void pause(Task t) {
        t.pause();
        save();
    }

    void pauseAll() {
        for (Task t : tasks) if (!t.state.equals("Done")) t.pause();
        save();
    }

    void resumeAll() {
        for (Task t : tasks) resume(t);
    }

    void clearDone() {
        for (Task t : tasks) if (t.state.equals("Done")) tasks.remove(t);
        save();
    }

    void remove(Task t, boolean deleteFile) {
        t.pause();
        tasks.remove(t);
        //noinspection ResultOfMethodCallIgnored
        t.part.delete();
        if (deleteFile && !t.finalUri.isEmpty()) {
            try {
                Uri u = Uri.parse(t.finalUri);
                if ("content".equals(u.getScheme())) ctx.getContentResolver().delete(u, null, null);
                else if (u.getPath() != null) //noinspection ResultOfMethodCallIgnored
                    new File(u.getPath()).delete();
            } catch (Exception ignored) {
            }
        }
        save();
    }

    Intent viewIntent(Task t) {
        if (t.finalUri.isEmpty()) return null;
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(Uri.parse(t.finalUri), Util.mime(t.name));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    // ---------- loop ----------
    private void tick() {
        int active = 0;
        for (Task t : tasks) if (running(t.state)) active++;
        for (Task t : tasks) {
            if (t.state.equals("Queued") && !t.alive() && active < maxActive()) {
                t.start();
                active++;
            }
            t.tick();
            if (t.state.equals("Done") && !t.notified) {
                t.notified = true;
                notifyDone(t);
                save();
            }
        }
        if (++ticks % 4 == 0) save();
    }

    void ensureService() {
        if (activeCount() == 0 || DownloadService.running) return;
        try {
            Intent i = new Intent(ctx, DownloadService.class);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (Exception ignored) {
        }
    }

    private void notifyDone(Task t) {
        try {
            Intent v = viewIntent(t);
            if (v == null) v = new Intent(ctx, MainActivity.class);
            int nid = (int) (t.id % 100000);
            PendingIntent pi = PendingIntent.getActivity(ctx, nid, v,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = Util.builder(ctx, "done")
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Download complete")
                    .setContentText(t.name)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            ((NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE)).notify(nid + 10, n);
        } catch (Throwable ignored) {
        }
    }

    // ---------- persistence ----------
    void save() {
        try {
            JSONArray a = new JSONArray();
            for (Task t : tasks) a.put(t.toJson());
            File tmp = new File(sessionFile.getPath() + ".tmp");
            try (FileOutputStream os = new FileOutputStream(tmp)) {
                os.write(a.toString().getBytes("UTF-8"));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(sessionFile);
        } catch (Exception ignored) {
        }
    }

    private void load() {
        if (!sessionFile.exists()) return;
        try (FileInputStream is = new FileInputStream(sessionFile)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int r;
            while ((r = is.read(b)) >= 0) bo.write(b, 0, r);
            JSONArray a = new JSONArray(bo.toString("UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                try {
                    tasks.add(Task.fromJson(ctx, a.getJSONObject(i)));
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }
}
