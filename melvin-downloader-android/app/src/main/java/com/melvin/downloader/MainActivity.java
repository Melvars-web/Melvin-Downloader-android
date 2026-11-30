package com.melvin.downloader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;

public class MainActivity extends Activity {
    static final int BG = 0xFF12141A, PANEL = 0xFF1A1D26, PANEL2 = 0xFF242836, FG = 0xFFE8EAF0,
            MUTED = 0xFF8B93A7, ACCENT = 0xFF4F8CFF, ACCENT_H = 0xFF6AA0FF, GREEN = 0xFF3ECF8E, RED = 0xFFFF5D6C;
    static final int DARK = android.R.style.Theme_Material_Dialog_Alert;
    static final int[] CONNS = {1, 2, 4, 8, 16, 32};
    static final int[] MAXA = {1, 2, 3, 4, 5, 8};

    private Manager mgr;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Task> rows = new ArrayList<>();
    private Adapter adapter;
    private TextView tvSpeed, tvEmpty, tvBanner;
    private LinearLayout banner;
    private String lastClip = "", bannerUrl = "";

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            refreshNow();
            handler.postDelayed(this, 500);
        }
    };

    // ---------- lifecycle ----------
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        mgr = Manager.get(this);
        if (Build.VERSION.SDK_INT < 29) StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        if (Build.VERSION.SDK_INT <= 28 && checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE")
                != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"}, 2);
        buildUi();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        mgr.save();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return;
            CharSequence cs = cd.getItemAt(0).coerceToText(this);
            if (cs == null) return;
            String s = cs.toString().trim();
            if (s.matches("(?s)https?://\\S+") && !s.equals(lastClip) && !mgr.has(s)) {
                lastClip = s;
                bannerUrl = s;
                tvBanner.setText(s);
                banner.setVisibility(View.VISIBLE);
            }
        } catch (Exception ignored) {
        }
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        int added = 0;
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            String t = i.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null) added = addUrls(t);
        } else if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) {
            Uri d = i.getData();
            String sc = d.getScheme();
            if ("http".equals(sc) || "https".equals(sc)) added = mgr.add(d.toString(), "") ? 1 : 0;
        } else {
            return;
        }
        if (added > 0) {
            Toast.makeText(this, "Added to Melvin Downloader", Toast.LENGTH_SHORT).show();
            finish(); // back to the browser; progress shows in the notification
        } else {
            Toast.makeText(this, "No new download link found", Toast.LENGTH_SHORT).show();
        }
    }

    private int addUrls(String text) {
        int n = 0;
        Matcher m = Util.URL.matcher(text);
        while (m.find()) if (mgr.add(m.group(), "")) n++;
        return n;
    }

    // ---------- UI building ----------
    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView tv(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private TextView btn(String s) {
        TextView t = tv(s, 13, ACCENT_H, true);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setClickable(true);
        return t;
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(18), dp(14), dp(8), dp(6));
        TextView title = tv("\u2B07  Melvin", 22, ACCENT_H, true);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        tvSpeed = tv("", 13, MUTED, false);
        head.addView(tvSpeed);
        final TextView more = tv("\u22EE", 24, FG, true);
        more.setPadding(dp(14), dp(4), dp(14), dp(4));
        more.setOnClickListener(v -> showMenu(more));
        head.addView(more);
        col.addView(head);

        banner = new LinearLayout(this);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(14), dp(4), dp(6), dp(4));
        banner.setBackground(round(PANEL2, 12));
        banner.setVisibility(View.GONE);
        tvBanner = tv("", 12, FG, false);
        tvBanner.setSingleLine(true);
        tvBanner.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        banner.addView(tvBanner, new LinearLayout.LayoutParams(0, -2, 1));
        TextView dl = btn("Download");
        dl.setOnClickListener(v -> {
            mgr.add(bannerUrl, "");
            banner.setVisibility(View.GONE);
            refreshNow();
        });
        TextView x = btn("\u2715");
        x.setOnClickListener(v -> banner.setVisibility(View.GONE));
        banner.addView(dl);
        banner.addView(x);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.setMargins(dp(14), dp(4), dp(14), dp(4));
        col.addView(banner, bp);

        FrameLayout body = new FrameLayout(this);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(0, dp(4), 0, dp(96));
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemLongClickListener((AdapterView<?> p, View v, int pos, long id) -> {
            confirmRemove(rows.get(pos));
            return true;
        });
        body.addView(list, new FrameLayout.LayoutParams(-1, -1));
        tvEmpty = tv("No downloads yet\n\nTap + to add a link, or use Share \u2192 Melvin Downloader\nin your browser.",
                14, MUTED, false);
        tvEmpty.setGravity(Gravity.CENTER);
        body.addView(tvEmpty, new FrameLayout.LayoutParams(-1, -1));
        col.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView fab = tv("+", 32, 0xFFFFFFFF, false);
        fab.setGravity(Gravity.CENTER);
        GradientDrawable oval = new GradientDrawable();
        oval.setShape(GradientDrawable.OVAL);
        oval.setColor(ACCENT);
        fab.setBackground(oval);
        fab.setElevation(dp(6));
        fab.setClickable(true);
        fab.setOnClickListener(v -> addDialog(""));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.BOTTOM | Gravity.END);
        fp.setMargins(0, 0, dp(20), dp(24));
        root.addView(fab, fp);

        setContentView(root);
    }

    // ---------- list ----------
    private static final class VH {
        TextView name, info, a, b;
        ProgressBar bar;
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int i) {
            return rows.get(i);
        }

        @Override
        public long getItemId(int i) {
            return rows.get(i).id;
        }

        @Override
        public View getView(int i, View v, ViewGroup p) {
            if (v == null) v = createRow();
            bind((VH) v.getTag(), rows.get(i));
            return v;
        }
    }

    private View createRow() {
        VH vh = new VH();
        LinearLayout outer = new LinearLayout(this);
        outer.setPadding(dp(14), dp(5), dp(14), dp(5));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(12), dp(8));
        card.setBackground(round(PANEL, 14));
        outer.addView(card, new LinearLayout.LayoutParams(-1, -2));

        vh.name = tv("", 15, FG, true);
        vh.name.setSingleLine(true);
        vh.name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        vh.info = tv("", 12, MUTED, false);
        vh.bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        vh.bar.setMax(1000);
        vh.bar.setProgressBackgroundTintList(ColorStateList.valueOf(PANEL2));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(6));
        bp.setMargins(0, dp(10), dp(4), dp(4));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END);
        vh.a = btn("");
        vh.b = btn("Remove");
        row.addView(vh.a);
        row.addView(vh.b);
        card.addView(vh.name);
        card.addView(vh.info);
        card.addView(vh.bar, bp);
        card.addView(row);
        outer.setTag(vh);
        return outer;
    }

    private void bind(VH vh, final Task t) {
        String st = t.state;
        long size = t.size, d = t.done();
        vh.name.setText(t.name);
        vh.bar.setProgress(size > 0 ? (int) (d * 1000 / size) : 0);
        int col = st.equals("Done") ? GREEN : st.equals("Error") ? RED : ACCENT;
        vh.bar.setProgressTintList(ColorStateList.valueOf(col));

        StringBuilder s = new StringBuilder();
        s.append(size > 0 ? Util.fmt(d) + " / " + Util.fmt(size) : Util.fmt(d));
        if (st.equals("Downloading") && t.speed > 1) {
            s.append("  \u2022  ").append(Util.fmt((long) t.speed)).append("/s");
            if (size > 0) {
                String e = Util.eta((long) ((size - d) / t.speed));
                if (!e.isEmpty()) s.append("  \u2022  ").append(e);
            }
        }
        s.append("  \u2022  ").append(st.equals("Error") ? "Error: " + t.error : st);
        vh.info.setText(s.toString());
        vh.info.setTextColor(st.equals("Error") ? RED : MUTED);

        if (st.equals("Done")) {
            vh.a.setText("Open");
            vh.a.setOnClickListener(v -> openFile(t));
        } else if (st.equals("Paused") || st.equals("Error")) {
            vh.a.setText("Resume");
            vh.a.setOnClickListener(v -> {
                mgr.resume(t);
                refreshNow();
            });
        } else {
            vh.a.setText("Pause");
            vh.a.setOnClickListener(v -> {
                mgr.pause(t);
                refreshNow();
            });
        }
        vh.b.setOnClickListener(v -> confirmRemove(t));
    }

    private void refreshNow() {
        rows.clear();
        for (int i = mgr.tasks.size() - 1; i >= 0; i--) rows.add(mgr.tasks.get(i));
        adapter.notifyDataSetChanged();
        double speed = 0;
        for (Task t : rows) speed += t.speed;
        tvSpeed.setText(speed > 1 ? Util.fmt((long) speed) + "/s" : "");
        tvEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ---------- actions ----------
    private void openFile(Task t) {
        Intent i = mgr.viewIntent(t);
        try {
            if (i == null) throw new Exception();
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "No app can open this file. It is in Downloads/MelvinDownloader.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void confirmRemove(final Task t) {
        new AlertDialog.Builder(this, DARK).setTitle(t.name)
                .setItems(new String[]{"Remove from list", "Remove and delete file"}, (d, w) -> {
                    mgr.remove(t, w == 1);
                    refreshNow();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void addDialog(String prefill) {
        final EditText et = new EditText(this);
        et.setHint("https://example.com/file.zip");
        et.setText(prefill);
        et.setMinLines(4);
        et.setGravity(Gravity.TOP);
        et.setTextColor(FG);
        et.setHintTextColor(MUTED);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(round(PANEL2, 10));
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData cd = cm.getPrimaryClip();
            if (prefill.isEmpty() && cd != null && cd.getItemCount() > 0) {
                CharSequence c = cd.getItemAt(0).coerceToText(this);
                if (c != null && c.toString().trim().matches("(?s)https?://\\S+")) et.setText(c.toString().trim());
            }
        } catch (Exception ignored) {
        }
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(et, new FrameLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this, DARK).setTitle("Add downloads (one link per line)").setView(wrap)
                .setPositiveButton("Download", (d, w) -> {
                    int n = addUrls(et.getText().toString());
                    Toast.makeText(this, n > 0 ? n + " added" : "No valid link found", Toast.LENGTH_SHORT).show();
                    refreshNow();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void showMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, "Settings");
        pm.getMenu().add(0, 2, 1, "Pause all");
        pm.getMenu().add(0, 3, 2, "Resume all");
        pm.getMenu().add(0, 4, 3, "Clear completed");
        pm.getMenu().add(0, 5, 4, "Browser integration");
        pm.setOnMenuItemClickListener(it -> {
            switch (it.getItemId()) {
                case 1:
                    settingsDialog();
                    break;
                case 2:
                    mgr.pauseAll();
                    break;
                case 3:
                    mgr.resumeAll();
                    break;
                case 4:
                    mgr.clearDone();
                    break;
                case 5:
                    helpDialog();
                    break;
                default:
                    return false;
            }
            refreshNow();
            return true;
        });
        pm.show();
    }

    private void settingsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(10), dp(22), 0);
        final Spinner sc = spinner(CONNS, mgr.conns());
        final Spinner sm = spinner(MAXA, mgr.maxActive());
        box.addView(tv("Connections per download", 13, MUTED, false));
        box.addView(sc);
        TextView l2 = tv("Simultaneous downloads", 13, MUTED, false);
        l2.setPadding(0, dp(14), 0, 0);
        box.addView(l2);
        box.addView(sm);
        TextView note = tv("Applies to new downloads. More connections is not always faster - many servers "
                + "limit each connection.", 12, MUTED, false);
        note.setPadding(0, dp(14), 0, 0);
        box.addView(note);
        new AlertDialog.Builder(this, DARK).setTitle("Settings").setView(box)
                .setPositiveButton("Save", (d, w) ->
                        mgr.setSettings(CONNS[sc.getSelectedItemPosition()], MAXA[sm.getSelectedItemPosition()]))
                .setNegativeButton("Cancel", null).show();
    }

    private Spinner spinner(int[] vals, int current) {
        String[] labels = new String[vals.length];
        int sel = 0;
        for (int i = 0; i < vals.length; i++) {
            labels[i] = String.valueOf(vals[i]);
            if (vals[i] == current) sel = i;
        }
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        s.setSelection(sel);
        return s;
    }

    private void helpDialog() {
        String msg = "Chrome and most Android browsers can't plug in a download manager, so Melvin "
                + "works through these:\n\n"
                + "1.  Share:  long-press a link (or tap the browser's Share) \u2192 Melvin Downloader.\n\n"
                + "2.  Open with:  for links to files (zip, apk, mp4, pdf...) choose Melvin Downloader "
                + "when Android asks which app to use.\n\n"
                + "3.  Copy a link:  open Melvin and tap the Download bar that appears.\n\n"
                + "4.  Tap + and paste one or many links.\n\n"
                + "Downloads continue in the background with a notification. Finished files are saved in "
                + "Downloads/MelvinDownloader.";
        new AlertDialog.Builder(this, DARK).setTitle("Browser integration").setMessage(msg)
                .setPositiveButton("OK", null).show();
    }
}
