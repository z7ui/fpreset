package com.z7ui.fpreset;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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
 * 无障碍服务：唯一常驻组件（无需前台通知）。
 *
 * 1) root 侧常驻循环每 2 秒把「安全文件夹(user 150)指纹认证计数」写进私有状态文件，
 *    这里每 2 秒读一次文件（几乎零成本），计数增加 = 刚用指纹进过安全文件夹 → 写待复位标记；
 * 2) 有标记时，每 2 秒用一次 root 命令查「当前前台是否已离开安全文件夹」，
 *    一离开就弹透明指纹复位页。这样上滑回桌面、返回手势退出、直接切 App、三大金刚都覆盖。
 */
public class AutoResetService extends AccessibilityService {

    private static final String TAG = "FpResetAuto";
    private static final String PREFS = "fpreset_prefs";
    public static final String K_PENDING = "sf_pending_at";
    private static final long WINDOW_MS = 30 * 60 * 1000L;
    private static final long POLL_MS = 2_000L;
    private static final String K_LAST_ACCEPT = "last_sf_accept";
    private static final String K_BOOT_ID = "boot_marker";

    private static final Pattern P_TOP_ACTIVITY =
            Pattern.compile("ActivityRecord\\{[^}]*?\\s(u\\d+)\\s+([\\w.]+)/");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BroadcastReceiver screenReceiver;
    private String homePkg = "com.sec.android.app.launcher";
    private String lastPkg;
    private long lastTriggerAt = 0L;
    private long lastPoll = 0L;
    private long lastHeartbeat = 0L;
    private int lastSfAccept = -1;

    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            pollRootFingerprint();
            pollLeftSecureFolder();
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
        registerScreenReceiver();
        handler.post(loop);
    }

    private void registerScreenReceiver() {
        try {
            RootDaemon.setScreenOn(this, screenOn());
            screenReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    boolean on = Intent.ACTION_SCREEN_ON.equals(intent.getAction());
                    RootDaemon.setScreenOn(AutoResetService.this, on);
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(screenReceiver, f);
        } catch (Exception e) {
            Log.e(TAG, "register screen receiver failed: " + e);
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(loop);
        if (screenReceiver != null) {
            try {
                unregisterReceiver(screenReceiver);
            } catch (Exception ignored) {
            }
        }
        RootDaemon.stop(this);
        super.onDestroy();
    }

    private String bootMarker() {
        long up = android.os.SystemClock.elapsedRealtime() / 60000L;
        return String.valueOf(up / 60L);
    }

    private boolean screenOn() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isInteractive();
    }

    /** 读 daemon 写出的指纹计数，判断安全文件夹是否刚被指纹认证过。 */
    private void pollRootFingerprint() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!sp.getBoolean(MainActivity.K_AUTO_RESET, true)) {
            RootDaemon.stop(this);
            return;   // 自动复位关闭时完全不轮询
        }
        if (!sp.getBoolean("root_ok", false)) {
            return;   // 等用户在界面上授权过 root 再启用
        }
        if (!screenOn()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastPoll < 1500L) {
            return;
        }
        lastPoll = now;

        RootDaemon.ensureRunning(this);
        RootDaemon.setScreenOn(this, screenOn());
        int acc = RootDaemon.readSfAccept(this);
        if (acc < 0) {
            return;
        }

        if (now - lastHeartbeat > 60_000L) {
            lastHeartbeat = now;
            Log.d(TAG, "poll ok, sf accept=" + acc);
        }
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
            RootDaemon.setNeedActivity(this, true);
            Log.d(TAG, "sf fingerprint auth detected -> pending reset (acc=" + acc + ")");
            Db.get(this).log(Db.KIND_SF_OPEN, Db.TRIGGER_FINGERPRINT, true);
        } else if (acc < lastSfAccept) {
            lastSfAccept = acc;
            sp.edit().putInt(K_LAST_ACCEPT, acc).apply();
            Log.d(TAG, "sf accept counter reset -> baseline " + acc);
        }
    }

    /** 有待复位标记时，确认是否已经离开安全文件夹（前台不再是 u150）。 */
    private void pollLeftSecureFolder() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        long pending = sp.getLong(K_PENDING, 0L);
        if (pending == 0L) {
            return;
        }
        if (!sp.getBoolean(MainActivity.K_AUTO_RESET, true)) {
            RootDaemon.setNeedActivity(this, false);
            return;
        }
        long now = System.currentTimeMillis();
        if (now - pending > WINDOW_MS) {
            sp.edit().remove(K_PENDING).apply();
            RootDaemon.setNeedActivity(this, false);
            return;
        }
        if (now - lastTriggerAt < 20_000L) {
            return;
        }

        String out = RootDaemon.readTopActivity(this);
        if (out.isEmpty()) {
            // daemon 还没写出来时，退回一次性 su（次数很少）
            out = RootShell.exec("dumpsys activity activities | grep -m1 ResumedActivity", 2500);
        }
        if (out.isEmpty()) {
            return;
        }
        Matcher m = P_TOP_ACTIVITY.matcher(out);
        if (!m.find()) {
            return;
        }
        String user = m.group(1);
        String pkg = m.group(2);
        if ("u150".equals(user)) {
            return;   // 还在安全文件夹里
        }
        if (pkg.equals(getPackageName())) {
            return;   // 已经是我们自己的复位页
        }
        sp.edit().remove(K_PENDING).apply();
        RootDaemon.setNeedActivity(this, false);
        lastTriggerAt = now;
        Log.d(TAG, "left secure folder (fg=" + user + " " + pkg + ") -> trigger reset");
        triggerReset();
    }

    private void triggerReset() {
        Db.get(this).log(Db.KIND_SF_LEAVE, Db.TRIGGER_AUTO, true);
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

    /** 回桌面时即时触发（快速路径，省掉最多 2 秒等待）。 */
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
        if (pending == 0L || System.currentTimeMillis() - pending > WINDOW_MS) {
            if (pending != 0L) {
                sp.edit().remove(K_PENDING).apply();
            }
            return;
        }
        if (System.currentTimeMillis() - lastTriggerAt < 20_000L) {
            return;
        }
        lastTriggerAt = System.currentTimeMillis();
        sp.edit().remove(K_PENDING).apply();
        RootDaemon.setNeedActivity(this, false);
        Log.d(TAG, "home + pending -> trigger reset");
        triggerReset();
    }

    @Override
    public void onInterrupt() {
    }
}