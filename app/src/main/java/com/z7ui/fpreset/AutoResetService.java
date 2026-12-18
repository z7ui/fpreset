package com.z7ui.fpreset;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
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
 * 1) root daemon 每 3 秒写一次 topResumedActivity（`ActivityRecord{... u150 ...}`）。
 *    `cmd activity get-current-user` 在 Secure Folder 里仍返回 0，不能用来判断 u150。
 * 2) 只有前台用户从 u150 变回非 u150 才触发复位；在安全文件夹里切聊天软件仍是 u150，不触发。
 * 3) 指纹 accept 计数保留作快速触发；密码路径由前台 Activity 的 u150 状态覆盖。
 * 4) 复位失败由 PromptActivity 自动重试；仍失败则等下一次解锁自动补一次。
 */
public class AutoResetService extends AccessibilityService {

    private static final String TAG = "FpResetAuto";
    private static final String PREFS = "fpreset_prefs";
    public static final String K_PENDING = "sf_pending_at";
    public static final String K_PENDING_TRIGGERED = "sf_pending_triggered";
    public static final String K_WAIT_UNLOCK = "sf_wait_unlock";
    public static final String K_ACTIVE_UNTIL = "sf_prompt_active_until";
    public static final String K_IN_SF = "sf_in_user150";
    public static final String K_IN_SF_AT = "sf_in_user150_at";
    public static final String K_ACTIVITY_FLOOR = "sf_activity_floor";
    public static final String K_TRIGGER_AT = "sf_last_trigger_at";
    public static final String K_START_RETRIES = "sf_prompt_start_retries";
    public static final String K_CANCELLED = "sf_user_cancelled";
    public static final String K_LAST_ERROR = "sf_last_error";

    private static final long PENDING_TTL = 24 * 60 * 60 * 1000L;
    private static final long POLL_MS = 3_000L;   // 3 秒一轮（省电；延迟最多 +1 秒）
    private static final long START_GRACE_MS = 5_000L;
    private static final String K_LAST_ACCEPT = "last_sf_accept";
    private static final String K_BOOT_ID = "boot_marker";
    private static final String CHANNEL_ID = "fpreset_monitor";
    private static final int NOTIF_ID = 1003;

