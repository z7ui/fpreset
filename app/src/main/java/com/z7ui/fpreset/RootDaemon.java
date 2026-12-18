package com.z7ui.fpreset;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * root 侧常驻循环：su 只启动一次，每 3 秒把「安全文件夹(user 150)指纹计数 + 前台 Activity」
 * 写进同一个状态文件（两行），App 每 3 秒读一次（几乎零成本）。
 *
 * 关键约束：
 * 1) 旧版本残留的 daemon 不会随 App 更新而死，所以启动前先 pkill 掉所有同名脚本，保证只有一个实例。
 * 2) 灭屏时不跑 dumpsys（避免破坏待机），只 sleep 20 秒。
 * 3) 亮屏时由 AutoResetService 主动 restart 叫醒它（替代原来「等它自己睡醒」，盲区从 10–20 秒降到 ~1 秒）。
 * 4) 每轮只写 1 个文件（2 行）：省掉原来 3 个文件、3 条命令里那条没人用的 get-current-user。
 */
public final class RootDaemon {

    private static final String TAG = "FpRootDaemon";
    private static final String STATE_NAME = "fp_state.txt";
    private static final String SCREEN_NAME = "fp_screen.txt";
    private static final String STOP_NAME = "fp_stop.txt";
    private static final String SCRIPT_NAME = "fp_daemon.sh";
    /**
     * pkill 的匹配式：用 [f] 把「自己」排除掉。
     * 直接写 fp_daemon.sh 会匹配到 pkill 自己所在的 sh 命令行，可能先把自己杀掉而漏杀旧 daemon。
     */
    private static final String KILL_PATTERN = "[f]p_daemon.sh";

    /** 状态文件多久没更新算「daemon 卡住」。正常一轮约 3.1 秒；最坏（两次 dumpsys 各超时 3s + sleep 3s）约 9 秒，留 11 秒余量。 */
    private static final long STATE_FRESH_MS = 20_000L;
    /** 读 Activity 样本时的最大年龄（灭屏后不再写，自然过期）。 */
    private static final long ACTIVITY_FRESH_MS = 15_000L;
    /** 读 fingerprint accept 时的最大年龄。 */
    private static final long ACCEPT_FRESH_MS = 15_000L;

    /**
     * 所有 su 相关操作都在这条单线程里跑：suPath() 在 root 失效时可能 7×4 秒，
     * 绝不能放在服务主线程（Handler 循环）或广播接收器里。
     */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fp-root");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean ensureQueued = new AtomicBoolean(false);
    /** suPath 探测失败后的退避时间点：root 不在时别每 3 秒都重探 28 秒。 */
    private static volatile long suProbeBackoffUntil = 0L;   // 跨线程读写（主线程读 / worker 写）→ volatile

    private static Process proc;
    /** 最近一次启动 daemon 的时间：刚重启完状态文件还没刷新时，给它 10 秒宽限，别又判卡死。 */
    private static long lastStartAt = 0L;
    /** stop() 可能被每 3 秒调用一次（自动复位关闭时）；只 pkill 一次，避免反复 fork su。 */
    private static boolean stoppedOnce = false;

    private RootDaemon() {
    }

    private static File file(Context ctx, String name) {
        return new File(ctx.getCacheDir(), name);
    }

    public static void setScreenOn(Context ctx, boolean on) {
        write(file(ctx, SCREEN_NAME), on ? "1" : "0");
    }

