package com.otrong.carcontrol.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.otrong.carcontrol.appearance.ThemeDialogs;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates automatic (throttled) and manual update checks for the phone companion
 * and paired wearable channel, download progress UI, install-permission handoff, and
 * fallback browser links.
 */
final class AppUpdateController {
    interface Host {
        boolean isScreenReady();
        boolean isOtherDialogShowing();
        boolean isCoveredByOverlay();
        WearDeviceMode wearDeviceMode();
        String installedWearVersion();
    }

    private final Activity activity;
    private final ThemeDialogs dialogs;
    private final SharedPreferences prefs;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "app-updater");
        thread.setDaemon(true);
        return thread;
    });

    private AlertDialog activeDialog;
    private AlertDialog progressDialog;
    private boolean checking;
    private boolean downloading;
    private boolean waitingForInstallPermission;
    private AppUpdater.ReleaseInfo pendingInstallRelease;
    private AtomicBoolean activeCancel;

    AppUpdateController(Activity activity, ThemeDialogs dialogs, SharedPreferences prefs, Host host) {
        this.activity = activity;
        this.dialogs = dialogs;
        this.prefs = prefs;
        this.host = host;
    }

    boolean isDialogShowing() {
        return (activeDialog != null && activeDialog.isShowing())
                || (progressDialog != null && progressDialog.isShowing());
    }

    void maybeAutoCheck() {
        if (checking || downloading) return;
        long now = System.currentTimeMillis();
        if (!AppUpdater.shouldRunAutoCheck(AppUpdater.lastAutoCheck(prefs), now, AppUpdater.AUTO_CHECK_COOLDOWN_MS)) {
            return;
        }
        AppUpdater.recordAutoCheck(prefs, now);
        startCheck(false);
    }

    void checkManually() {
        if (downloading) {
            Toast.makeText(activity, "正在下载更新，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checking) {
            Toast.makeText(activity, "正在检查更新，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        startCheck(true);
    }

    void continuePendingInstall() {
        if (!waitingForInstallPermission || pendingInstallRelease == null) return;
        waitingForInstallPermission = false;
        AppUpdater.ReleaseInfo release = pendingInstallRelease;
        pendingInstallRelease = null;
        if (canInstallPackages()) {
            startPhoneDownloadAndInstall(release);
        } else {
            Toast.makeText(activity, "尚未开启允许安装未知应用权限，可在「设置 → 关于 → 检查更新」重试",
                    Toast.LENGTH_LONG).show();
        }
    }

    void onDestroy() {
        if (activeCancel != null) activeCancel.set(true);
        dismissActiveDialog();
        dismissProgressDialog();
        executor.shutdownNow();
    }

    private void startCheck(boolean manual) {
        checking = true;
        boolean blueOsMode = host.wearDeviceMode().runsBlueOs();
        if (manual) {
            dismissActiveDialog();
            activeDialog = dialogs.builder()
                    .setTitle("检查更新")
                    .setMessage("正在连接更新服务器…")
                    .setCancelable(false)
                    .create();
            activeDialog.setOnDismissListener(d -> activeDialog = null);
            activeDialog.show();
        }
        executor.execute(() -> {
            AppUpdater.CheckResult result = AppUpdater.fetchLatest(blueOsMode);
            main.post(() -> {
                checking = false;
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (manual) {
                    dismissActiveDialog();
                    showManualCheckResult(result, blueOsMode);
                } else {
                    handleAutoCheckResult(result, blueOsMode);
                }
            });
        });
    }

    private void handleAutoCheckResult(AppUpdater.CheckResult result, boolean blueOsMode) {
        String installedPhone = currentVersionName();
        String skippedPhone = prefs.getString(AppUpdater.KEY_SKIPPED_PHONE_VERSION, "");
        if (result.phone() != null && AppUpdater.shouldPromptPhoneUpdate(
                installedPhone,
                result.phone().version(),
                skippedPhone,
                false,
                host.isScreenReady(),
                host.isOtherDialogShowing() || isDialogShowing(),
                host.isCoveredByOverlay())) {
            showPhoneUpdateDialog(result.phone());
            return;
        }

        AppUpdater.ReleaseInfo wearRelease = blueOsMode ? result.vivo() : result.wear();
        String installedWear = host.installedWearVersion();
        String skippedWear = prefs.getString(AppUpdater.KEY_SKIPPED_WEAR_VERSION, "");
        if (wearRelease != null && AppUpdater.shouldPromptWearUpdate(
                installedWear,
                wearRelease.version(),
                skippedWear,
                false,
                host.isScreenReady(),
                host.isOtherDialogShowing() || isDialogShowing(),
                host.isCoveredByOverlay())) {
            showWearUpdateDialog(wearRelease, blueOsMode);
        }
    }

    private void showManualCheckResult(AppUpdater.CheckResult result, boolean blueOsMode) {
        String installedPhone = currentVersionName();
        String installedWear = host.installedWearVersion();
        AppUpdater.ReleaseInfo phone = result.phone();
        AppUpdater.ReleaseInfo wear = blueOsMode ? result.vivo() : result.wear();

        boolean phoneHasUpdate = phone != null && AppUpdater.isNewerVersion(installedPhone, phone.version());
        boolean wearHasUpdate = wear != null && AppUpdater.isVersion(installedWear)
                && AppUpdater.isNewerVersion(installedWear, wear.version());

        if (phoneHasUpdate) {
            showPhoneUpdateDialog(phone);
            return;
        }

        StringBuilder msg = new StringBuilder();
        msg.append("手机端当前版本：v").append(installedPhone);
        if (phone != null) {
            msg.append("\n手机端最新版本：").append(phone.tag()).append("（已是最新）");
        } else if (result.error() != null) {
            msg.append("\n").append(result.error());
        }

        String wearLabel = blueOsMode ? "vivo / iQOO 蓝河手表" : "穿戴端";
        msg.append("\n\n").append(wearLabel).append("：");
        if (wear != null) {
            msg.append("最新可用 ").append(wear.tag());
            if (AppUpdater.isVersion(installedWear)) {
                msg.append("（当前表端 v").append(installedWear)
                        .append(wearHasUpdate ? "，建议更新）" : "，已是最新）");
            } else {
                msg.append("（暂无法读取手表当前版本）");
            }
            if (!wear.body().isEmpty()) {
                msg.append("\n\n").append(wear.body());
            }
        } else {
            msg.append("暂未获取到版本信息");
        }

        ScrollView scroll = buildScrollableText(msg.toString());
        dismissActiveDialog();
        activeDialog = dialogs.builder()
                .setTitle(wearHasUpdate ? "发现穿戴端新版本" : "检查更新")
                .setView(scroll)
                .setPositiveButton(blueOsMode ? "前往官网下载" : "打开安装助手", (d, w) -> {
                    if (blueOsMode) openUrl(AppUpdater.wearDownloadUrl(true));
                    else openInstallerOrGuide();
                })
                .setNeutralButton("前往官网", (d, w) -> openUrl(AppUpdater.wearDownloadUrl(blueOsMode)))
                .setNegativeButton("关闭", null)
                .create();
        activeDialog.setOnDismissListener(d -> activeDialog = null);
        activeDialog.show();
    }

    private void showPhoneUpdateDialog(AppUpdater.ReleaseInfo release) {
        String installed = currentVersionName();
        StringBuilder content = new StringBuilder();
        content.append("当前版本：v").append(installed)
                .append("  →  最新版本：v").append(release.version());
        if (!release.body().isEmpty()) {
            content.append("\n\n").append(release.body());
        } else {
            content.append("\n\n包含功能改进与稳定性修复。");
        }

        dismissActiveDialog();
        activeDialog = dialogs.builder()
                .setTitle("发现新版口袋车控 v" + release.version())
                .setView(buildScrollableText(content.toString()))
                .setPositiveButton("立即更新", (d, w) -> beginPhoneInstallFlow(release))
                .setNeutralButton("跳过此版本", (d, w) -> {
                    AppUpdater.skipVersion(prefs, AppUpdater.KEY_SKIPPED_PHONE_VERSION, release.version());
                    Toast.makeText(activity, "已跳过 v" + release.version() + "（可在设置中手动检查）",
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("稍后", null)
                .create();
        activeDialog.setOnDismissListener(d -> activeDialog = null);
        activeDialog.show();
    }

    private void showWearUpdateDialog(AppUpdater.ReleaseInfo release, boolean blueOsMode) {
        String label = blueOsMode ? "vivo / iQOO 蓝河手表" : "腕上车控";
        StringBuilder content = new StringBuilder();
        content.append("发现新版").append(label).append(" ").append(release.tag());
        if (!release.body().isEmpty()) {
            content.append("\n\n").append(release.body());
        }

        dismissActiveDialog();
        activeDialog = dialogs.builder()
                .setTitle("发现穿戴端新版本")
                .setView(buildScrollableText(content.toString()))
                .setPositiveButton("打开安装助手", (d, w) -> openInstallerOrGuide())
                .setNeutralButton("前往官网下载", (d, w) -> openUrl(AppUpdater.wearDownloadUrl(blueOsMode)))
                .setNegativeButton("跳过此版本", (d, w) ->
                        AppUpdater.skipVersion(prefs, AppUpdater.KEY_SKIPPED_WEAR_VERSION, release.version()))
                .create();
        activeDialog.setOnDismissListener(d -> activeDialog = null);
        activeDialog.show();
    }

    private void beginPhoneInstallFlow(AppUpdater.ReleaseInfo release) {
        if (Build.VERSION.SDK_INT >= 26 && !canInstallPackages()) {
            pendingInstallRelease = release;
            waitingForInstallPermission = true;
            dismissActiveDialog();
            activeDialog = dialogs.builder()
                    .setTitle("需要安装权限")
                    .setMessage("请在系统设置中允许口袋车控安装未知来源应用，授权完成后返回本应用即可自动继续下载并更新。")
                    .setPositiveButton("前往授权", (d, w) -> openUnknownSourcesSettings())
                    .setNegativeButton("取消", (d, w) -> {
                        waitingForInstallPermission = false;
                        pendingInstallRelease = null;
                    })
                    .create();
            activeDialog.setOnDismissListener(d -> activeDialog = null);
            activeDialog.show();
            return;
        }
        startPhoneDownloadAndInstall(release);
    }

    private void startPhoneDownloadAndInstall(AppUpdater.ReleaseInfo release) {
        if (downloading) return;
        downloading = true;
        AtomicBoolean cancelled = new AtomicBoolean(false);
        activeCancel = cancelled;

        int pad = dp(20);
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, dp(12), pad, dp(8));

        TextView statusView = new TextView(activity);
        statusView.setText("正在获取校验信息（SHA256SUMS.txt）…");
        statusView.setTextSize(14);
        container.addView(statusView);

        ProgressBar progressBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setMax(100);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, -2);
        barParams.topMargin = dp(12);
        container.addView(progressBar, barParams);

        dismissProgressDialog();
        progressDialog = dialogs.builder()
                .setTitle("正在下载 v" + release.version())
                .setView(container)
                .setCancelable(false)
                .setNegativeButton("取消", (d, w) -> {
                    cancelled.set(true);
                    Toast.makeText(activity, "已取消更新下载", Toast.LENGTH_SHORT).show();
                })
                .create();
        progressDialog.setOnDismissListener(d -> progressDialog = null);
        progressDialog.show();

        File apkFile = UpdateApkProvider.apkFile(activity);
        long currentCode = currentVersionCode();
        String expectedPackage = activity.getPackageName();

        executor.execute(() -> {
            String error = null;
            try {
                AppUpdater.downloadAndVerifyPhoneApk(release, apkFile, (percent, downloaded, total) ->
                        main.post(() -> {
                            if (cancelled.get() || progressDialog == null || !progressDialog.isShowing()) return;
                            if (percent >= 0) {
                                progressBar.setIndeterminate(false);
                                progressBar.setProgress(percent);
                                statusView.setText(String.format(Locale.ROOT,
                                        "正在下载并校验… %d%%（%.2f / %.2f MB）",
                                        percent, downloaded / 1048576.0, total / 1048576.0));
                            } else {
                                progressBar.setIndeterminate(true);
                                statusView.setText(String.format(Locale.ROOT,
                                        "正在下载并校验… %.2f MB", downloaded / 1048576.0));
                            }
                        }), cancelled);
                if (!cancelled.get()) {
                    main.post(() -> {
                        if (progressDialog != null && progressDialog.isShowing()) {
                            progressBar.setIndeterminate(true);
                            statusView.setText("正在校验包名与签名兼容性…");
                        }
                    });
                    error = AppUpdater.verifyApkPackageAndSignature(
                            activity, apkFile, expectedPackage, currentCode);
                }
            } catch (IOException failed) {
                error = failed.getMessage() == null ? "下载或校验失败" : failed.getMessage();
            }

            final String finalError = error;
            main.post(() -> {
                downloading = false;
                activeCancel = null;
                dismissProgressDialog();
                if (cancelled.get() || activity.isFinishing() || activity.isDestroyed()) return;
                if (finalError != null) {
                    if (apkFile.exists()) apkFile.delete();
                    showFailureDialog(finalError);
                    return;
                }
                launchSystemInstaller();
            });
        });
    }

    private void launchSystemInstaller() {
        Intent install = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(UpdateApkProvider.apkUri(), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(install);
        } catch (ActivityNotFoundException | SecurityException failed) {
            showFailureDialog("未能拉起系统安装器，请前往官网手动下载安装。");
        }
    }

    private void showFailureDialog(String reason) {
        dismissActiveDialog();
        activeDialog = dialogs.builder()
                .setTitle("更新失败")
                .setMessage(reason)
                .setPositiveButton("前往官网下载", (d, w) -> openUrl(AppUpdater.OFFICIAL_SITE_URL))
                .setNegativeButton("关闭", null)
                .create();
        activeDialog.setOnDismissListener(d -> activeDialog = null);
        activeDialog.show();
    }

    private void openInstallerOrGuide() {
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(AppUpdater.INSTALLER_PACKAGE);
        if (launch != null) {
            try {
                activity.startActivity(launch);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // Fall through to guidance dialog.
            }
        }
        dismissActiveDialog();
        activeDialog = dialogs.builder()
                .setTitle("未检测到车控安装助手")
                .setMessage("请前往官网下载安装助手或对应的穿戴端安装包，以完成手表/手环升级。")
                .setPositiveButton("前往官网下载", (d, w) -> openUrl(AppUpdater.OFFICIAL_SITE_URL))
                .setNegativeButton("关闭", null)
                .create();
        activeDialog.setOnDismissListener(d -> activeDialog = null);
        activeDialog.show();
    }

    private void openUnknownSourcesSettings() {
        Intent intent = new Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", activity.getPackageName(), null));
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException unavailable) {
            waitingForInstallPermission = false;
            pendingInstallRelease = null;
            Toast.makeText(activity, "请在系统设置中手动允许安装未知应用", Toast.LENGTH_LONG).show();
        }
    }

    private void openUrl(String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(activity, "未找到可用的浏览器，请手动访问 " + url, Toast.LENGTH_LONG).show();
        }
    }

    private boolean canInstallPackages() {
        return Build.VERSION.SDK_INT < 26 || activity.getPackageManager().canRequestPackageInstalls();
    }

    private String currentVersionName() {
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
            return "";
        }
    }

    private long currentVersionCode() {
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            return info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException ignored) {
            return 0L;
        }
    }

    private ScrollView buildScrollableText(String text) {
        ScrollView scroll = new ScrollView(activity);
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextSize(14);
        view.setLineSpacing(0f, 1.25f);
        view.setTextIsSelectable(true);
        view.setPadding(dp(22), dp(12), dp(22), dp(10));
        scroll.addView(view);
        return scroll;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private void dismissActiveDialog() {
        if (activeDialog != null) {
            activeDialog.dismiss();
            activeDialog = null;
        }
    }

    private void dismissProgressDialog() {
        if (progressDialog != null) {
            progressDialog.dismiss();
            progressDialog = null;
        }
    }
}
