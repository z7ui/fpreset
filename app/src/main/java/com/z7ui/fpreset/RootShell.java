package com.z7ui.fpreset;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * 用 root 执行只读命令（本 App 只用它读 dumpsys，不改任何数据）。
 * 依次尝试常见的 su 路径，兼容 KernelSU / Magisk / APatch。
 *
 * 冷却策略：失败后按 5s → 15s → 60s → 300s 退避，不搞「一次失败锁五分钟」。
 * 用户主动点「申请 Root」时走 requestWithConsent()，跳过冷却并等足 20 秒，
 * 让授权弹窗有时间被点掉——首次授权超时曾经被误判成「没有 root」。
 */
public final class RootShell {

    private static final String TAG = "FpRoot";

    private static final String[] SU_CANDIDATES = {
            "su",
            "/system/bin/su",
            "/system/xbin/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/magisk/su",
            "/debug_ramdisk/su",
            "/sbin/su"
    };

    /** 退避阶梯（毫秒）：失败越多，等得越久。 */
    private static final long[] BACKOFF = {5_000L, 15_000L, 60_000L, 300_000L};

    /** 用户亲手点授权时用这个超时：要等他在弹窗里按「允许」。 */
    private static final long CONSENT_TIMEOUT_MS = 20_000L;

    private static String working = null;
    private static long cooldownUntil = 0L;
    private static int failCount = 0;

    private RootShell() {
    }

    /** 常规调用：受冷却约束。 */
    public static String exec(String cmd, long timeoutMs) {
        return exec(cmd, timeoutMs, false);
    }

    /**
     * @param force true = 用户主动请求，清掉冷却、立即重试
     */
    public static synchronized String exec(String cmd, long timeoutMs, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now < cooldownUntil) {
            return "";
        }
        if (force) {
            cooldownUntil = 0L;
            failCount = 0;
        }

        if (working != null) {
            String out = run(working, cmd, timeoutMs);
            if (!out.isEmpty()) {
                failCount = 0;
                return out;
            }
            working = null;
        }

        for (String su : SU_CANDIDATES) {
            String out = run(su, cmd, timeoutMs);
            if (!out.isEmpty()) {
                working = su;
                failCount = 0;
                Log.d(TAG, "using su path: " + su);
                return out;
            }
        }

        failCount = Math.min(failCount + 1, BACKOFF.length);
        long wait = BACKOFF[failCount - 1];
        cooldownUntil = now + wait;
        Log.d(TAG, "su 失败，冷却 " + (wait / 1000) + "s（连续失败 " + failCount + " 次）");
        return "";
    }

    /** 已探测到的 su 路径（未探测/不可用时为空），供常驻 shell 复用。 */
    public static synchronized String suPath() {
        if (working != null) {
            return working;
        }
        for (String su : SU_CANDIDATES) {
            String out = run(su, "id", 4000);
            if (!out.isEmpty() && out.contains("uid=0")) {
                working = su;
                failCount = 0;
                Log.d(TAG, "using su path: " + su);
                return su;
            }
        }
        return "";
    }

    private static String run(String su, String cmd, long timeoutMs) {
        Process p = null;
        try {
            p = new ProcessBuilder(su, "-c", cmd).redirectErrorStream(true).start();
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(proc.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                } catch (Exception ignored) {
                }
            });
            reader.setDaemon(true);
            reader.start();
            if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                p.destroy();
                return "";
            }
            reader.join(500);
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (p != null) {
                p.destroy();
            }
        }
    }

    /** 后台静默探测：受冷却约束，不触发额外授权弹窗。 */
    public static String available() {
        return available(4_000L);
    }

    public static String available(long timeoutMs) {
        String out = exec("id", timeoutMs, false);
        if (out.contains("uid=0")) {
            return working == null ? "su" : working;
        }
        return "";
    }

    /**
     * 用户主动点「申请 Root」时用：
     * 跳过冷却、等 20 秒（够他点授权弹窗）。
     */
    public static String requestWithConsent() {
        Log.d(TAG, "用户主动申请 root，跳过冷却");
        String out = exec("id", CONSENT_TIMEOUT_MS, true);
        if (out.contains("uid=0")) {
            return working == null ? "su" : working;
        }
        return "";
    }
}