    private static void write(File f, String s) {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    /** 状态文件是否在阈值内更新过（判断 daemon 真的还在跑，而不是 su 空壳）。 */
    private static boolean stateFresh(Context ctx, long maxAgeMs) {
        File f = file(ctx, STATE_NAME);
        return f.exists() && System.currentTimeMillis() - f.lastModified() <= maxAgeMs;
    }

    /**
     * 读状态文件两行：第一行 = fingerprint u150 accept；第二行 = ResumedActivity。
     * 返回 null 表示还没写/太旧。
     */
    private static String[] readState(Context ctx, long minMtimeMs, long maxAgeMs) {
        File f = file(ctx, STATE_NAME);
        if (!f.exists()) {
            return null;
        }
        long mtime = f.lastModified();
        if (mtime < minMtimeMs || System.currentTimeMillis() - mtime > maxAgeMs) {
            return null;
        }
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String l1 = r.readLine();
            String l2 = r.readLine();
            return new String[]{l1 == null ? "" : l1, l2 == null ? "" : l2};
        } catch (Exception e) {
            return null;
        }
    }

    /** 异步（单线程）确保 daemon 在跑；已有排队的任务就不重复排。主线程绝不直接走 su。 */
    public static void requestEnsureRunning(Context ctx) {
        if (System.currentTimeMillis() < suProbeBackoffUntil) {
            return;
        }
        if (!ensureQueued.compareAndSet(false, true)) {
            return;
        }
        try {
            WORKER.execute(() -> {
                try {
                    ensureRunning(ctx);
                } finally {
                    ensureQueued.set(false);
                }
            });
        } catch (Exception e) {
            ensureQueued.set(false);
        }
    }

    /**
     * 亮屏时叫醒 daemon：按「亮屏事件时间」去重 —— 这次亮屏之后已经启动过（lastStartAt >= screenOnAt）
     * 就不再重启；否则一定重启（即使距上次启动不到 5 秒，也可能是刚亮屏→灭屏→又亮屏）。
     * 在 WORKER 线程里执行，不阻塞广播主线程。
     */
    public static void requestRestart(Context ctx, long screenOnAt) {
        if (System.currentTimeMillis() < suProbeBackoffUntil) {
            return;   // su 刚失败过：别让亮屏的 restart 在 worker 上再白试 28 秒、堵住后面的任务
        }
        WORKER.execute(() -> restart(ctx, screenOnAt));
    }

    public static void requestStop(Context ctx) {
        // 先落一个 stop 标记：daemon 下一轮自己 exit（不需要 su，也不堵主线程）。
        // 这样即使 onDestroy 后进程立刻被杀、worker 来不及跑，旧 root daemon 也会很快退出。
        File f = file(ctx, STOP_NAME);
        if (!f.exists()) {
            write(f, "1");
        }
        WORKER.execute(() -> stop(ctx));
    }

