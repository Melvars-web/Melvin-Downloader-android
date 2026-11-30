package com.melvin.downloader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;
import android.webkit.MimeTypeMap;

import java.util.Locale;
import java.util.regex.Pattern;

final class Util {
    static final Pattern URL = Pattern.compile("https?://[^\\s<>\"']+");

    private Util() {}

    static String fmt(long n) {
        double d = n;
        String[] u = {"B", "KB", "MB", "GB", "TB"};
        int i = 0;
        while (d >= 1024 && i < 4) {
            d /= 1024;
            i++;
        }
        return i == 0 ? ((long) d) + " B" : String.format(Locale.US, "%.1f %s", d, u[i]);
    }

    static String eta(long s) {
        if (s <= 0 || s > 8640000) return "";
        long h = s / 3600, m = (s % 3600) / 60, x = s % 60;
        if (h > 0) return h + "h " + String.format(Locale.US, "%02dm", m);
        if (m > 0) return m + "m " + String.format(Locale.US, "%02ds", x);
        return x + "s";
    }

    static String safeName(String n) {
        n = n.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
        if (n.length() > 150) n = n.substring(n.length() - 150);
        return n.isEmpty() ? "download.bin" : n;
    }

    static String mime(String name) {
        int i = name.lastIndexOf('.');
        String ext = i >= 0 ? name.substring(i + 1).toLowerCase(Locale.US) : "";
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m != null ? m : "application/octet-stream";
    }

    static Notification.Builder builder(Context c, String channel) {
        return Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, channel) : new Notification.Builder(c);
    }

    static void channels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("progress", "Download progress",
                NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("done", "Completed downloads",
                NotificationManager.IMPORTANCE_DEFAULT));
    }
}
