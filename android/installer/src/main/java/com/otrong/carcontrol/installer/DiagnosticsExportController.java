package com.otrong.carcontrol.installer;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import java.io.InputStream;
import java.io.OutputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Handles Mi Fitness log folder/ZIP key extraction, RPK file export, and Vela protocol
 * diagnostics saving/sharing.
 */
final class DiagnosticsExportController {
    private static final String LOG_SETTINGS = "mi-fitness-log";
    private static final String LOG_FOLDER_URI = "folder";

    interface Host {
        BundledPackages packages();
        InstallPackages installPackages();
        GitHubRelease.Updates updates();
        WearableProfile selectedWearable();
        InstallPackages.LocalPackage bandLocalPackage();
        String currentBandAddressText();
        void clearManualAuthKeyInput();
        void setStatus(String message);
        void showShareDiagnosticsAction(Runnable shareAction);
        void resumeBandInstallAfterLogImported();
        int packageLabelRes(InstallTarget target);
    }

    private record SavedDiagnostics(Uri file, int status) {}

    private final Activity activity;
    private final BandDiagnostics bandDiagnostics;
    private final InstallerOperationRunner runner;
    private final Host host;

    private Button folderButton;
    private TextView logStatusView;
    private Uri logFolder;
    private WearableLog.Keys importedKeys;
    private boolean usingPickedZip;
    private boolean resumeBandInstallAfterLog;
    private InstallTarget pendingExport;
    private boolean pendingLocalExport;

    DiagnosticsExportController(Activity activity, BandDiagnostics bandDiagnostics,
                                InstallerOperationRunner runner, Bundle savedState, Host host) {
        this.activity = activity;
        this.bandDiagnostics = bandDiagnostics;
        this.runner = runner;
        this.host = host;
        String savedFolder = activity.getSharedPreferences(LOG_SETTINGS, Context.MODE_PRIVATE)
                .getString(LOG_FOLDER_URI, "");
        if (!savedFolder.isEmpty()) logFolder = Uri.parse(savedFolder);
        if (savedState != null) {
            String export = savedState.getString("rpkExport");
            if (InstallTarget.BAND.name().equals(export)) pendingExport = InstallTarget.BAND;
            else if (InstallTarget.BAND_LITE.name().equals(export)) pendingExport = InstallTarget.BAND_LITE;
            pendingLocalExport = savedState.getBoolean("rpkExportLocal");
        }
    }

    static String formatDiagnosticsFilename(Instant instant, ZoneId zone) {
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
                .withZone(zone).format(instant);
        return "vela-diagnostics-" + stamp + ".txt";
    }

    void bindViews(Button folderButton, TextView logStatusView) {
        this.folderButton = folderButton;
        this.logStatusView = logStatusView;
    }

    boolean hasLogFolder() {
        return logFolder != null;
    }

    boolean canAutoReadLatestLogFolder() {
        return logFolder != null && !usingPickedZip;
    }

    void readLatestLogFolder(Runnable next) {
        if (logFolder != null) readLog(logFolder, true, next);
    }

    boolean hasMatchingLogAddress(String mac) {
        return importedKeys != null && importedKeys.hasAddress(mac);
    }

    boolean hasImportedKeys() {
        return importedKeys != null;
    }

    byte[] copyImportedKey(String mac) {
        return importedKeys == null ? null : importedKeys.copyFor(mac);
    }

    void saveInstanceState(Bundle state) {
        if (pendingExport != null) state.putString("rpkExport", pendingExport.name());
        if (pendingLocalExport) state.putBoolean("rpkExportLocal", true);
    }

    void close() {
        if (importedKeys != null) importedKeys.close();
    }

    void requestLogPicker(boolean chooseFolder, boolean resumeInstallAfter, int requestCode) {
        this.resumeBandInstallAfterLog = resumeInstallAfter;
        chooseLog(chooseFolder, requestCode);
    }

    @SuppressWarnings("deprecation")
    void chooseLog(boolean chooseFolder, int requestCode) {
        Intent picker = new Intent(chooseFolder ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, LogDocuments.INITIAL_FOLDER);
        if (chooseFolder) {
            picker.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        } else {
            picker.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/zip", "application/x-zip-compressed", "application/octet-stream"});
        }
        try {
            activity.startActivityForResult(picker, requestCode);
        } catch (ActivityNotFoundException unavailable) {
            resumeBandInstallAfterLog = false;
            host.setStatus("手机上没有可用的系统文件选择器。");
        }
    }

