package com.melvin.downloader;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One download. Multi-connection with dynamic segmentation: when a connection
 * finishes, it takes over half of the biggest unfinished piece.
 */
final class Task {
    static final int BUF = 256 * 1024;
    static final long MIN_SPLIT = 512 * 1024;
    static final String UA = "Mozilla/5.0 (Linux; Android 13) MelvinDownloader/1.0";

    static final class Seg {
        final long start;
        volatile long pos, end;
        boolean claimed;

        Seg(long s, long e, long p) {
            start = s;
            end = e;
            pos = p;
        }

        boolean done() {
            return pos > end;
        }

        long got() {
            return Math.max(0, Math.min(pos, end + 1) - start);
        }
    }

    private static long counter = 0;

    private static synchronized long nextId() {
        long v = System.currentTimeMillis();
        if (v <= counter) v = counter + 1;
        counter = v;
        return v;
    }

    final Context ctx;
    final long id;
    final String url, referer;
    final File part;
    final List<Seg> segs = new CopyOnWriteArrayList<>();
    final Object lock = new Object();

    String eff, name, finalUri = "";
    long size;
    int conns;
    boolean ranged, ready, notified;
    volatile String state = "Queued", error = "";
    volatile boolean stop;
    volatile long single;
    double speed;
    private long lastT = System.currentTimeMillis(), lastD;
    private Thread thread;
    private String lastResolved;

    private Task(Context ctx, long id, String url, String referer, int conns) {
        this.ctx = ctx;
        this.id = id;
        this.url = url;
        this.eff = url;
        this.referer = referer == null ? "" : referer;
        this.conns = conns;
        this.name = nameFromUrl(url);
        File d = ctx.getExternalFilesDir(null);
        if (d == null) d = ctx.getFilesDir();
        this.part = new File(d, id + ".part");
    }

    Task(Context ctx, String url, String referer, int conns) {
        this(ctx, nextId(), url, referer, conns);
    }

    private static String nameFromUrl(String u) {
        try {
            String p = new URL(u).getPath();
            String n = URLDecoder.decode(p.substring(p.lastIndexOf('/') + 1), "UTF-8");
            return Util.safeName(n.isEmpty() ? "download.bin" : n);
        } catch (Exception e) {
            return "download.bin";
        }
    }

    // ---------- control ----------
    boolean alive() {
        Thread t = thread;
        return t != null && t.isAlive();
    }

    synchronized void start() {
        if (alive()) return;
        stop = false;
        state = "Connecting";
        error = "";
        thread = new Thread(this::run, "dl-" + id);
        thread.start();
    }

    void pause() {
        stop = true;
        String s = state;
        if (s.equals("Queued") || s.equals("Connecting") || s.equals("Downloading")) state = "Paused";
    }

    long done() {
        if (state.equals("Done") && size > 0) return size;
        if (ranged) {
            long t = 0;
            for (Seg s : segs) t += s.got();
            return t;
        }
        return single;
    }

    void tick() {
        long now = System.currentTimeMillis(), d = done();
        if (now - lastT >= 500) {
            double inst = Math.max(0, (d - lastD) * 1000.0 / (now - lastT));
            speed = speed == 0 ? inst : speed * 0.6 + inst * 0.4;
            lastT = now;
            lastD = d;
        }
        if (!state.equals("Downloading")) speed = 0;
    }

    // ---------- worker ----------
    private void run() {
        try {
            if (!ready) prepare();
            if (stop) {
                state = "Paused";
                return;
            }
            state = "Downloading";
            if (ranged) runRanged();
            else runSingle();
            if (state.equals("Error")) return;
            if (stop) {
                state = "Paused";
                return;
            }
            finish();
        } catch (Exception e) {
            state = "Error";
            error = e.getMessage() == null ? e.toString() : e.getMessage();
        }
    }

