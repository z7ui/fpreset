package com.z7ui.fpreset;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 无障碍服务：唯一常驻组件。做两件事：
 * 1) 用 root 读 dumpsys fingerprint，检测「安全文件夹用指纹认证过」→ 写待复位标记；
 * 2) 检测回到桌面 → 立刻弹透明指纹复位框。
 * 不需要前台服务，因此没有常驻通知。
 */
public class AutoResetService extends AccessibilityService {

    private static final String TAG = "FpResetAuto";
    private static final String PREFS = "fpreset_prefs";
    public static final String K_PENDING = "sf_pending_at";
    private static final long WINDOW_MS = 30 * 60 * 1000L;
    /** 轮询 dumpsys 的间隔：5 秒，别太频繁（每轮都要 fork 一次 su）。 */
    private static final long POLL_MS = 5_000L;
    private static final String K_LAST_ACCEPT = "last_sf_accept";
    private static final String K_BOOT_ID = "boot_marker";
    private static final Pattern P_SF_ACCEPT =
            Pattern.compile("\"id\":150[^}]*?\"accept\":(\\d+)");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String homePkg = "com.sec.android.app.launcher";
    private String lastPkg;
    private long lastTriggerAt = 0L;
    private long lastRootPoll = 0L;
    private long lastRootTry = 0L;
    private int lastSfAccept = -1;
    private long lastFormatWarn = 0L;

    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            pollRootFingerprint();
            handler.postDelayed(this, POLL_MS);
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = getPackageManager().resolveActivity(home, 0);
        if (ri != null && ri.activityInfo != null) {
            homePkg = ri.activityInfo.packageName;
        }
        Log.d(TAG, "service connected, home=" + homePkg);
        handler.post(loop);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(loop);
        super.onDestroy();
    }

    /** 用开机时长拼一个标记，用来判断计数是否跨了重启。 */
    private String bootMarker() {
        long up = android.os.SystemClock.elapsedRealtime() / 60000L;  // 分钟
        return String.valueOf(up / 60L);  // 小时粒度，够用
    }

    private boolean screenOn() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isInteractive();
    }

    private void pollRootFingerprint() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean rootOk = sp.getBoolean("root_ok", false);
        long now = System.currentTimeMillis();

        if (!rootOk) {
            if (now - lastRootTry < 30_000L) {
                return;
            }
            lastRootTry = now;
            String path = RootShell.available();
            if (path.isEmpty()) {
                return;
            }
            sp.edit().putBoolean("root_ok", true).apply();
            Log.d(TAG, "root granted via " + path);
            rootOk = true;
        }

        if (!screenOn()) {
            return;
        }
        if (now - lastRootPoll < 2000L) {
            return;
        }
        lastRootPoll = now;

        String out = RootShell.exec("dumpsys fingerprint", 3000);
        if (out.isEmpty()) {
            return;
        }
        Matcher m = P_SF_ACCEPT.matcher(out);
        if (!m.find()) {
            // 正则没匹配：可能是 ROM 改了 dumpsys 格式，记一次便于排查
            if (now - lastFormatWarn > 10 * 60_000L) {
                lastFormatWarn = now;
                Log.w(TAG, "dumpsys fingerprint 格式未匹配(id:150)，自动检测可能失效");
            }
            return;
        }
        int acc;
        try {
            acc = Integer.parseInt(m.group(1));
        } catch (Exception e) {
            return;
        }
        // 基线从 SharedPreferences 读，服务重启不会丢；
        // 但系统重启后计数会归零，所以用开机标记区分，归零时只更新基线不触发。
        if (lastSfAccept < 0) {
            boolean sameBoot = sp.getString(K_BOOT_ID, "").equals(bootMarker());
            int saved = sp.getInt(K_LAST_ACCEPT, -1);
            if (sameBoot && saved >= 0) {
                lastSfAccept = saved;
            } else {
                lastSfAccept = acc;
                sp.edit().putInt(K_LAST_ACCEPT, acc).putString(K_BOOT_ID, bootMarker()).apply();
                Log.d(TAG, "sf accept baseline = " + acc);
                return;
            }
        }
        if (acc > lastSfAccept) {
            lastSfAccept = acc;
            sp.edit().putInt(K_LAST_ACCEPT, acc).putString(K_BOOT_ID, bootMarker())
                    .putLong(K_PENDING, now).apply();
            Log.d(TAG, "sf fingerprint auth detected -> pending reset (acc=" + acc + ")");
            Db.get(this).log("sf_open", "指纹", true);
        } else if (acc < lastSfAccept) {
            // 计数倒退，多半是系统重启或 HAL 重置，只更新基线
            lastSfAccept = acc;
            sp.edit().putInt(K_LAST_ACCEPT, acc).apply();
            Log.d(TAG, "sf accept counter reset -> baseline " + acc);
        } else {
            lastSfAccept = acc;
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return;
        }
        CharSequence cs = event.getPackageName();
        if (cs == null) {
            return;
        }
        String pkg = cs.toString();
        if (pkg.equals(lastPkg)) {
            return;
        }
        lastPkg = pkg;

        if (!pkg.equals(homePkg)) {
            return;
        }

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!sp.getBoolean(MainActivity.K_AUTO_RESET, true)) {
            return;
        }
        long pending = sp.getLong(K_PENDING, 0L);
        if (pending == 0L) {
            return;
        }
        if (System.currentTimeMillis() - pending > WINDOW_MS) {
            sp.edit().remove(K_PENDING).apply();
            return;
        }
        if (System.currentTimeMillis() - lastTriggerAt < 20_000L) {
            return;
        }
        lastTriggerAt = System.currentTimeMillis();
        sp.edit().remove(K_PENDING).apply();

        Log.d(TAG, "home + pending -> trigger reset");
        Db.get(this).log("sf_leave", "自动", true);
        Intent i = new Intent(this, PromptActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_NO_ANIMATION
                | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        try {
            startActivity(i);
        } catch (Exception e) {
            Log.e(TAG, "startActivity failed: " + e);
        }
    }

    @Override
    public void onInterrupt() {
    }
}