    public static synchronized boolean ensureRunning(Context ctx) {
        boolean alive = proc != null && proc.isAlive();
        if (alive) {
            if (stateFresh(ctx, STATE_FRESH_MS)
                    || System.currentTimeMillis() - lastStartAt < 10_000L) {
                return true;   // 刚启动给 10 秒宽限（新 daemon 的第一份样本约 0.3 秒后写出）
            }
            Log.w(TAG, "daemon 还在但状态文件 " + (STATE_FRESH_MS / 1000) + " 秒没更新，判定卡住，重启");
            proc.destroy();
            proc = null;
        }
        try {
            String su = RootShell.suPath();
            if (su == null || su.isEmpty()) {
                suProbeBackoffUntil = System.currentTimeMillis() + 30_000L;
                return false;
            }
            suProbeBackoffUntil = 0L;
            File cache = ctx.getCacheDir();
            File script = new File(cache, SCRIPT_NAME);
            File state = file(ctx, STATE_NAME);
            File screen = file(ctx, SCREEN_NAME);
            new File(cache, STOP_NAME).delete();   // 清掉上次 onDestroy 留下的 stop 标记，否则新 daemon 立刻退出

            String body =
                    "STATE='" + state.getAbsolutePath() + "'\n"
                    + "SCREEN='" + screen.getAbsolutePath() + "'\n"
                    + "STOP='" + file(ctx, STOP_NAME).getAbsolutePath() + "'\n"
                    + "while true; do\n"
                    + "  if [ -f \"$STOP\" ]; then exit 0; fi\n"
                    + "  if [ \"$(cat \"$SCREEN\" 2>/dev/null)\" = \"0\" ]; then\n"
                    + "    sleep 20\n"
                    + "    continue\n"
                    + "  fi\n"
                    // timeout 防止 dumpsys 卡死把整个循环钉住（toybox 自带 timeout）
                    + "  L=$(timeout 3 dumpsys fingerprint 2>/dev/null | grep -o '\"id\":150[^}]*\"accept\":[0-9]*')\n"
                    // cmd activity get-current-user 在 Secure Folder 里仍返回 0，不能用；只看 topResumedActivity 的 u150。
                    + "  A=$(timeout 3 dumpsys activity activities 2>/dev/null | grep -m1 ResumedActivity)\n"
                    + "  printf '%s\\n%s\\n' \"$L\" \"$A\" > \"$STATE.tmp\"; mv \"$STATE.tmp\" \"$STATE\"\n"
                    + "  sleep 3\n"
                    + "done\n";
            try (FileOutputStream fos = new FileOutputStream(script)) {
                fos.write(body.getBytes(StandardCharsets.UTF_8));
            }
            script.setReadable(true, false);
            script.setExecutable(true, false);
            if (!screen.exists()) {
                write(file(ctx, SCREEN_NAME), "1");
            }

            // 先清掉所有历史实例（更新安装后旧 root 进程不会自动退出）
            RootShell.exec("pkill -9 -f '" + KILL_PATTERN + "' 2>/dev/null; true", 3000, true);
            stoppedOnce = false;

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
            lastStartAt = System.currentTimeMillis();
            Log.d(TAG, "root daemon started via " + su);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "start failed: " + e);
            return false;
        }
    }

    /**
     * 亮屏时叫醒 daemon：它灭屏时在 sleep 20，靠 restart 而不是等它自己醒来。
     * 只销毁本地 Process 再 ensureRunning（内部会先 pkill 旧脚本再启动新实例）。
     */
    private static synchronized void restart(Context ctx, long screenOnAt) {
        if (lastStartAt >= screenOnAt) {
            return;   // 这次亮屏之后已经启动过（可能由轮询的 ensureRunning 触发），不重复重启
        }
        if (proc != null) {
            proc.destroy();
            proc = null;
        }
        if (ensureRunning(ctx)) {
            Log.d(TAG, "daemon restarted on screen on");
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
        if (age > ACCEPT_FRESH_MS) {
            Log.d(TAG, "state file stale " + age + "ms");
            return -1;
        }
        String[] st = readState(ctx, 0L, ACCEPT_FRESH_MS);
        if (st == null) {
            return -1;
        }
        String line = st[0];
        int idx = line.indexOf("\"accept\":");
        if (idx < 0) {
            return -1;
        }
        String num = line.substring(idx + 9).replaceAll("[^0-9].*$", "").trim();
        return num.isEmpty() ? -1 : Integer.parseInt(num);
    }

    /** 只接受在 minMtimeMs 之后写入的前台 Activity 样本，避免读到切换前的旧快照。 */
    public static String readTopActivitySince(Context ctx, long minMtimeMs) {
        String[] st = readState(ctx, minMtimeMs, ACTIVITY_FRESH_MS);
        return st == null ? "" : st[1].trim();
    }

    public static long topActivityUpdatedAt(Context ctx) {
        File f = file(ctx, STATE_NAME);
        return f.exists() ? f.lastModified() : 0L;
    }

    public static synchronized void stop(Context ctx) {
        if (proc != null) {
            proc.destroy();
            proc = null;
        }
        if (stoppedOnce) {
            return;
        }
        stoppedOnce = true;
        // proc.destroy() 只杀 su 客户端，root 侧的 sh 循环可能还挂着，必须显式清掉
        RootShell.exec("pkill -9 -f '" + KILL_PATTERN + "' 2>/dev/null; true", 3000, true);
        Log.d(TAG, "daemon stopped");
    }
}