package com.z7ui.fpreset;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * root 侧常驻循环：su 只启动一次，每 2 秒把「安全文件夹(user 150)指纹计数」写进
 * 应用私有目录下的状态文件；App 每 2 秒读一次文件即可（读一个几十字节文件几乎无成本）。
 *
 * 为什么不用 stdin/stdout 通信：KernelSU 的 su 会关闭子进程 stdin，read 循环会立刻 EOF。
 * 走状态文件的方式对 su 实现没有特殊要求，Magisk / KernelSU / APatch 都适用。
 */
public final class RootDaemon {

    private static final String TAG = "FpRootDaemon";
    private static final String STATE_NAME = "fp_state.txt";
    private static final String SCREEN_NAME = "fp_screen.txt";
    private static final String SCRIPT_NAME = "fp_daemon.sh";

    private static Process proc;
    private static long startedAt = 0L;

    private RootDaemon() {
    }

    private static File stateFile(Context ctx) {
        return new File(ctx.getCacheDir(), STATE_NAME);
    }

    private static File screenFile(Context ctx) {
        return new File(ctx.getCacheDir(), SCREEN_NAME);
    }

    /** 记录屏幕状态：亮屏 2 秒一次，灭屏 20 秒一次，避免破坏深度睡眠。 */
    public static void setScreenOn(Context ctx, boolean on) {
        try (FileOutputStream fos = new FileOutputStream(screenFile(ctx))) {
            fos.write((on ? "1" : "0").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    public static synchronized boolean ensureRunning(Context ctx) {
        if (proc != null && proc.isAlive()) {
            return true;
        }
        try {
            String su = RootShell.suPath();
            if (su == null || su.isEmpty()) {
                return false;
            }
            File cache = ctx.getCacheDir();
            File script = new File(cache, SCRIPT_NAME);
            File state = stateFile(ctx);
            File screen = screenFile(ctx);
            String body =
                    "STATE='" + state.getAbsolutePath() + "'\n"
                    + "SCREEN='" + screen.getAbsolutePath() + "'\n"
                    + "while true; do\n"
                    + "  if [ \"$(cat \"$SCREEN\" 2>/dev/null)\" = \"0\" ]; then\n"
                    + "    sleep 20\n"
                    + "    continue\n"
                    + "  fi\n"
                    + "  L=$(dumpsys fingerprint 2>/dev/null | grep -o '\"id\":150[^}]*\"accept\":[0-9]*')\n"
                    + "  printf '%s\\n' \"$L\" > \"$STATE\"\n"
                    + "  sleep 2\n"
                    + "done\n";
            try (FileOutputStream fos = new FileOutputStream(script)) {
                fos.write(body.getBytes(StandardCharsets.UTF_8));
            }
            script.setReadable(true, false);
            script.setExecutable(true, false);

            proc = new ProcessBuilder(su, "-c", "sh " + script.getAbsolutePath())
                    .redirectErrorStream(true)
                    .start();
            final Process p = proc;
            Thread drain = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    while (r.readLine() != null) {
                        // 只为避免管道写满；daemon 正常不输出
                    }
                } catch (Exception ignored) {
                }
            });
            drain.setDaemon(true);
            drain.start();
            startedAt = System.currentTimeMillis();
            Log.d(TAG, "root daemon started via " + su);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "start failed: " + e);
            return false;
        }
    }

    /** 读状态文件里 user150 的 accept 计数；-1 表示暂时读不到。 */
    public static int readSfAccept(Context ctx) {
        File f = stateFile(ctx);
        long age = System.currentTimeMillis() - f.lastModified();
        if (!f.exists()) {
            Log.d(TAG, "state file missing: " + f.getAbsolutePath());
            return -1;
        }
        if (age > 10_000L) {
            Log.d(TAG, "state file stale " + age + "ms");
            return -1;
        }
        try (BufferedReader r = new BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(f), StandardCharsets.UTF_8))) {
            String line = r.readLine();
            if (line == null) {
                return -1;
            }
            int idx = line.indexOf("\"accept\":");
            if (idx < 0) {
                return -1;
            }
            String num = line.substring(idx + 9).replaceAll("[^0-9].*$", "").trim();
            return num.isEmpty() ? -1 : Integer.parseInt(num);
        } catch (Exception e) {
            return -1;
        }
    }

    public static synchronized void stop() {
        if (proc != null) {
            proc.destroy();
            proc = null;
        }
    }
}