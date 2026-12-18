package com.z7ui.fpreset;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * root 侧常驻循环：su 只启动一次，每 2 秒把「安全文件夹(user 150)指纹计数」写进
 * 应用私有目录下的状态文件；App 每 2 秒读一次文件（几乎零成本）。
 *
 * 关键约束：
 * 1) 旧版本残留的 daemon 不会随 App 卸载/更新而死，所以启动前先 pkill 掉所有同名脚本，
 *    保证全局只有一个实例（否则每多一个实例就多一份 dumpsys 开销）。
 * 2) 灭屏时不跑 dumpsys（避免破坏待机），只 sleep 20 秒；判活阈值必须大于 20 秒。
 * 3) 前台 Activity 采样由无障碍事件按需打开短窗口（见 AutoResetService.requestActivitySample）。
 */
public final class RootDaemon {

    private static final String TAG = "FpRootDaemon";
    /** 灭屏循环 sleep 20 秒，判活必须留够余量，否则亮灭屏交界会误判卡死并反复重启 daemon。 */
    private static final long STATE_FRESH_MS = 45_000L;
    private static final long ACTIVITY_FRESH_MS = 6_000L;
    private static final String STATE_NAME = "fp_state.txt";
    private static final String SCREEN_NAME = "fp_screen.txt";
    private static final String NEED_ACT_NAME = "fp_need_act.txt";
    private static final String ACT_NAME = "fp_activity.txt";
    private static final String USER_NAME = "fp_user.txt";
    private static final String SCRIPT_NAME = "fp_daemon.sh";

    private static Process proc;

    private RootDaemon() {
    }

    private static File file(Context ctx, String name) {
        return new File(ctx.getCacheDir(), name);
    }

    public static void setScreenOn(Context ctx, boolean on) {
        write(file(ctx, SCREEN_NAME), on ? "1" : "0");
    }

    /** 待复位期间让 daemon 额外采集前台 Activity。 */
    public static void setNeedActivity(Context ctx, boolean need) {
        write(file(ctx, NEED_ACT_NAME), need ? "1" : "0");
    }