    private HttpURLConnection open(String u, String range) throws IOException {
        for (int i = 0; i < 8; i++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept-Encoding", "identity");
            if (!referer.isEmpty()) c.setRequestProperty("Referer", referer);
            if (range != null) c.setRequestProperty("Range", range);
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("Bad redirect");
                u = new URL(new URL(u), loc).toString();
                continue;
            }
            if (code >= 400) {
                c.disconnect();
                throw new IOException("HTTP " + code);
            }
            lastResolved = u;
            return c;
        }
        throw new IOException("Too many redirects");
    }

    private void prepare() throws IOException {
        HttpURLConnection c = open(url, "bytes=0-0");
        try {
            eff = lastResolved;
            String cd = c.getHeaderField("Content-Disposition");
            if (cd != null) {
                String f = null;
                Matcher m = Pattern.compile("filename\\*\\s*=\\s*(?:UTF-8'')?([^;]+)", Pattern.CASE_INSENSITIVE).matcher(cd);
                if (m.find()) {
                    try {
                        f = URLDecoder.decode(m.group(1).trim(), "UTF-8");
                    } catch (Exception e) {
                        f = m.group(1).trim();
                    }
                } else {
                    m = Pattern.compile("filename\\s*=\\s*\"?([^\";]+)\"?", Pattern.CASE_INSENSITIVE).matcher(cd);
                    if (m.find()) f = m.group(1).trim();
                }
                if (f != null) name = Util.safeName(f.replace("\"", ""));
            }
            if (name.indexOf('.') < 0) {
                String ct = c.getContentType();
                if (ct != null) {
                    String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(ct.split(";")[0].trim());
                    if (ext != null) name = name + "." + ext;
                }
            }
            String cr = c.getHeaderField("Content-Range");
            if (c.getResponseCode() == 206 && cr != null && cr.indexOf('/') > 0) {
                try {
                    size = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
                    ranged = size > 0;
                } catch (NumberFormatException e) {
                    size = 0;
                    ranged = false;
                }
            } else {
                size = Math.max(0, c.getContentLengthLong());
                ranged = false;
            }
        } finally {
            c.disconnect();
        }
        segs.clear();
        if (ranged) {
            int n = (int) Math.max(1, Math.min(conns, size / MIN_SPLIT));
            long step = size / n;
            for (int i = 0; i < n; i++)
                segs.add(new Seg(i * step, i < n - 1 ? (i + 1) * step - 1 : size - 1, i * step));
            try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
                raf.setLength(size);
            }
        } else {
            new FileOutputStream(part).close();
        }
        ready = true;
    }

    private void runRanged() throws InterruptedException {
        for (Seg s : segs) s.claimed = false;
        int n = size > MIN_SPLIT ? conns : 1;
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Thread t = new Thread(this::worker);
            t.start();
            ts.add(t);
        }
        for (Thread t : ts) t.join();
    }

    private void worker() {
        try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
            while (!stop) {
                Seg s = claim();
                if (s == null) return;
                fetch(s, raf);
            }
        } catch (Exception e) {
            fail(String.valueOf(e.getMessage()));
        }
    }

    private Seg claim() {
        synchronized (lock) {
            for (Seg s : segs) {
                if (!s.claimed && !s.done()) {
                    s.claimed = true;
                    return s;
                }
            }
            Seg best = null;
            long rem = 0;
            for (Seg s : segs) {
                long r = s.end - s.pos + 1;
                if (s.claimed && r > rem) {
                    best = s;
                    rem = r;
                }
            }
            if (best == null || rem < MIN_SPLIT) return null;
            long mid = best.pos + rem / 2; // steal the back half of the biggest piece
            Seg n = new Seg(mid, best.end, mid);
            n.claimed = true;
            best.end = mid - 1;
            segs.add(n);
            return n;
        }
    }

    private void fetch(Seg seg, RandomAccessFile raf) throws IOException {
        int fails = 0;
        byte[] buf = new byte[BUF];
        while (seg.pos <= seg.end && !stop) {
            long p0 = seg.pos;
            HttpURLConnection c = null;
            try {
                c = open(eff, "bytes=" + seg.pos + "-" + seg.end);
                if (c.getResponseCode() != 206) throw new IOException("Server stopped honoring ranges");
                try (InputStream is = c.getInputStream()) {
                    while (!stop) {
                        long n = seg.end - seg.pos + 1;
                        if (n <= 0) return;
                        int r = is.read(buf, 0, (int) Math.min(BUF, n));
                        if (r < 0) break;
                        raf.seek(seg.pos);
                        raf.write(buf, 0, r);
                        seg.pos += r;
                    }
                }
                if (seg.pos <= seg.end && !stop) throw new IOException("Connection closed early");
            } catch (IOException e) {
                if (seg.pos > p0) fails = 0;
                if (++fails >= 6) {
                    fail(String.valueOf(e.getMessage()));
                    return;
                }
                try {
                    Thread.sleep(Math.min(fails, 4) * 1000L);
                } catch (InterruptedException ie) {
                    return;
                }
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    private void runSingle() throws IOException {
        single = 0;
        HttpURLConnection c = open(eff, null);
        try (InputStream is = c.getInputStream(); FileOutputStream os = new FileOutputStream(part)) {
            byte[] b = new byte[BUF];
            int r;
            while (!stop && (r = is.read(b)) >= 0) {
                os.write(b, 0, r);
                single += r;
            }
        } finally {
            c.disconnect();
        }
        if (stop) ready = false; // server can't resume: restart from zero next time
    }

    private void fail(String msg) {
        if (!state.equals("Paused")) {
            state = "Error";
            error = msg;
        }
        stop = true;
    }

    private void finish() throws IOException {
        if (ranged) {
            for (Seg s : segs) {
                if (!s.done()) {
                    state = "Error";
                    error = "Incomplete download";
                    return;
                }
            }
        } else if (size == 0) {
            size = single;
        }
        state = "Saving";
        publish();
        speed = 0;
        state = "Done";
    }

    /** Move the finished file into the public Downloads/MelvinDownloader folder. */
    private void publish() throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver r = ctx.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, Util.mime(name));
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MelvinDownloader");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("Cannot create file in Downloads");
            try (OutputStream os = r.openOutputStream(uri); InputStream is = new FileInputStream(part)) {
                copy(is, os);
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            r.update(uri, v, null, null);
            finalUri = uri.toString();
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "MelvinDownloader");
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("Cannot create Downloads folder");
            File out = new File(dir, name);
            int i = 1;
            int dot = name.lastIndexOf('.');
            String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
            while (out.exists()) out = new File(dir, base + " (" + (i++) + ")" + ext);
            try (OutputStream os = new FileOutputStream(out); InputStream is = new FileInputStream(part)) {
                copy(is, os);
            }
            finalUri = Uri.fromFile(out).toString();
        }
        //noinspection ResultOfMethodCallIgnored
        part.delete();
    }

    private static void copy(InputStream is, OutputStream os) throws IOException {
        byte[] b = new byte[1024 * 1024];
        int r;
        while ((r = is.read(b)) >= 0) os.write(b, 0, r);
    }

    // ---------- persistence ----------
    JSONObject toJson() throws JSONException {
        JSONObject j = new JSONObject();
        j.put("id", id).put("url", url).put("referer", referer).put("name", name).put("size", size)
                .put("ranged", ranged).put("conns", conns).put("state", state).put("final", finalUri);
        JSONArray a = new JSONArray();
        for (Seg s : segs) a.put(new JSONArray().put(s.start).put(s.end).put(s.pos));
        j.put("segs", a);
        return j;
    }

    static Task fromJson(Context ctx, JSONObject j) throws JSONException {
        Task t = new Task(ctx, j.getLong("id"), j.getString("url"), j.optString("referer"), j.optInt("conns", 16));
        t.name = j.optString("name", t.name);
        t.size = j.optLong("size");
        t.ranged = j.optBoolean("ranged");
        t.finalUri = j.optString("final");
        JSONArray a = j.optJSONArray("segs");
        if (a != null) {
            for (int i = 0; i < a.length(); i++) {
                JSONArray s = a.getJSONArray(i);
                t.segs.add(new Seg(s.getLong(0), s.getLong(1), s.getLong(2)));
            }
        }
        boolean done = "Done".equals(j.optString("state"));
        t.state = done ? "Done" : "Paused";
        t.notified = done;
        t.ready = !done && t.ranged && !t.segs.isEmpty() && t.part.exists();
        return t;
    }
}
