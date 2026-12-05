package com.z7ui.fpreset;

import android.app.Activity;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.util.Log;
import android.os.CancellationSignal;

/**
 * 透明、无界面的指纹复位页：只弹系统指纹框，验证完直接关闭。
 * 用于自动复位与通知栏图块，避免整个 App 界面跳出来。
 */
public class PromptActivity extends Activity {

    private static final String TAG = "FpPrompt";

    private CancellationSignal signal;
    private boolean finished = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.d(TAG, "onCreate");
        startVerify();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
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
        signal = new CancellationSignal();

        BiometricPrompt prompt = new BiometricPrompt.Builder(this)
                .setTitle(getString(R.string.biometric_title))
                .setSubtitle(getString(R.string.biometric_subtitle_auto))
                .setNegativeButton(getString(R.string.action_cancel), getMainExecutor(), (d, w) -> finishQuietly())
                .build();

        prompt.authenticate(signal, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                onVerified();
            }

            @Override
            public void onAuthenticationError(int errorCode, CharSequence errString) {
                Log.d(TAG, "auth error " + errorCode + " " + errString);
                finishQuietly();
            }

            @Override
            public void onAuthenticationFailed() {
            }
        });
    }

    private void onVerified() {
        Log.d(TAG, "verified");
        SharedPreferences sp = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        sp.edit()
                .putInt(MainActivity.K_COUNT, sp.getInt(MainActivity.K_COUNT, 0) + 1)
                .putLong(MainActivity.K_LAST, System.currentTimeMillis())
                .apply();
        Db.get(this).log(Db.KIND_RESET, Db.TRIGGER_AUTO, true);
        finishQuietly();
    }

    private void finishQuietly() {
        Log.d(TAG, "finishQuietly");
        finished = true;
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
        finishQuietly();
    }
}