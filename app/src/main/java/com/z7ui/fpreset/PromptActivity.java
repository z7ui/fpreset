package com.z7ui.fpreset;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * 透明、无界面的指纹复位页：只弹系统指纹框，验证完直接关闭。
 * 用于自动复位与通知栏图块，避免整个 App 界面跳出来。
 *
 * 失败恢复：
 * - 超时/系统中断：1.5 秒后自动重试一次
 * - 仍失败：标记 wait_unlock，下一次亮屏解锁后由 AutoResetService 自动再弹一次
 * - 用户点取消/返回：1.5 秒后自动重弹一次；再次取消才挂到下一次解锁自动补一次
 */
public class PromptActivity extends Activity {

    private static final String TAG = "FpPrompt";
    private static final int MAX_AUTO_RETRIES = 1;
    private static final long RETRY_DELAY_MS = 1500L;
    private static final long ACTIVE_WINDOW_MS = 30_000L;
    // BiometricPrompt 错误码，写死数值避免 compileSdk 37 改名后旧常量不可用
    private static final int ERR_USER_CANCELED = 10;
    private static final int ERR_NEGATIVE_BUTTON = 13;
    // 只对这些「可能自己好」的错误自动重试一次；锁死 / 没录指纹 / 没硬件等重试没意义
    private static final int ERR_HW_UNAVAILABLE = 1;
    private static final int ERR_UNABLE_TO_PROCESS = 2;
    private static final int ERR_CANCELED = 5;
    private static final int ERR_VENDOR = 8;
    /**
     * 复位页还活着时，每 5 秒把「活跃窗口」续到 15 秒后。
     * 原来只设一次 30 秒：用户盯着屏幕超过 30 秒，服务会以为复位页没了，重新拉起 → 指纹框闪一下重来。
     */
    private static final long HEARTBEAT_MS = 5_000L;
    private static final long HEARTBEAT_WINDOW_MS = 15_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable activeHeartbeat = new Runnable() {
        @Override
        public void run() {
            if (finished) {
                return;
            }
            sp.edit().putLong(AutoResetService.K_ACTIVE_UNTIL,
                    System.currentTimeMillis() + HEARTBEAT_WINDOW_MS).apply();
            handler.postDelayed(this, HEARTBEAT_MS);
        }
    };
    private CancellationSignal signal;
    private SharedPreferences sp;
    private boolean finished = false;
    private boolean succeeded = false;
    private boolean cancelRetryScheduled = false;
    private int generation = 0;
    private int retryCount = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        Log.d(TAG, "onCreate");
        startVerify();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        if (finished) {
            finished = false;
            succeeded = false;
            retryCount = 0;
            generation = 0;
        }
        startVerify();
    }

    private void startVerify() {
        if (finished) {
            return;
        }
        if (signal != null) {
            try {
                signal.cancel();
            } catch (Exception ignored) {
            }
        }
        generation++;
        final int gen = generation;
        signal = new CancellationSignal();
        sp.edit().putLong(AutoResetService.K_ACTIVE_UNTIL,
                System.currentTimeMillis() + ACTIVE_WINDOW_MS).apply();
        handler.removeCallbacks(activeHeartbeat);
        handler.postDelayed(activeHeartbeat, HEARTBEAT_MS);

        BiometricPrompt prompt = new BiometricPrompt.Builder(this)
                .setTitle(getString(R.string.biometric_title))
                .setSubtitle(getString(R.string.biometric_subtitle_auto))
                .setNegativeButton(getString(R.string.action_cancel), getMainExecutor(),
                        (d, w) -> {
                            if (gen == generation && !finished) {
                                handleUserCancel("negative_button");
                            }
                        })
                .build();

        prompt.authenticate(signal, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                if (gen != generation || finished) {
                    return;
                }
                onVerified();
            }

            @Override
            public void onAuthenticationError(int errorCode, CharSequence errString) {
                if (gen != generation || finished) {
                    return;
                }
                Log.d(TAG, "auth error " + errorCode + " " + errString);
                if (isExplicitCancel(errorCode)) {
                    // 锁屏界面下系统也会立刻回 USER_CANCELED(10)（不是用户按的取消）。
                    // 这时按“非主动取消”处理 → WAIT_UNLOCK → 解锁后自动重弹。
                    KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
                    boolean locked = km != null && km.isKeyguardLocked();
                    if (locked) {
                        finishFailure("error_" + errorCode, false);
                    } else {
                        handleUserCancel("error_" + errorCode);
                    }
                } else if (isRetryable(errorCode) && retryCount < MAX_AUTO_RETRIES) {
                    retryCount++;
                    sp.edit().putString(AutoResetService.K_LAST_ERROR,
                            "retry_" + errorCode).apply();
                    Log.w(TAG, "transient auth error, retry " + retryCount + " in "
                            + RETRY_DELAY_MS + "ms");
                    handler.postDelayed(() -> {
                        if (!finished) {
                            startVerify();
                        }
                    }, RETRY_DELAY_MS);
                } else {
                    finishFailure("error_" + errorCode, false);
                }
            }

            @Override
            public void onAuthenticationFailed() {
                Log.d(TAG, "fingerprint mismatch");
            }
        });
    }

    private boolean isExplicitCancel(int code) {
        return code == ERR_USER_CANCELED || code == ERR_NEGATIVE_BUTTON;
    }

    /**
     * 用户点取消/返回：先按“可恢复”处理，1.5 秒后自动重弹一次；
     * 连续取消两次才挂到 wait_unlock（下一次解锁自动补），不再把返回当成永久放弃复位。
     */
    private void handleUserCancel(String reason) {
        if (finished || cancelRetryScheduled) {
            return;
        }
        if (retryCount < MAX_AUTO_RETRIES) {
            cancelRetryScheduled = true;
            retryCount++;
            sp.edit().putString(AutoResetService.K_LAST_ERROR, "cancel_" + reason).apply();
            Log.w(TAG, "user cancel, auto re-show in " + RETRY_DELAY_MS + "ms");
            handler.postDelayed(() -> {
                cancelRetryScheduled = false;
                if (!finished) {
                    startVerify();
                }
            }, RETRY_DELAY_MS);
        } else {
            finishFailure(reason, false);
        }
    }

    private boolean isRetryable(int code) {
        return code == ERR_HW_UNAVAILABLE || code == ERR_UNABLE_TO_PROCESS
                || code == ERR_CANCELED || code == ERR_VENDOR;
    }

    private void onVerified() {
        if (finished) {
            return;
        }
        finished = true;
        succeeded = true;
        handler.removeCallbacksAndMessages(null);
        Log.d(TAG, "verified");
        long now = System.currentTimeMillis();
        sp.edit()
                .putInt(MainActivity.K_COUNT, sp.getInt(MainActivity.K_COUNT, 0) + 1)
                .putLong(MainActivity.K_LAST, now)
                .remove(AutoResetService.K_PENDING)
                .putBoolean(AutoResetService.K_PENDING_TRIGGERED, false)
                .putBoolean(AutoResetService.K_WAIT_UNLOCK, false)
                .putBoolean(AutoResetService.K_CANCELLED, false)
                .putLong(AutoResetService.K_ACTIVE_UNTIL, 0L)
                .putLong(AutoResetService.K_TRIGGER_AT, 0L)
                .putLong(AutoResetService.K_ACTIVITY_FLOOR, now)
                .putInt(AutoResetService.K_START_RETRIES, 0)
                .putString(AutoResetService.K_LAST_ERROR, "")
                .apply();
        Db.get(this).log(Db.KIND_RESET, Db.TRIGGER_AUTO, true);
        closeQuietly();
    }

    private void finishFailure(String reason, boolean explicitCancel) {
        if (finished) {
            return;
        }
        finished = true;
        handler.removeCallbacksAndMessages(null);
        Log.w(TAG, "auth failed: " + reason + (explicitCancel ? " (user cancel)" : ""));
        sp.edit()
                .putString(AutoResetService.K_LAST_ERROR, reason)
                .putLong(AutoResetService.K_ACTIVE_UNTIL, 0L)
                .putInt(AutoResetService.K_START_RETRIES, 0)
                // 用户主动取消：本次不再自动重试，等下一次进出安全文件夹
                // 系统失败：挂到下一次解锁后自动补一次
                .putBoolean(AutoResetService.K_PENDING_TRIGGERED, explicitCancel)
                .putBoolean(AutoResetService.K_WAIT_UNLOCK, !explicitCancel)
                .putBoolean(AutoResetService.K_CANCELLED, explicitCancel)
                .apply();
        Db.get(this).log(Db.KIND_RESET, Db.TRIGGER_AUTO, false);
        closeQuietly();
    }

    private void closeQuietly() {
        if (signal != null) {
            try {
                signal.cancel();
            } catch (Exception ignored) {
            }
        }
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    public void onBackPressed() {
        if (!finished) {
            handleUserCancel("back");
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (signal != null) {
            try {
                signal.cancel();
            } catch (Exception ignored) {
            }
        }
        if (!finished && !succeeded && sp != null) {
            sp.edit()
                    .putString(AutoResetService.K_LAST_ERROR, "activity_destroyed")
                    .putLong(AutoResetService.K_ACTIVE_UNTIL, 0L)
                    .putBoolean(AutoResetService.K_PENDING_TRIGGERED, false)
                    .putBoolean(AutoResetService.K_WAIT_UNLOCK, true)
                    .putBoolean(AutoResetService.K_CANCELLED, false)
                    .apply();
            Db.get(this).log(Db.KIND_RESET, Db.TRIGGER_AUTO, false);
        }
        super.onDestroy();
    }
}