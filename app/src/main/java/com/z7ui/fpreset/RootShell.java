package com.z7ui.fpreset;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * 用 root 执行只读命令（本 App 只用它读 dumpsys，不改任何数据）。
 * 依次尝试常见的 su 路径，兼容 KernelSU / Magisk / APatch。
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

    private static String working = null;
    private static long cooldownUntil = 0L;

    private RootShell() {
    }

    public static synchronized String exec(String cmd, long timeoutMs) {
        if (System.currentTimeMillis() < cooldownUntil) {
            return "";
        }
        if (working != null) {
            String out = run(working, cmd, timeoutMs);
            if (!out.isEmpty()) {
                return out;
            }
            working = null;
        }
        for (String su : SU_CANDIDATES) {
            String out = run(su, cmd, timeoutMs);
            if (!out.isEmpty()) {
                working = su;
                Log.d(TAG, "using su path: " + su);
                return out;
            }
        }
        cooldownUntil = System.currentTimeMillis() + 5 * 60_000L;  // 失败后 5 分钟不再尝试
        return "";
    }

    private static String run(String su, String cmd, long timeoutMs) {
        Process p = null;
        try {
            p = new ProcessBuilder(su, "-c", cmd).redirectErrorStream(true).start();
            final Process proc = p;
            StringBuilder sb = new StringBuilder();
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
            reader.join(300);
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        } finally {
            if (p != null) {
                p.destroy();
            }
        }
    }

    /** 返回可用的 su 路径；空字符串表示没拿到 root。 */
    public static String available() {
        String out = exec("id", 4000);
        if (out.contains("uid=0")) {
            return working == null ? "su" : working;
        }
        return "";
    }
}