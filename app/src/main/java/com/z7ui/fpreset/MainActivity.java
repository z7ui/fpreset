package com.z7ui.fpreset;

import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.materialswitch.MaterialSwitch;


import java.util.Date;

/**
 * 指纹复位器：按一次主用户指纹，把被安全文件夹切换掉的指纹模板集合复位。
 */
public class MainActivity extends AppCompatActivity {

    public static final String PREFS = "fpreset_prefs";
    public static final String K_COUNT = "verify_count";
    public static final String K_LAST = "last_verify_ms";
    public static final String K_AUTO_RESET = "auto_reset_enabled";

    private TextView tvLastTime;
    private TextView tvTotal;
    private TextView tvAutoState;
    private TextView tvResult;
    private TextView tvAutoHint;
    private TextView tvRootState;
    private TextView tvBatteryState;
    private TextView tvHistoryEmpty;
    private MaterialSwitch swAutoReset;
    private EventAdapter adapter;
    private CancellationSignal signal;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        TextView tvVersion = findViewById(R.id.tv_header_version);
        tvVersion.setText(getString(R.string.version_fmt,
                Updater.currentVersionName(this), Updater.currentVersionCode(this)));

        if (!"samsung".equalsIgnoreCase(android.os.Build.MANUFACTURER)) {
            TextView sub = findViewById(R.id.tv_header_sub);
            sub.setText(R.string.device_not_supported_note);
        }

