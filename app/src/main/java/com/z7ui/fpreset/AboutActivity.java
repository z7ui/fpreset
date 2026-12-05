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
        tvAuthor.setText("作者：" + AppMeta.AUTHOR);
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
        state.setText("上次运行崩溃过，点击查看");
        findViewById(R.id.row_crash).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle("崩溃记录")
                        .setMessage(last)
                        .setPositiveButton("关闭", null)
                        .setNegativeButton("清除", (d, w) -> {
                            Crashes.clear(this);
                            card.setVisibility(View.GONE);
                        })
                        .show());
    }

    private TextView tvRecordsState;

    private void setupDevice() {
        TextView tv = findViewById(R.id.tv_device_state);
        String brand = android.os.Build.MANUFACTURER;
        tv.setText(brand + " " + android.os.Build.MODEL);
        boolean samsung = "samsung".equalsIgnoreCase(brand);
        tv.setTextColor(getColor(samsung ? R.color.state_ok : R.color.state_warn));
        findViewById(R.id.row_device).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle("适用设备")
                        .setMessage(
                                "适用：三星 Galaxy 手机（One UI，带「安全文件夹」）。\n\n"
                                        + "原理：用指纹进入安全文件夹后，三星指纹 HAL 报给 IFAA 的指纹模板集合会切换，"
                                        + "支付宝 / 银河证券等 IFAA App 会误报「指纹信息已变更」。本工具通过一次"
                                        + "主用户指纹验证，把模板集合复位回主用户。\n\n"
                                        + "其他品牌手机没有这套「三星 HAL + IFAA」组合，本工具无效。")
                        .setPositiveButton("知道了", null)
                        .show());
    }

    private void setupRecords() {
        tvRecordsState = findViewById(R.id.tv_records_state);
        refreshRecords();
        findViewById(R.id.row_clear_records).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle("清理复位记录")
                        .setMessage("会删除所有复位记录与安全文件夹事件，确定？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清理", (d, w) -> {
                            Db.get(this).clear();
                            refreshRecords();
                            toast("已清理");
                        })
                        .show());
    }

    private void refreshRecords() {
        if (tvRecordsState != null) {
            tvRecordsState.setText(Db.get(this).count() + " 条");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshRecords();
    }

    private void setupPerms() {
        findViewById(R.id.row_perms).setOnClickListener(v ->
                new AlertDialog.Builder(this)
                        .setTitle("权限说明")
                        .setMessage(
                                "生物识别：按一次指纹做复位，不读取指纹数据。\n\n"
                                        + "Root：可选。只执行一条只读命令 dumpsys fingerprint，"
                                        + "用来判断你是否用指纹进过安全文件夹；不修改任何系统数据。\n\n"
                                        + "无障碍服务：只判断「是否回到桌面」，不读取屏幕内容，"
                                        + "也不会操作其他应用。\n\n"
                                        + "网络：只用于「检查更新」，不上传任何数据。\n\n"
                                        + "没有存储、联系人、短信、相机、位置、使用情况等任何其他权限。")
                        .setPositiveButton("知道了", null)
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
                    toast("已是最新版本");
                }
                return;
            }
            tvUpdateState.setText(getString(R.string.update_new, info.version));
            if (manual) {
                new AlertDialog.Builder(this)
                        .setTitle("发现新版本 " + info.version)
                        .setMessage(TextUtils.isEmpty(info.notes)
                                ? "当前 v" + Updater.currentVersionName(this) + "，最新 " + info.version
                                : info.notes)
                        .setNegativeButton("以后再说", null)
                        .setPositiveButton("去下载", (d, w) -> open(info.apkUrl))
                        .show();
            }
        });
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            toast("没有可用的浏览器");
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}