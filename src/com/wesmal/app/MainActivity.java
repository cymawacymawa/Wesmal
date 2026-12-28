package com.wesmal.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.app.PendingIntent;
import android.content.pm.PackageInstaller;
import android.provider.Settings;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.lang.ref.WeakReference;
import org.json.JSONArray;
import org.json.JSONObject;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.provider.MediaStore;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;

public class MainActivity extends Activity {
    private static final String HOST = "wesmal.app";
    private static final int REQ_CAM = 1, REQ_PICK = 2, REQ_MEDIA = 3;
    private WebView web;
    private PermissionRequest pendingPerm;
    private ValueCallback<Uri[]> fileCb;
    private static WeakReference<MainActivity> current;
    private volatile boolean downloading;
    private int cutoutTop = 0;

    private int imeH = 0;
    private void pushInsets() {
        if (web != null) web.evaluateJavascript("window.wesmalInsets&&wesmalInsets(" + cutoutTop + "," + imeH + ")", null);
    }

    @SuppressWarnings("deprecation")
    private void hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideBars();
            if (tempClip != null && leftApp) clearTempClip(true);
            else if (tempClip == null && getSharedPreferences("clip", 0).contains("t")) {
                // App wurde zwischendurch beendet: alten wesmal-Text trotzdem entfernen
                tempClip = getSharedPreferences("clip", 0).getString("t", null);
                clearTempClip(true);
            }
        }
    }

    /* Zwischenablage nur kurz: vertraulich markiert, wird beim Zurückkommen oder nach 2 Minuten geleert */
    private String tempClip = null;
    private boolean leftApp = false;
    private final android.os.Handler clipHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable clipTimeout = () -> clearTempClip(false);

    private void copyTemp(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText("wesmal", text);
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        cm.setPrimaryClip(clip);
        tempClip = text; leftApp = false;
        clipHandler.removeCallbacks(clipTimeout);
        clipHandler.postDelayed(clipTimeout, 120000);
        // Wecker, damit auch geleert wird, wenn wesmal im Hintergrund eingefroren ist
        getSharedPreferences("clip", 0).edit().putString("t", text).apply();
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
            long at = android.os.SystemClock.elapsedRealtime() + 120000;
            if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, at, clipAlarm());
            else am.set(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, at, clipAlarm());
        } catch (Exception ignored) {}
    }

    private android.app.PendingIntent clipAlarm() {
        return android.app.PendingIntent.getBroadcast(this, 7, new Intent(this, ClipReceiver.class),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
    }

    private void clearTempClip(boolean checkFirst) {
        String mine = tempClip;
        tempClip = null; leftApp = false;
        clipHandler.removeCallbacks(clipTimeout);
        getSharedPreferences("clip", 0).edit().remove("t").apply();
        try { ((android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE)).cancel(clipAlarm()); } catch (Exception ignored) {}
        if (mine == null) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (checkFirst) {
                // Nur leeren, wenn noch unser Text drinsteht (nicht etwas, das du selbst kopiert hast)
                ClipData c = cm.getPrimaryClip();
                if (c == null || c.getItemCount() == 0) return;
                CharSequence t = c.getItemAt(0).getText();
                if (t == null || !mine.contentEquals(t)) return;
            }
            if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
            else cm.setPrimaryClip(ClipData.newPlainText("", ""));
        } catch (Exception ignored) {}
    }

    static void notifyJs(String fn, String arg) {
        MainActivity a = current != null ? current.get() : null;
        if (a == null) return;
        String js = "window." + fn + "&&" + fn + "(" + JSONObject.quote(arg) + ")";
        a.runOnUiThread(() -> a.web.evaluateJavascript(js, null));
    }

    private void installFrom(String url) {
        if (downloading) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            notifyJs("wesmalDlFail", "perm");
            try { startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) {}
            return;
        }
        downloading = true;
        new Thread(() -> {
            PackageInstaller.Session session = null;
            try {
                HttpURLConnection c = null;
                String u = url;
                for (int hop = 0; hop < 6; hop++) {
                    c = (HttpURLConnection) new URL(u).openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(15000); c.setReadTimeout(30000);
                    c.setRequestProperty("Accept", "application/octet-stream");
                    int code = c.getResponseCode();
                    if (code >= 300 && code < 400) { u = new URL(new URL(u), c.getHeaderField("Location")).toString(); c.disconnect(); continue; }
                    if (code != 200) throw new Exception("HTTP " + code);
                    break;
                }
                long total = c.getContentLengthLong();
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                sp.setAppPackageName(getPackageName());
                if (total > 0) sp.setSize(total);
                int id = pi.createSession(sp);
                session = pi.openSession(id);
                try (InputStream in = c.getInputStream(); OutputStream out = session.openWrite("wesmal.apk", 0, total > 0 ? total : -1)) {
                    byte[] buf = new byte[65536]; long done = 0; int n, last = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n); done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : -1;
                        if (pct != last) { last = pct; notifyJs("wesmalDl", String.valueOf(pct)); }
                    }
                    session.fsync(out);
                }
                Intent cb = new Intent(this, InstallReceiver.class);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent pend = PendingIntent.getBroadcast(this, id, cb, flags);
                notifyJs("wesmalDl", "100");
                session.commit(pend.getIntentSender());
                session = null;
            } catch (Exception e) {
                if (session != null) session.abandon();
                notifyJs("wesmalDlFail", String.valueOf(e.getMessage()));
            } finally { downloading = false; }
        }).start();
    }


    /* ---------- Eigene Fotoauswahl (wie bei Discord): letzte Fotos direkt in der App ---------- */
    private String[] mediaPerms() {
        if (Build.VERSION.SDK_INT >= 34) return new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        if (Build.VERSION.SDK_INT >= 33) return new String[]{Manifest.permission.READ_MEDIA_IMAGES};
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }
    private boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }
    String mediaState() {
        if (Build.VERSION.SDK_INT >= 33 ? has(Manifest.permission.READ_MEDIA_IMAGES) : has(Manifest.permission.READ_EXTERNAL_STORAGE)) return "full";
        if (Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) return "partial";
        boolean asked = getPreferences(MODE_PRIVATE).getBoolean("mediaAsked", false);
        // Schon gefragt und Android zeigt den Dialog nicht mehr an: nur noch über die App-Einstellungen
        if (asked && !shouldShowRequestPermissionRationale(mediaPerms()[0])) return "blocked";
        return "none";
    }
    private String recentImages(int offset, int limit) {
        JSONArray out = new JSONArray();
        String[] cols = {MediaStore.Images.Media._ID};
        try (Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, null, null,
                MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (c != null && c.moveToPosition(offset)) {
                do { out.put(c.getLong(0)); } while (out.length() < limit && c.moveToNext());
            }
        } catch (Exception ignored) {}
        return out.toString();
    }
    private int orientation(long id) {
        try (Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Images.Media.ORIENTATION}, MediaStore.Images.Media._ID + "=?", new String[]{String.valueOf(id)}, null)) {
            if (c != null && c.moveToFirst()) return c.getInt(0);
        } catch (Exception ignored) {}
        return 0;
    }
    private static Bitmap rotate(Bitmap b, int deg) {
        if (b == null || deg % 360 == 0) return b;
        Matrix m = new Matrix(); m.postRotate(deg);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }
    /* Bild verkleinert laden, Drehung aus den Fotodaten wird beachtet */
    private Bitmap loadImage(long id, int maxSide) throws Exception {
        Uri uri = android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
        if (Build.VERSION.SDK_INT >= 28) {
            android.graphics.ImageDecoder.Source src = android.graphics.ImageDecoder.createSource(getContentResolver(), uri);
            return android.graphics.ImageDecoder.decodeBitmap(src, (dec, info, s) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight(), m = Math.max(w, h);
                if (m > maxSide) dec.setTargetSize(Math.max(1, w * maxSide / m), Math.max(1, h * maxSide / m));
                dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        }
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
        int sample = 1, m = Math.max(o.outWidth, o.outHeight);
        while (m / (sample * 2) >= maxSide) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options(); o2.inSampleSize = sample;
        Bitmap b;
        try (InputStream in = getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(in, null, o2); }
        return rotate(b, orientation(id));
    }
    private WebResourceResponse mediaResponse(String path) {
        try {
            boolean thumb = path.startsWith("/media/t/");
            long id = Long.parseLong(path.substring(9));
            if (mediaState().equals("none") || mediaState().equals("blocked")) return null;
            Bitmap b = null;
            if (thumb && Build.VERSION.SDK_INT >= 29) {
                try { b = getContentResolver().loadThumbnail(android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), new android.util.Size(300, 300), null); } catch (Exception ignored) {}
            }
            if (b == null) b = loadImage(id, thumb ? 300 : 1600);
            if (b == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, thumb ? 80 : 92, bo);
            b.recycle();
            HashMap<String, String> h = new HashMap<>();
            h.put("Cache-Control", thumb ? "max-age=86400" : "no-store");
            return new WebResourceResponse("image/jpeg", null, 200, "OK", h, new ByteArrayInputStream(bo.toByteArray()));
        } catch (Exception e) { return null; }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = new WeakReference<>(this);
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0C0B10"));
        setContentView(web);

        if (Build.VERSION.SDK_INT >= 28) {
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                ? android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        hideBars();

        web.setOnApplyWindowInsetsListener((v, ins) -> {
            int ime = 0, cut = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                ime = ins.getInsets(WindowInsets.Type.ime()).bottom;
            } else {
                ime = Math.max(0, ins.getSystemWindowInsetBottom());
            }
            if (Build.VERSION.SDK_INT >= 28 && ins.getDisplayCutout() != null) cut = ins.getDisplayCutout().getSafeInsetTop();
            float d = getResources().getDisplayMetrics().density;
            cutoutTop = Math.round(cut / d);
            imeH = Math.round(ime / d);
            pushInsets();
            return ins;
        });
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);

        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (HOST.equals(u.getHost())) {
                    String path = u.getPath();
                    if (path == null || path.equals("/")) path = "/index.html";
                    if (path.matches("/media/[tf]/\\d+")) return mediaResponse(path);
                    try {
                        InputStream in = getAssets().open(path.substring(1));
                        String mime = path.endsWith(".html") ? "text/html" : path.endsWith(".png") ? "image/png" : "application/octet-stream";
                        return new WebResourceResponse(mime, "utf-8", in);
                    } catch (Exception e) { return null; }
                }
                return null;
            }
            @Override
            public void onPageFinished(WebView view, String url) { pushInsets(); }
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest r) {
                runOnUiThread(() -> {
                    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        r.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                    } else {
                        pendingPerm = r;
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAM);
                    }
                });
            }
            @Override
            public android.graphics.Bitmap getDefaultVideoPoster() {
                // Kein grauer Play-Knopf, bevor das Kamerabild läuft
                return android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888);
            }
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                try { startActivityForResult(Intent.createChooser(i, "Foto wählen"), REQ_PICK); }
                catch (Exception e) { fileCb = null; return false; }
                return true;
            }
        });
        if (b != null) web.restoreState(b); else web.loadUrl("https://" + HOST + "/index.html");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == REQ_CAM && pendingPerm != null) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED)
                pendingPerm.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
            else pendingPerm.deny();
            pendingPerm = null;
        }
        if (code == REQ_MEDIA) notifyJs("wesmalMedia", mediaState());
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        if (code == REQ_PICK && fileCb != null) {
            Uri[] r = null;
            if (result == RESULT_OK && data != null && data.getData() != null) r = new Uri[]{data.getData()};
            fileCb.onReceiveValue(r);
            fileCb = null;
        }
    }

    @Override
    protected void onPause() { super.onPause(); if (tempClip != null) leftApp = true; web.evaluateJavascript("window.wesmalPause&&wesmalPause()", null); }

    @Override
    protected void onResume() { super.onResume(); web.evaluateJavascript("window.wesmalResume&&wesmalResume()", null); }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        web.evaluateJavascript("window.wesmalBack?wesmalBack():false", v -> {
            if (!"true".equals(v)) MainActivity.super.onBackPressed();
        });
    }

    class Bridge {
        @JavascriptInterface
        public void copyTemp(String text) { runOnUiThread(() -> MainActivity.this.copyTemp(text)); }
        @JavascriptInterface
        public void copy(String text) {
            runOnUiThread(() -> MainActivity.this.copyTemp(text));
        }
        @JavascriptInterface
        public void haptic() { runOnUiThread(() -> web.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)); }
        @JavascriptInterface
        public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "0"; }
        }
        @JavascriptInterface
        public void install(String url) {
            if (url == null || !url.startsWith("https://github.com/")) return;
            runOnUiThread(() -> installFrom(url));
        }
        @JavascriptInterface
        public boolean openYazio() {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.yazio.android");
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { startActivity(i); return true; } catch (Exception e) { return false; }
        }
        @JavascriptInterface
        public String mediaState() { return MainActivity.this.mediaState(); }
        @JavascriptInterface
        public String recent(int offset, int limit) { return recentImages(Math.max(0, offset), Math.min(Math.max(1, limit), 200)); }
        @JavascriptInterface
        public void askMedia() {
            runOnUiThread(() -> {
                if (MainActivity.this.mediaState().equals("blocked")) {
                    try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) {}
                    return;
                }
                getPreferences(MODE_PRIVATE).edit().putBoolean("mediaAsked", true).apply();
                requestPermissions(mediaPerms(), REQ_MEDIA);
            });
        }
        @JavascriptInterface
        public void share(String text) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(i, "Code teilen"));
                } catch (Exception ignored) {}
            });
        }
        @JavascriptInterface
        public void open(String url) {
            if (url == null || !url.startsWith("https://")) return;
            runOnUiThread(() -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {} });
        }
    }
}