    void onLogPickerResult(boolean folder, int resultCode, Intent data) {
        boolean continueInstall = resumeBandInstallAfterLog;
        resumeBandInstallAfterLog = false;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (folder) {
            try {
                activity.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException | IllegalArgumentException denied) {
                host.setStatus("系统未授予持续访问权限。可以直接选择日志 ZIP 导入。");
                return;
            }
            Uri previous = logFolder;
            logFolder = uri;
            activity.getSharedPreferences(LOG_SETTINGS, Context.MODE_PRIVATE)
                    .edit().putString(LOG_FOLDER_URI, uri.toString()).apply();
            if (folderButton != null) folderButton.setText(R.string.band_change_log_folder);
            if (previous != null && !previous.equals(uri)) {
                try {
                    activity.getContentResolver().releasePersistableUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (SecurityException ignored) {
                }
            }
            usingPickedZip = false;
        }
        readLog(uri, folder, continueInstall ? host::resumeBandInstallAfterLogImported : null);
    }

    private void readLog(Uri source, boolean folder, Runnable next) {
        runner.runOperation("正在读取小米运动健康日志", "无法读取日志，请重新选择运动健康导出的 ZIP。", 60,
                true, operation -> {
                    Uri file = folder ? LogDocuments.latestZip(activity.getContentResolver(), source) : source;
                    try (InputStream stream = activity.getContentResolver().openInputStream(file)) {
                        if (stream == null) throw new InstallFailure("无法打开日志 ZIP，请重新选择文件。");
                        operation.attach(stream);
                        return WearableLog.read(stream);
                    }
                },
                keys -> {
                    if (importedKeys != null) importedKeys.close();
                    importedKeys = keys;
                    usingPickedZip = !folder;
                    host.clearManualAuthKeyInput();
                    refreshLogStatus();
                    if (next != null) next.run();
                    else if (logStatusView != null) host.setStatus(logStatusView.getText().toString());
                }, WearableLog.Keys::close);
    }

    void refreshLogStatus() {
        if (logStatusView == null) return;
        if (importedKeys == null) {
            logStatusView.setVisibility(View.GONE);
            return;
        }
        String selected = WearableLog.address(host.currentBandAddressText());
        if (selected.isEmpty() && importedKeys.deviceCount() > 1) {
            logStatusView.setText(activity.getString(R.string.band_log_select_multiple, importedKeys.deviceCount()));
        } else {
            logStatusView.setText(selected.isEmpty() ? R.string.band_log_select_device
                    : importedKeys.hasAddress(selected) ? R.string.band_match_log
                    : importedKeys.matches(selected) ? R.string.band_log_unbound : R.string.band_log_no_match);
        }
        logStatusView.setVisibility(View.VISIBLE);
    }

    @SuppressWarnings("deprecation")
    void chooseRpkDestination(int requestCode) {
        WearableProfile selected = host.selectedWearable();
        if (host.packages() == null || runner.isBusy() || selected == null || !selected.target.isRpk()) return;
        pendingExport = selected.target;
        pendingLocalExport = host.bandLocalPackage() != null;
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, pendingExport.asset);
        try {
            activity.startActivityForResult(create, requestCode);
        } catch (ActivityNotFoundException unavailable) {
            pendingExport = null;
            pendingLocalExport = false;
            host.setStatus("手机上没有可用的系统文件选择器。");
        }
    }

    void onExportRpkResult(int resultCode, Intent data) {
        InstallTarget target = pendingExport;
        boolean local = pendingLocalExport;
        pendingExport = null;
        pendingLocalExport = false;
        if (target != null && resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            InstallPackages.LocalPackage bandPkg = host.bandLocalPackage();
            if (local && bandPkg == null) {
                host.setStatus("本地 RPK 选择已失效，请重新选择文件再保存。");
            } else {
                saveRpk(target, data.getData(), local ? bandPkg : null);
            }
        }
    }