    private static void write(File f, String s) {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private static String readLine(File f, long minMtimeMs, long maxAgeMs) {
        if (!f.exists()) {
            return "";
        }
        long mtime = f.lastModified();
        long age = System.currentTimeMillis() - mtime;
        if (mtime < minMtimeMs || age > maxAgeMs) {
            return "";
        }
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line = r.readLine();
            return line == null ? "" : line.trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** 状态文件是否在阈值内更新过（判断 daemon 真的还在跑，而不是 su 空壳）。 */
    private static boolean stateFresh(Context ctx, long maxAgeMs) {
        File f = file(ctx, STATE_NAME);
        return f.exists() && System.currentTimeMillis() - f.lastModified() <= maxAgeMs;
    }

    public static synchronized boolean ensureRunning(Context ctx) {
        boolean alive = proc != null && proc.isAlive();
        if (alive) {
            // su 进程还活着不代表脚本还活着：脚本卡在 dumpsys 或已退出时，
            // su 会一直挂着，只看 isAlive() 会永远等不到重启。
            if (stateFresh(ctx, STATE_FRESH_MS)) {
                return true;
            }
            Log.w(TAG, "daemon 还在但状态文件 " + (STATE_FRESH_MS / 1000) + " 秒没更新，判定卡住，重启");
            proc.destroy();
            proc = null;
        }
        try {
            String su = RootShell.suPath();
            if (su == null || su.isEmpty()) {
                return false;
            }
            File cache = ctx.getCacheDir();
            File script = new File(cache, SCRIPT_NAME);
            File state = file(ctx, STATE_NAME);
            File screen = file(ctx, SCREEN_NAME);
            File needAct = file(ctx, NEED_ACT_NAME);
            File act = file(ctx, ACT_NAME);
            File user = file(ctx, USER_NAME);
            File pid = file(ctx, "fp_daemon.pid");

            String body =
                    "STATE='" + state.getAbsolutePath() + "'\n"
                    + "SCREEN='" + screen.getAbsolutePath() + "'\n"
                    + "NEED='" + needAct.getAbsolutePath() + "'\n"
                    + "ACT='" + act.getAbsolutePath() + "'\n"
                    + "USER='" + user.getAbsolutePath() + "'\n"
                    + "PID='" + pid.getAbsolutePath() + "'\n"
                    + "echo $$ > \"$PID\"\n"
                    + "while true; do\n"
                    + "  if [ \"$(cat \"$SCREEN\" 2>/dev/null)\" = \"0\" ]; then\n"
                    + "    sleep 20\n"
                    + "    continue\n"
                    + "  fi\n"
                    // timeout 防止 dumpsys 卡死把整个循环钉住（toybox 自带 timeout）
                    + "  L=$(timeout 3 dumpsys fingerprint 2>/dev/null | grep -o '\"id\":150[^}]*\"accept\":[0-9]*')\n"
                    + "  printf '%s\\n' \"$L\" > \"$STATE\"\n"
                    // `cmd activity get-current-user` 在 Secure Folder 里仍返回 0，不能用来判断 u150；
                    // 必须看 topResumedActivity 的 ActivityRecord u<id>。
                    + "  A=$(timeout 3 dumpsys activity activities 2>/dev/null | grep -m1 ResumedActivity)\n"
                    + "  printf '%s\\n' \"$A\" > \"$ACT\"\n"
                    + "  U=$(timeout 2 cmd activity get-current-user 2>/dev/null | head -1)\n"
                    + "  printf '%s\\n' \"$U\" > \"$USER\"\n"
                    + "  sleep 2\n"
                    + "done\n";
            try (FileOutputStream fos = new FileOutputStream(script)) {
                fos.write(body.getBytes(StandardCharsets.UTF_8));
            }
            script.setReadable(true, false);
            script.setExecutable(true, false);
            if (!screen.exists()) {
                write(file(ctx, SCREEN_NAME), "1");
            }
            if (!needAct.exists()) {
                write(file(ctx, NEED_ACT_NAME), "0");
            }

            // 先清掉所有历史实例（更新安装后旧 root 进程不会自动退出）
            RootShell.exec("pkill -f " + SCRIPT_NAME + " 2>/dev/null; true", 3000);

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
            Log.d(TAG, "root daemon started via " + su);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "start failed: " + e);
            return false;
        }
    }

    /** 读状态文件里 user150 的 accept 计数；-1 表示暂时读不到。 */
    public static int readSfAccept(Context ctx) {
        File f = file(ctx, STATE_NAME);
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
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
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

    /** 读 daemon 采集到的前台 Activity 行；空串表示暂时没有。 */
    public static String readTopActivity(Context ctx) {
        return readTopActivitySince(ctx, 0L);
    }

    /** 只接受在 minMtimeMs 之后写入的前台 Activity 样本，避免读到切换前的旧快照。 */
    public static String readTopActivitySince(Context ctx, long minMtimeMs) {
        return readLine(file(ctx, ACT_NAME), minMtimeMs, ACTIVITY_FRESH_MS);
    }

    public static long topActivityUpdatedAt(Context ctx) {
        File f = file(ctx, ACT_NAME);
        return f.exists() ? f.lastModified() : 0L;
    }

    /** 读 daemon 每 2 秒写出的当前前台用户 ID；-1 表示暂时读不到。 */
    public static int readCurrentUser(Context ctx) {
        return readCurrentUserSince(ctx, 0L);
    }

    /** 只接受在 minMtimeMs 之后写入的用户样本，避免把切换前的旧值当成“已离开”。 */
    public static int readCurrentUserSince(Context ctx, long minMtimeMs) {
        String line = readLine(file(ctx, USER_NAME), minMtimeMs, 8_000L);
        if (line.isEmpty()) {
            return -1;
        }
        // 只接受纯数字，防止命令报错文本被当作用户 ID
        if (!line.matches("\\d+")) {
            return -1;
        }
        try {
            return Integer.parseInt(line);
        } catch (Exception e) {
            return -1;
        }
    }

    public static long currentUserUpdatedAt(Context ctx) {
        File f = file(ctx, USER_NAME);
        return f.exists() ? f.lastModified() : 0L;
    }

    public static synchronized void stop(Context ctx) {
        setNeedActivity(ctx, false);
        if (proc == null) {
            // 已经停过，不重复 pkill（否则关掉自动复位后每 2 秒 fork 一次 su）
            return;
        }
        proc.destroy();
        proc = null;
        // proc.destroy() 只杀 su 客户端，root 侧的 sh 循环可能还挂着，必须显式清掉
        RootShell.exec("pkill -f " + SCRIPT_NAME + " 2>/dev/null; true", 3000);
        Log.d(TAG, "daemon stopped");
    }
}