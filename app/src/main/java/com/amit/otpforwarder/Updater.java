package com.amit.otpforwarder;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * In-app updates from GitHub. Reads update.json from the repository's main branch
 * ({"version": "2.2", "apk": "<url>", "notes": "..."}), or, if that file is missing, the latest
 * GitHub release. If that version is newer than the installed one, downloads the .apk and installs it.
 */
final class Updater {
    private Updater() {}

    static final String REPO = "amitran4812/SMSApp";
    private static final String MANIFEST = "https://raw.githubusercontent.com/" + REPO + "/main/update.json";
    private static final String LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final long DAY = 24L * 60 * 60 * 1000;

    static final class Release {
        String version, notes, apkUrl;
        long size;
    }

    static String installedVersion(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName;
        } catch (Exception e) {
            return "0";
        }
    }

    /** Compares "2.10.1" style versions; a leading "v" is ignored. */
    static int compare(String a, String b) {
        String[] x = a.replaceAll("^[vV]", "").split("[^0-9]+");
        String[] y = b.replaceAll("^[vV]", "").split("[^0-9]+");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    /** Network call: returns the latest release if it is newer than this app, else null. */
    static Release fetchNewer(Context c) throws Exception {
        Release r = fromManifest();
        if (r == null) r = fromLatestRelease();
        Prefs.get(c).edit().putLong("update_checked", System.currentTimeMillis()).apply();
        if (r == null || r.apkUrl == null || r.apkUrl.isEmpty() || r.version.isEmpty()) return null;
        return compare(r.version, installedVersion(c)) > 0 ? r : null;
    }

    private static Release fromManifest() throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(MANIFEST + "?t=" + System.currentTimeMillis() / 60000).openConnection();
        con.setRequestProperty("User-Agent", "SMSHub-updater");
        con.setConnectTimeout(15000);
        con.setReadTimeout(20000);
        int code = con.getResponseCode();
        if (code == 404) return null;
        if (code != 200) throw new Exception("GitHub answered " + code);
        String json;
        try (InputStream in = con.getInputStream()) { json = read(in); }
        JSONObject o = new JSONObject(json);
        Release r = new Release();
        r.version = o.optString("version", "").replaceAll("^[vV]", "");
        r.apkUrl = o.optString("apk", "");
        r.notes = o.optString("notes", "");
        r.size = o.optLong("size", 0);
        return r;
    }

    private static Release fromLatestRelease() throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(LATEST).openConnection();
        con.setRequestProperty("Accept", "application/vnd.github+json");
        con.setRequestProperty("User-Agent", "SMSHub-updater");
        con.setConnectTimeout(15000);
        con.setReadTimeout(20000);
        int code = con.getResponseCode();
        if (code == 404) return null; // no releases yet
        if (code != 200) throw new Exception("GitHub answered " + code);
        String json;
        try (InputStream in = con.getInputStream()) { json = read(in); }
        JSONObject o = new JSONObject(json);
        Release r = new Release();
        r.version = o.optString("tag_name", "").replaceAll("^[vV]", "");
        r.notes = o.optString("body", "");
        JSONArray assets = o.optJSONArray("assets");
        if (assets != null) for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            if (a.optString("name").toLowerCase().endsWith(".apk")) {
                r.apkUrl = a.optString("browser_download_url");
                r.size = a.optLong("size");
                break;
            }
        }
        return r;
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        return o.toString("UTF-8");
    }

    /** Quiet daily check when the app opens. Shows a dialog only if an update exists. */
    static void autoCheck(Activity a) {
        if (!Prefs.get(a).getBoolean("auto_update_check", true)) return;
        if (System.currentTimeMillis() - Prefs.get(a).getLong("update_checked", 0) < DAY) return;
        check(a, false);
    }

    /** Checks GitHub; when interactive, also says "You're up to date" or shows errors. */
    static void check(Activity a, boolean interactive) {
        Handler ui = new Handler(Looper.getMainLooper());
        ProgressDialog pd = null;
        if (interactive) {
            pd = new ProgressDialog(a);
            pd.setMessage("Checking for updates…");
            pd.setCancelable(false);
            pd.show();
        }
        ProgressDialog fpd = pd;
        new Thread(() -> {
            Release r = null;
            String err = null;
            try { r = fetchNewer(a); } catch (Exception e) { err = e.getMessage(); }
            Release fr = r;
            String ferr = err;
            ui.post(() -> {
                if (fpd != null) fpd.dismiss();
                if (a.isFinishing()) return;
                if (fr != null) offer(a, fr);
                else if (interactive) {
                    Toast.makeText(a, ferr != null ? "Couldn't check for updates: " + ferr
                            : "You're on the latest version (" + installedVersion(a) + ")", Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private static void offer(Activity a, Release r) {
        String notes = r.notes == null || r.notes.trim().isEmpty() ? "" : "\n\nWhat's new:\n" + r.notes.trim();
        new AlertDialog.Builder(a)
                .setTitle("Update available")
                .setMessage("Version " + r.version + " is ready (you have " + installedVersion(a) + ")."
                        + (r.size > 0 ? " Download size " + (r.size / 1024) + " KB." : "") + notes)
                .setPositiveButton("Update now", (d, w) -> download(a, r))
                .setNegativeButton("Later", null)
                .show();
    }

    private static void download(Activity a, Release r) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(a)
                    .setTitle("Allow updates")
                    .setMessage("Android needs your OK for SMS Hub to install its own updates. Turn on "
                            + "\"Allow from this source\", come back, and tap Update again.")
                    .setPositiveButton("Open setting", (d, w) -> a.startActivity(new Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()))))
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        ProgressDialog pd = new ProgressDialog(a);
        pd.setMessage("Downloading version " + r.version + "…");
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();
        Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            File f = new File(a.getCacheDir(), "update.apk");
            try {
                HttpURLConnection con = (HttpURLConnection) new URL(r.apkUrl).openConnection();
                con.setInstanceFollowRedirects(true);
                con.setRequestProperty("User-Agent", "SMSHub-updater");
                con.setConnectTimeout(15000);
                con.setReadTimeout(30000);
                long total = con.getContentLengthLong() > 0 ? con.getContentLengthLong() : r.size;
                try (InputStream in = con.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                    byte[] b = new byte[16384];
                    long done = 0;
                    int n;
                    while ((n = in.read(b)) > 0) {
                        out.write(b, 0, n);
                        done += n;
                        if (total > 0) { int pct = (int) (done * 100 / total); ui.post(() -> pd.setProgress(pct)); }
                    }
                }
                install(a, f);
                ui.post(pd::dismiss);
            } catch (Exception e) {
                ui.post(() -> {
                    pd.dismiss();
                    Toast.makeText(a, "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private static void install(Context c, File apk) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(c.getPackageName());
        int id = pi.createSession(params);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("app.apk", 0, apk.length())) {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                s.fsync(out);
            }
            Intent done = new Intent(c, InstallResultReceiver.class);
            PendingIntent p = PendingIntent.getBroadcast(c, id, done,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
            s.commit(p.getIntentSender());
        }
    }

    /** Receives the installer's answer; opens Android's "Update this app?" confirmation. */
    public static class InstallResultReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { c.startActivity(confirm); } catch (Exception ignored) { }
                }
            } else if (status != PackageInstaller.STATUS_SUCCESS) {
                String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Toast.makeText(c, "Update not installed" + (msg != null ? ": " + msg : ""), Toast.LENGTH_LONG).show();
            }
        }
    }
}
