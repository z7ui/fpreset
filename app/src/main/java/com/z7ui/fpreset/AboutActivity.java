package com.z7ui.fpreset;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;

/** 关于页：版本、检查更新、链接、崩溃记录、诊断入口。 */
public class AboutActivity extends AppCompatActivity {

    private TextView tvUpdateState;
    private boolean checked = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);

        MaterialToolbar bar = findViewById(R.id.toolbar);
        bar.setNavigationOnClickListener(v -> finish());

        TextView tvVersion = findViewById(R.id.tv_app_version);
        tvVersion.setText(getString(R.string.version_fmt,
                Updater.currentVersionName(this), Updater.currentVersionCode(this)));

        TextView tvAuthor = findViewById(R.id.tv_author);
        tvAuthor.setText(getString(R.string.author_format, AppMeta.AUTHOR));
        tvAuthor.setOnClickListener(v -> open(AppMeta.AUTHOR_URL));

        TextView tvMeta = findViewById(R.id.tv_meta);
        tvMeta.setText(getPackageName() + " · Android " + android.os.Build.VERSION.RELEASE);

        tvUpdateState = findViewById(R.id.tv_update_state);
        findViewById(R.id.row_update).setOnClickListener(v -> checkUpdate(true));
        findViewById(R.id.row_blog).setOnClickListener(v -> open(AppMeta.BLOG_URL));
        findViewById(R.id.row_repo).setOnClickListener(v -> open(AppMeta.REPO_URL));
        findViewById(R.id.row_more).setOnClickListener(v -> open(AppMeta.MORE_URL));

        setupCrash();
        setupDevice();
        setupRecords();
        setupPerms();
        checkUpdate(false);
    }

    private void setupCrash() {
        View card = findViewById(R.id.card_crash);
        TextView state = findViewById(R.id.tv_crash_state);
        String last = Crashes.last(this);
        if (TextUtils.isEmpty(last)) {
            card.setVisibility(View.GONE);
            return;
        }
        card.setVisibility(View.VISIBLE);
        state.setText(R.string.crash_hint);
        findViewById(R.id.row_crash).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle(R.string.crash_title)
                        .setMessage(last)
                        .setPositiveButton(R.string.action_close, null)
                        .setNegativeButton(R.string.action_clear, (d, w) -> {
                            Crashes.clear(this);
                            card.setVisibility(View.GONE);
                        })
                        .show());
    }

    private TextView tvRecordsState;

    @Override
    protected void onResume() {
        super.onResume();
        refreshRecords();
    }

    private void setupDevice() {
        TextView tv = findViewById(R.id.tv_device_state);
        String brand = android.os.Build.MANUFACTURER;
        tv.setText(brand + " " + android.os.Build.MODEL);
        boolean samsung = "samsung".equalsIgnoreCase(brand);
        tv.setTextColor(getColor(samsung ? R.color.state_ok : R.color.state_warn));
        findViewById(R.id.row_device).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle(R.string.device_dialog_title)
                        .setMessage(
                                getString(R.string.device_dialog_message))
                        .setPositiveButton(R.string.action_ok, null)
                        .show());
    }

    private void setupRecords() {
        tvRecordsState = findViewById(R.id.tv_records_state);
        refreshRecords();
        findViewById(R.id.row_clear_records).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle(R.string.clear_records_title)
                        .setMessage(R.string.clear_records_message)
                        .setNegativeButton(R.string.action_cancel, null)
                        .setPositiveButton(R.string.action_confirm_clear, (d, w) -> {
                            Db.get(this).clear();
                            refreshRecords();
                            toast(getString(R.string.toast_cleared));
                        })
                        .show());
    }

    private void refreshRecords() {
        if (tvRecordsState != null) {
            tvRecordsState.setText(getString(R.string.records_count_format, Db.get(this).count()));
        }
    }

    private void setupPerms() {
        findViewById(R.id.row_perms).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle(R.string.permissions_title)
                        .setMessage(R.string.permissions_message)
                        .setPositiveButton(R.string.action_ok, null)
                        .show());
    }

    private void checkUpdate(boolean manual) {
        if (!manual && checked) {
            return;
        }
        checked = true;
        tvUpdateState.setText(R.string.update_checking);

        Updater.check(this, info -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (info == null) {
                tvUpdateState.setText(R.string.update_latest);
                if (manual) {
                    toast(getString(R.string.toast_latest));
                }
                return;
            }
            tvUpdateState.setText(getString(R.string.update_new, info.version));
            if (manual) {
                new AlertDialog.Builder(this)
                        .setTitle(getString(R.string.update_dialog_title, info.version))
                        .setMessage(TextUtils.isEmpty(info.notes)
                                ? getString(R.string.update_current_format, Updater.currentVersionName(this), info.version)
                                : info.notes)
                        .setNegativeButton(R.string.action_later, null)
                        .setPositiveButton(R.string.action_download, (d, w) -> open(info.apkUrl))
                        .show();
            }
        });
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            toast(getString(R.string.toast_no_browser));
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}