        tvLastTime = findViewById(R.id.tv_last_time);
        tvTotal = findViewById(R.id.tv_total);
        tvAutoState = findViewById(R.id.tv_auto_state);
        tvResult = findViewById(R.id.tv_result);
        tvAutoHint = findViewById(R.id.tv_auto_hint);
        tvRootState = findViewById(R.id.tv_root_state);
        tvBatteryState = findViewById(R.id.tv_battery_state);
        tvHistoryEmpty = findViewById(R.id.tv_history_empty);
        swAutoReset = findViewById(R.id.sw_auto_reset);

        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);

        swAutoReset.setChecked(sp.getBoolean(K_AUTO_RESET, true));
        swAutoReset.setOnCheckedChangeListener((b, checked) -> {
            sp.edit().putBoolean(K_AUTO_RESET, checked).apply();
            renderStatus();
        });

        findViewById(R.id.btn_verify).setOnClickListener(v -> startVerify());
        findViewById(R.id.btn_enable_acc).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Exception e) {
                Toast.makeText(this, R.string.toast_no_accessibility_settings, Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.row_root).setOnClickListener(v -> requestRoot());
        findViewById(R.id.row_battery).setOnClickListener(v -> requestBatteryWhitelist());
        findViewById(R.id.btn_history_all).setOnClickListener(v ->
                startActivity(new Intent(this, HistoryActivity.class)));
        findViewById(R.id.row_about).setOnClickListener(v ->
                startActivity(new Intent(this, AboutActivity.class)));

        setupLanguageButton();

        adapter = new EventAdapter();
        RecyclerView rv = findViewById(R.id.rv_events);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);

        renderStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderStatus();
    }

    private void setupLanguageButton() {
        // 点一下：中 ↔ EN 直接切换；长按：选「跟随系统 / 中文 / English」
        findViewById(R.id.btn_language).setOnClickListener(v -> {
            LocaleListCompat current = AppCompatDelegate.getApplicationLocales();
            boolean zh = current.isEmpty()
                    ? "zh".equals(getResources().getConfiguration().getLocales().get(0).getLanguage())
                    : current.get(0) != null && current.get(0).getLanguage().startsWith("zh");
            AppCompatDelegate.setApplicationLocales(
                    LocaleListCompat.forLanguageTags(zh ? "en" : "zh-CN"));
        });
        findViewById(R.id.btn_language).setOnLongClickListener(v -> {
            showLanguageDialog();
            return true;
        });
    }

    private void showLanguageDialog() {
        {
            LocaleListCompat current = AppCompatDelegate.getApplicationLocales();
            int selected = 0;
            if (!current.isEmpty() && current.get(0) != null) {
                selected = current.get(0).getLanguage().startsWith("zh") ? 1 : 2;
            }
            String[] items = {
                    getString(R.string.lang_system),
                    getString(R.string.lang_zh),
                    getString(R.string.lang_en)
            };
            // 当前语言前打勾，和常见语言选择器一致
            items[selected] = "✓ " + items[selected];
            new AlertDialog.Builder(this)
                    .setTitle(R.string.language_dialog_title)
                    .setItems(items, (d, which) -> {
                        LocaleListCompat locales;
                        if (which == 0) {
                            locales = LocaleListCompat.getEmptyLocaleList();
                        } else if (which == 1) {
                            locales = LocaleListCompat.forLanguageTags("zh-CN");
                        } else {
                            locales = LocaleListCompat.forLanguageTags("en");
                        }
                        // AppCompat 保存选择并自动重建界面
                        AppCompatDelegate.setApplicationLocales(locales);
                    })
                    .show();
        }
    }

    private void requestRoot() {
        boolean had = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("root_ok", false);
        Toast.makeText(this,
                had ? getString(R.string.root_checking_update) : getString(R.string.root_checking_new),
                Toast.LENGTH_LONG).show();
        new Thread(() -> {
            // 用 requestWithConsent：跳过冷却、最多等 20 秒，够点授权弹窗
            String path = RootShell.requestWithConsent();
            boolean ok = !path.isEmpty();
            runOnUiThread(() -> {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putBoolean("root_ok", ok).apply();
                renderStatus();
                Toast.makeText(this,
                        ok ? getString(R.string.root_available) : getString(R.string.root_failed),
                        Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private boolean accessibilityEnabled() {
        String s = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (s == null) {
            return false;
        }
        // 各 ROM 存法不同：有的写全名 pkg/pkg.Cls，有的写 pkg/.Cls
        String full = getPackageName() + "/" + AutoResetService.class.getName();
        String shortForm = getPackageName() + "/." + AutoResetService.class.getSimpleName();
        return s.contains(full) || s.contains(shortForm);
    }

    private boolean batteryWhitelisted() {
        android.os.PowerManager pm = (android.os.PowerManager)
                getSystemService(android.content.Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestBatteryWhitelist() {
        try {
            Intent i = new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(android.net.Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) {
                Toast.makeText(this, R.string.toast_no_battery_settings, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void renderStatus() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        long last = sp.getLong(K_LAST, 0L);
        tvLastTime.setText(last == 0 ? getString(R.string.placeholder_dash)
                : DateFormat.format("MM-dd HH:mm", new Date(last)));

        tvTotal.setText(String.valueOf(Db.get(this).resetCount()));

        boolean auto = sp.getBoolean(K_AUTO_RESET, true);
        boolean acc = accessibilityEnabled();
        if (!auto) {
            tvAutoState.setText(R.string.auto_state_off);
            tvAutoState.setTextColor(getColor(R.color.state_warn));
            tvAutoHint.setText(R.string.auto_hint_off);
        } else if (!acc) {
            tvAutoState.setText(R.string.auto_state_not_ready);
            tvAutoState.setTextColor(getColor(R.color.state_warn));
            // 装新版本会把无障碍授权冲掉，这是 Android 的行为，用户很容易误以为是功能坏了
            tvAutoHint.setText(R.string.auto_hint_no_accessibility);
        } else if (!sp.getBoolean("root_ok", false)) {
            tvAutoState.setText(R.string.auto_state_no_root);
            tvAutoState.setTextColor(getColor(R.color.state_warn));
            tvAutoHint.setText(R.string.auto_hint_no_root);
        } else {
            tvAutoState.setText(R.string.auto_state_on);
            tvAutoState.setTextColor(getColor(R.color.state_ok));
            tvAutoHint.setText(R.string.auto_reset_desc);
        }
        findViewById(R.id.btn_enable_acc).setVisibility(
                auto && !acc ? android.view.View.VISIBLE : android.view.View.GONE);

        boolean rootOk = sp.getBoolean("root_ok", false);
        tvRootState.setText(rootOk ? R.string.root_granted : R.string.root_request);
        tvRootState.setTextColor(getColor(rootOk ? R.color.state_ok : R.color.state_warn));

        boolean white = batteryWhitelisted();
        tvBatteryState.setText(white ? R.string.battery_unrestricted : R.string.battery_restricted);
        tvBatteryState.setTextColor(getColor(white ? R.color.state_ok : R.color.state_warn));

        adapter.submit(Db.get(this).recent(5));
        tvHistoryEmpty.setVisibility(adapter.getItemCount() == 0
                ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private void startVerify() {
        if (signal != null) {
            try {
                signal.cancel();
            } catch (Exception ignored) {
            }
        }
        signal = new CancellationSignal();
        tvResult.setText(R.string.verifying);

        BiometricPrompt prompt = new BiometricPrompt.Builder(this)
                .setTitle(getString(R.string.biometric_title))
                .setSubtitle(getString(R.string.biometric_subtitle))
                .setDescription(getString(R.string.biometric_description))
                .setNegativeButton(getString(R.string.action_cancel), getMainExecutor(), (d, w) ->
                        tvResult.setText(R.string.cancelled))
                .build();

        prompt.authenticate(signal, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
                long now = System.currentTimeMillis();
                sp.edit()
                        .putInt(K_COUNT, sp.getInt(K_COUNT, 0) + 1)
                        .putLong(K_LAST, now)
                        .remove(AutoResetService.K_PENDING)
                        .putBoolean(AutoResetService.K_PENDING_TRIGGERED, false)
                        .putBoolean(AutoResetService.K_WAIT_UNLOCK, false)
                        .putBoolean(AutoResetService.K_CANCELLED, false)
                        .putLong(AutoResetService.K_ACTIVE_UNTIL, 0L)
                        .putLong(AutoResetService.K_TRIGGER_AT, 0L)
                        .putLong(AutoResetService.K_ACTIVITY_FLOOR, now)
                        .apply();
                Db.get(MainActivity.this).log(Db.KIND_RESET, Db.TRIGGER_MANUAL, true);
                tvResult.setText(R.string.reset_ok);
                Toast.makeText(MainActivity.this, R.string.toast_reset_ok, Toast.LENGTH_SHORT).show();
                renderStatus();
            }

            @Override
            public void onAuthenticationError(int errorCode, CharSequence errString) {
                tvResult.setText(getString(R.string.auth_error_format, errorCode, errString));
            }

            @Override
            public void onAuthenticationFailed() {
                tvResult.setText(R.string.fingerprint_mismatch);
            }
        });
    }
}