    private void saveRpk(InstallTarget target, Uri destination, InstallPackages.LocalPackage local) {
        if (host.packages() == null) return;
        GitHubRelease.Release release = host.updates().forTarget(target);
        runner.start("正在准备 RPK", "保存失败，请检查所选目录后重试。", 75, operation -> {
            InstallPackages.Selected selected = host.installPackages().resolve(target, release, local, operation::report);
            try (OutputStream output = activity.getContentResolver().openOutputStream(destination, "wt")) {
                if (output == null) throw new InstallFailure("无法写入所选文件。");
                operation.attach(output);
                output.write(selected.bytes());
            }
            return "已保存 " + activity.getString(host.packageLabelRes(target)) + " · " + selected.label()
                    + "\n可在 AstroBox 中选择这个文件安装。";
        });
    }

    @SuppressWarnings("deprecation")
    void chooseDiagnosticsDestination(int requestCode) {
        if (runner.isBusy()) return;
        if (!bandDiagnostics.hasEvents()) {
            host.setStatus(activity.getString(R.string.band_diagnostics_empty));
            return;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            saveBandDiagnostics(null);
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE, diagnosticsFilename());
        try {
            activity.startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException unavailable) {
            host.setStatus("手机上没有可用的系统文件选择器。");
        }
    }

    void onExportDiagnosticsResult(int resultCode, Intent data) {
        if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            saveBandDiagnostics(data.getData());
        }
    }

    private static String diagnosticsFilename() {
        return formatDiagnosticsFilename(Instant.now(), ZoneId.systemDefault());
    }

    private void saveBandDiagnostics(Uri destination) {
        runner.runOperation("正在保存诊断日志", "诊断日志保存失败，请检查手机存储空间后重试。", 30, false, operation -> {
            byte[] log = bandDiagnostics.snapshot();
            if (destination == null && Build.VERSION.SDK_INT >= 29) {
                return new SavedDiagnostics(saveDiagnosticsToDownloads(log, operation), R.string.band_diagnostics_downloaded);
            }
            writeDiagnostics(destination, log, operation);
            return new SavedDiagnostics(destination, R.string.band_diagnostics_saved);
        }, this::showSavedDiagnostics, ignored -> {});
    }

    private void showSavedDiagnostics(SavedDiagnostics result) {
        host.setStatus(activity.getString(result.status()));
        host.showShareDiagnosticsAction(() -> shareDiagnostics(result.file()));
    }

    private void shareDiagnostics(Uri file) {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, file)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        share.setClipData(ClipData.newRawUri("Vela diagnostics", file));
        try {
            activity.startActivity(Intent.createChooser(share, activity.getString(R.string.band_share_diagnostics)));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            host.setStatus(activity.getString(R.string.band_share_unavailable));
            host.showShareDiagnosticsAction(() -> shareDiagnostics(file));
        }
    }

    @TargetApi(29)
    private Uri saveDiagnosticsToDownloads(byte[] log, InstallerOperationRunner.Operation operation) throws Exception {
        ContentValues metadata = new ContentValues();
        metadata.put(MediaStore.MediaColumns.DISPLAY_NAME, diagnosticsFilename());
        metadata.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        metadata.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        metadata.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri downloads = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Uri file = activity.getContentResolver().insert(downloads, metadata);
        if (file == null) throw new InstallFailure("无法在下载目录创建诊断文件。");
        boolean saved = false;
        try {
            writeDiagnostics(file, log, operation);
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            ContentValues finished = new ContentValues();
            finished.put(MediaStore.MediaColumns.IS_PENDING, 0);
            saved = activity.getContentResolver().update(file, finished, null, null) == 1;
            if (!saved) throw new InstallFailure("诊断文件写入后无法发布到下载目录。");
            return file;
        } finally {
            if (!saved) {
                try {
                    activity.getContentResolver().delete(file, null, null);
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void writeDiagnostics(Uri destination, byte[] log, InstallerOperationRunner.Operation operation) throws Exception {
        try (OutputStream output = activity.getContentResolver().openOutputStream(destination, "wt")) {
            if (output == null) throw new InstallFailure("无法写入诊断文件。");
            operation.attach(output);
            output.write(log);
        }
    }
}
