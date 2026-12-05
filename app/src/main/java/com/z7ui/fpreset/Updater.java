package com.z7ui.fpreset;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 检查更新：读 z7ui.cn 上的统一清单，比 versionCode。 */
public final class Updater {

    private static final String MANIFEST = "https://www.z7ui.cn/apps-archive/version.json";
    private static final String APK_BASE = "https://www.z7ui.cn/apps-archive/downloads/";

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static final class Info {
        public final String version;
        public final int versionCode;
        public final String notes;
        public final String apkUrl;

        Info(String version, int versionCode, String notes, String apkUrl) {
            this.version = version;
            this.versionCode = versionCode;
            this.notes = notes == null ? "" : notes;
            this.apkUrl = apkUrl;
        }
    }

    public interface Callback {
        void onDone(Info info);
    }

    private Updater() {
    }

    public static String currentVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    public static int currentVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return (int) pi.getLongVersionCode();
        } catch (Exception e) {
            return 0;
        }
    }

    public static void check(Context ctx, Callback cb) {
        final Context app = ctx.getApplicationContext();
        POOL.execute(() -> {
            final Info info = fetch(app);
            MAIN.post(() -> cb.onDone(info));
        });
    }

    private static Info fetch(Context ctx) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(MANIFEST).openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(7000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "z7ui-updater");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }

            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line);
                }
            }

            JSONObject root = new JSONObject(sb.toString());
            JSONObject apps = root.optJSONObject("apps");
            if (apps == null) {
                return null;
            }
            JSONObject me = apps.optJSONObject(AppMeta.KEY);
            if (me == null) {
                return null;
            }

            int remote = me.optInt("versionCode", 0);
            if (remote <= currentVersionCode(ctx)) {
                return null;
            }
            String apk = me.optString("apk", AppMeta.KEY + ".apk");
            return new Info(
                    me.optString("version", "?"),
                    remote,
                    me.optString("notes", ""),
                    APK_BASE + apk);
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