    private static final Pattern P_TOP_ACTIVITY =
            Pattern.compile("ActivityRecord\\{[^}]*?\\s(u\\d+)\\s+([\\w.]+)/");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BroadcastReceiver screenReceiver;
    private long lastPoll = 0L;
    private long lastHeartbeat = 0L;
    private int lastSfAccept = -1;

    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            pollRootFingerprint();
            pollSecureFolderState();
            pollPendingReset();
            handler.postDelayed(this, POLL_MS);
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        Log.d(TAG, "service connected");
        registerScreenReceiver();
        startMonitorForeground();
        handler.post(loop);
    }

    /**
     * Samsung Freecess 会在后台约 1 分钟把普通进程冻结（FZ reason: Bg），
     * 冻结后 Handler 轮询停止，用户退出安全文件夹也不会被检测到。
     * 用 specialUse 前台服务提高进程优先级；不申请 POST_NOTIFICATIONS，
     * 通知不会出现在通知抽屉（只在系统任务管理器可见）。
     */
    private void startMonitorForeground() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.fgs_channel_name), NotificationManager.IMPORTANCE_MIN);
                ch.setShowBadge(false);
                ch.enableLights(false);
                ch.enableVibration(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            Notification n = new Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_language)
                    .setContentTitle(getString(R.string.fgs_notification_title))
                    .setContentText(getString(R.string.fgs_notification_text))
                    .setOngoing(true)
                    .setShowWhen(false)
                    .setCategory(Notification.CATEGORY_SERVICE)
                    .build();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, n);
            }
            Log.d(TAG, "foreground monitor started");
        } catch (Throwable t) {
            Log.e(TAG, "startForeground failed", t);
        }
    }

    private void registerScreenReceiver() {
        try {
            RootDaemon.setScreenOn(this, screenOn());
            screenReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    String action = intent == null ? null : intent.getAction();
                    if (Intent.ACTION_SCREEN_ON.equals(action)) {
                        RootDaemon.setScreenOn(AutoResetService.this, true);
                        lastPoll = 0L;
                        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
                        if (sp.getBoolean(MainActivity.K_AUTO_RESET, true)
                                && sp.getBoolean("root_ok", false)) {
                            // 灭屏时 daemon 在 sleep 20；亮屏让它重启（后台线程，不阻塞广播主线程）。
                            // 按「本次亮屏时间」去重：同一次亮屏只重启一次。
                            RootDaemon.requestRestart(AutoResetService.this, System.currentTimeMillis());
                        }
                    } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                        RootDaemon.setScreenOn(AutoResetService.this, false);
                    } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                        onUserPresent();
                    }
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_USER_PRESENT);
            registerReceiver(screenReceiver, f);
        } catch (Exception e) {
            Log.e(TAG, "register screen receiver failed: " + e);
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (screenReceiver != null) {
            try {
                unregisterReceiver(screenReceiver);
            } catch (Exception ignored) {
            }
        }
        RootDaemon.requestStop(this);
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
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

    private void onUserPresent() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!sp.getBoolean(MainActivity.K_AUTO_RESET, true)) {
            return;
        }
        if (sp.getLong(K_PENDING, 0L) == 0L || !sp.getBoolean(K_WAIT_UNLOCK, false)) {
            return;
        }
        sp.edit()
                .putBoolean(K_WAIT_UNLOCK, false)
                .putBoolean(K_PENDING_TRIGGERED, false)
                .putLong(K_TRIGGER_AT, 0L)
                .putInt(K_START_RETRIES, 0)
                .putBoolean(K_CANCELLED, false)
                .apply();
        Log.d(TAG, "user present -> retry pending reset");
    }

    /** u150 指纹计数增加：证明刚用指纹认证过安全文件夹。 */
    private void pollRootFingerprint() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!sp.getBoolean(MainActivity.K_AUTO_RESET, true)) {
            RootDaemon.requestStop(this);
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

        RootDaemon.setScreenOn(this, true);
        RootDaemon.requestEnsureRunning(this);   // 后台单线程，主线程不走 su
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
            boolean wasInSf = sp.getBoolean(K_IN_SF, false);
            // 指纹已认证成功，但窗口可能还没切到 u150；给 1.5 秒缓冲，
            // 且只接受这之后写入的 Activity 样本，避免读到切换前的旧值。
            sp.edit()
                    .putInt(K_LAST_ACCEPT, acc)
                    .putString(K_BOOT_ID, bootMarker())
                    .putBoolean(K_IN_SF, true)
                    .putLong(K_IN_SF_AT, now + 1500L)
                    .apply();
            Log.d(TAG, "sf fingerprint auth detected (acc=" + acc + ", wasInSf=" + wasInSf + ")");
            if (!wasInSf) {
                Db.get(this).log(Db.KIND_SF_OPEN, Db.TRIGGER_FINGERPRINT, true);
            }
        } else if (acc < lastSfAccept) {
            lastSfAccept = acc;
            sp.edit().putInt(K_LAST_ACCEPT, acc).apply();
            Log.d(TAG, "sf accept counter reset -> baseline " + acc);
        }
    }

    /**
     * 只看 topResumedActivity 的用户是不是 u150。
     * 在安全文件夹里从微信返回文件夹/切其它应用仍是 u150，不会触发；
     * 切回主用户的桌面或应用才由 u150 变 u0。
     */
    private void pollSecureFolderState() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!sp.getBoolean(MainActivity.K_AUTO_RESET, true)
                || !sp.getBoolean("root_ok", false)
                || !screenOn()) {
            return;
        }
        long now = System.currentTimeMillis();
        long floor = sp.getLong(K_ACTIVITY_FLOOR, 0L);
        boolean inSf = sp.getBoolean(K_IN_SF, false);

        if (inSf) {
            long since = Math.max(floor, sp.getLong(K_IN_SF_AT, 0L));
            String out = RootDaemon.readTopActivitySince(this, since);
            if (out.isEmpty()) {
                return;   // 还没有切换后的新样本
            }
            Matcher m = P_TOP_ACTIVITY.matcher(out);
            if (!m.find()) {
                return;
            }
            String user = m.group(1);
            String pkg = m.group(2);
            if (pkg.equals(getPackageName())) {
                return;   // 自己的复位页
            }
            if ("u150".equals(user)) {
                return;   // 还在安全文件夹
            }
            sp.edit()
                    .putBoolean(K_IN_SF, false)
                    .putLong(K_ACTIVITY_FLOOR, now)
                    .putLong(K_PENDING, now)
                    .putBoolean(K_PENDING_TRIGGERED, false)
                    .putBoolean(K_WAIT_UNLOCK, false)
                    .putLong(K_TRIGGER_AT, 0L)
                    .putInt(K_START_RETRIES, 0)
                    .putBoolean(K_CANCELLED, false)
                    .apply();
            Log.d(TAG, "left secure folder (fg=" + user + " " + pkg + ") -> pending reset");
            Db.get(this).log(Db.KIND_SF_LEAVE, Db.TRIGGER_AUTO, true);
            return;
        }

        // 密码路径：前台出现 u150（currentUser 在 Secure Folder 里仍是 0，不能用）。
        String out = RootDaemon.readTopActivitySince(this, floor);
        if (out.isEmpty()) {
            return;
        }
        Matcher m = P_TOP_ACTIVITY.matcher(out);
        if (!m.find()) {
            return;
        }
        String user = m.group(1);
        String pkg = m.group(2);
        if ("u150".equals(user) && !pkg.equals(getPackageName())) {
            long updatedAt = RootDaemon.topActivityUpdatedAt(this);
            sp.edit()
                    .putBoolean(K_IN_SF, true)
                    .putLong(K_IN_SF_AT, updatedAt > 0L ? updatedAt : now)
                    .apply();
            Log.d(TAG, "entered secure folder via state (fg=" + user + " " + pkg + ")");
            Db.get(this).log(Db.KIND_SF_OPEN, Db.TRIGGER_SYSTEM, true);
        }
    }

    private void pollPendingReset() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!sp.getBoolean(MainActivity.K_AUTO_RESET, true)
                || !sp.getBoolean("root_ok", false)
                || !screenOn()) {
            return;
        }
        long now = System.currentTimeMillis();
        long pending = sp.getLong(K_PENDING, 0L);
        if (pending == 0L) {
            return;
        }
        if (now - pending > PENDING_TTL) {
            sp.edit()
                    .remove(K_PENDING)
                    .putBoolean(K_PENDING_TRIGGERED, false)
                    .putBoolean(K_WAIT_UNLOCK, false)
                    .putBoolean(K_CANCELLED, false)
                    .putLong(K_ACTIVE_UNTIL, 0L)
                    .putString(K_LAST_ERROR, "pending_expired")
                    .apply();
            Log.w(TAG, "pending reset expired");
            return;
        }
        if (sp.getBoolean(K_IN_SF, false)
                || sp.getBoolean(K_WAIT_UNLOCK, false)
                || sp.getBoolean(K_CANCELLED, false)) {
            return;
        }
        if (now < sp.getLong(K_ACTIVE_UNTIL, 0L)) {
            return;   // 复位页还开着
        }

        // 锁屏界面下直接触发 BiometricPrompt，系统会立刻回 ERROR_USER_CANCELED(10)，
        // 被当成“用户主动取消”后就不再重试。所以锁屏时先不弹，等解锁（USER_PRESENT）后再说。
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (km != null && km.isKeyguardLocked()) {
            if (!sp.getBoolean(K_WAIT_UNLOCK, false)) {
                sp.edit().putBoolean(K_WAIT_UNLOCK, true).apply();
                Log.d(TAG, "keyguard locked -> defer reset until unlock");
            }
            return;
        }

        boolean triggered = sp.getBoolean(K_PENDING_TRIGGERED, false);
        long triggerAt = sp.getLong(K_TRIGGER_AT, 0L);
        if (triggered) {
            if (now - triggerAt < START_GRACE_MS) {
                return;   // 刚拉起，等 PromptActivity 标记 active
            }
            // 复位页没起来，或者 active 超时后被杀掉：先自动重拉一次，再不行等下次解锁。
            int retries = sp.getInt(K_START_RETRIES, 0);
            sp.edit().putString(K_LAST_ERROR, "prompt_not_started").apply();
            if (retries < 1) {
                sp.edit()
                        .putBoolean(K_PENDING_TRIGGERED, false)
                        .putInt(K_START_RETRIES, retries + 1)
                        .putLong(K_ACTIVE_UNTIL, 0L)
                        .apply();
                Log.w(TAG, "prompt did not become active -> retry once");
            } else {
                sp.edit()
                        .putBoolean(K_PENDING_TRIGGERED, false)
                        .putBoolean(K_WAIT_UNLOCK, true)
                        .putLong(K_ACTIVE_UNTIL, 0L)
                        .putInt(K_START_RETRIES, 0)
                        .apply();
                Log.w(TAG, "prompt did not become active -> wait next unlock");
                Db.get(this).log(Db.KIND_RESET, Db.TRIGGER_AUTO, false);
            }
            return;
        }

        sp.edit()
                .putBoolean(K_PENDING_TRIGGERED, true)
                .putLong(K_TRIGGER_AT, now)
                .putString(K_LAST_ERROR, "")
                .apply();
        Log.d(TAG, "trigger reset (pending)");
        triggerReset();
    }

    private void triggerReset() {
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
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }
}