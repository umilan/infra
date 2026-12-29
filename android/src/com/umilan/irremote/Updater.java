package com.umilan.irremote;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Self-update for Android 9. Reads version.json from umilan/infra (several
 * GitHub-backed CDNs, newest-fresh first), and if it names a higher
 * versionCode than the installed app, downloads the APK and hands it to the
 * system installer via {@link ApkProvider}.
 *
 * Mirrors the yama-remo flow, minus the Android-4.x TLS shims — API 28's
 * HttpsURLConnection trusts modern CAs out of the box.
 *
 * version.json: {"versionCode": 4, "versionName": "1.2", "apk": "<url or path>"}
 * "apk" may be absolute or relative to the version.json URL.
 */
class Updater {

    private static final String TAG = "Updater";

    /** version.json sources, in order. githack caches only minutes; jsDelivr @main up to ~12h. */
    static final String[] AUTO_URLS = {
            "https://raw.githack.com/umilan/infra/main/android/version.json",
            "https://cdn.jsdelivr.net/gh/umilan/infra@main/android/version.json",
            "https://raw.githubusercontent.com/umilan/infra/main/android/version.json",
    };
    /** Ask jsDelivr to drop its cached @main copy before checking. */
    static final String PURGE_URL =
            "https://purge.jsdelivr.net/gh/umilan/infra@main/android/version.json";

    static class Info {
        int versionCode;
        String versionName;
        String apkUrl;
        boolean newer;     // higher versionCode than the installed app
        String source = "";
        String report = "";
    }

    /** Always returns what the newest reachable source has; Info.newer says if it's an update. */
    static Info check(Context ctx) throws Exception {
        try { httpGet(PURGE_URL); Thread.sleep(800); } catch (Exception ignored) { }

        int current = ctx.getPackageManager()
                .getPackageInfo(ctx.getPackageName(), 0).versionCode;

        Info best = null;
        StringBuilder report = new StringBuilder();
        for (String jsonUrl : AUTO_URLS) {
            String host = hostOf(jsonUrl);
            try {
                JSONObject j = new JSONObject(new String(httpGet(jsonUrl), "UTF-8"));
                Info i = new Info();
                i.versionCode = j.getInt("versionCode");
                i.versionName = j.optString("versionName", String.valueOf(i.versionCode));
                String apk = j.optString("apk", "");
                i.apkUrl = new URL(new URL(jsonUrl), apk).toString();
                i.source = host;
                report.append("\n").append(host).append(": v").append(i.versionName);
                if (best == null || i.versionCode > best.versionCode) best = i;
            } catch (Exception e) {
                report.append("\n").append(host).append(": ").append(e.getClass().getSimpleName());
            }
        }
        if (best == null) throw new IOException("no update source reachable:" + report);
        best.newer = best.versionCode > current;
        best.report = report.toString().trim();
        Log.i(TAG, "current=" + current + " best=" + best.versionCode
                + " (" + best.versionName + ") newer=" + best.newer + report);
        return best;
    }

    /** Downloads the APK into app-private external storage, served later by ApkProvider. */
    static File download(Context ctx, Info info) throws Exception {
        byte[] data = httpGet(info.apkUrl);
        if (data.length < 1000 || data[0] != 'P' || data[1] != 'K') {
            throw new IOException("not an APK (" + data.length + " bytes)");
        }
        File f = ApkProvider.updateFile(ctx);
        FileOutputStream out = new FileOutputStream(f);
        out.write(data);
        out.close();
        Log.i(TAG, "downloaded " + data.length + " bytes to " + f);
        return f;
    }

    /** Launches the system package installer on the downloaded APK. */
    static void install(Context ctx, File apk) {
        android.net.Uri uri = android.net.Uri.parse(
                "content://com.umilan.irremote.fileprovider/update");
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ctx.startActivity(i);
    }

    // ---- plain HTTP GET with redirect following (API 28 TLS is fine) ------

    static byte[] httpGet(String urlStr) throws Exception {
        for (int hop = 0; hop < 6; hop++) {
            URL u = new URL(urlStr);
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "irremote-updater");
            c.setRequestProperty("Accept", "*/*");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("redirect without Location");
                urlStr = new URL(u, loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("HTTP " + code);
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            c.disconnect();
            return bo.toByteArray();
        }
        throw new IOException("too many redirects");
    }

    private static String hostOf(String url) {
        try { return new URL(url).getHost(); } catch (Exception e) { return url; }
    }
}
