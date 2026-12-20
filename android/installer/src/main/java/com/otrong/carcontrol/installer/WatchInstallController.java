package com.otrong.carcontrol.installer;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Drives Android Watch wireless ADB mDNS discovery, six-digit pairing, APK streaming install,
 * and installed version probing.
 */
final class WatchInstallController {
    interface Host {
        boolean isVisible();
        boolean isWatchSelected();
        BundledPackages packages();
        InstallPackages installPackages();
        GitHubRelease.Updates updates();
        InstallPackages.LocalPackage watchLocalPackage();
        SharedPreferences deviceSettings();
        void refreshUpdates();
        void setStatus(String message);
        void showWearableInstallComplete(String message);
        int accentColor();
        int secondaryColor();
    }

    private record WatchInstallOutcome(AppUpdate.Installed version, String message) {}

    private final Activity activity;
    private final Handler main;
    private final InstallerOperationRunner runner;
    private final Host host;

    private LinearLayout watchSettingsView;
    private TextView watchScanStatusView;
    private EditText watchIpInput;
    private EditText watchPairPortInput;
    private EditText watchPairCodeInput;
    private EditText watchConnectPortInput;

    private WatchDiscovery watchDiscovery;
    private String watchProbeEndpoint = "";
    private boolean watchReading;
    private boolean watchRead;
    private int watchProbeSequence;
    private long lastWatchProbe;
    private AppUpdate.Installed watchedVersion;

    WatchInstallController(Activity activity, Handler main, InstallerOperationRunner runner, Host host) {
        this.activity = activity;
        this.main = main;
        this.runner = runner;
        this.host = host;
    }

    static String formatEndpointKey(String ip, String port) {
        return (ip == null ? "" : ip.trim()) + "|" + (port == null ? "" : port.trim());
    }

    void bindViews(LinearLayout watchSettingsView, TextView watchScanStatusView,
                   EditText watchIpInput, EditText watchPairPortInput,
                   EditText watchPairCodeInput, EditText watchConnectPortInput) {
        this.watchSettingsView = watchSettingsView;
        this.watchScanStatusView = watchScanStatusView;
        this.watchIpInput = watchIpInput;
        this.watchPairPortInput = watchPairPortInput;
        this.watchPairCodeInput = watchPairCodeInput;
        this.watchConnectPortInput = watchConnectPortInput;
    }

    String watchEndpoint() {
        if (watchIpInput == null || watchConnectPortInput == null) return "|";
        return formatEndpointKey(watchIpInput.getText().toString(), watchConnectPortInput.getText().toString());
    }

    boolean matchesProbedEndpoint() {
        return watchEndpoint().equals(watchProbeEndpoint);
    }

    boolean isWatchReading() {
        return watchReading;
    }

    boolean isWatchRead() {
        return watchRead;
    }

    AppUpdate.Installed watchedVersion() {
        return watchedVersion;
    }

    void startDiscovery() {
        if (watchDiscovery == null) {
            watchDiscovery = new WatchDiscovery(activity.getApplicationContext(), new WatchDiscovery.Listener() {
                @Override public void onEndpointFound(WatchDiscovery.Endpoint endpoint) {
                    onEndpointDiscovered(endpoint);
                }

                @Override public void onDiscoveryFailed() {
                    if (watchScanStatusView != null) {
                        watchScanStatusView.setText(R.string.watch_scan_failed);
                        watchScanStatusView.setTextColor(host.secondaryColor());
                    }
                }
            });
        }
        if (watchScanStatusView != null) {
            watchScanStatusView.setText(R.string.watch_scan_running);
            watchScanStatusView.setTextColor(host.secondaryColor());
        }
        watchDiscovery.start();
    }

    void rescan() {
        if (watchDiscovery == null) {
            startDiscovery();
            return;
        }
        if (watchScanStatusView != null) {
            watchScanStatusView.setText(R.string.watch_scan_running);
            watchScanStatusView.setTextColor(host.secondaryColor());
        }
        watchDiscovery.restart();
    }

    void stopDiscovery() {
        if (watchDiscovery != null) watchDiscovery.stop();
    }

    private void onEndpointDiscovered(WatchDiscovery.Endpoint endpoint) {
        if (!host.isVisible() || !host.isWatchSelected()) return;
        if (!endpoint.ip().equals(watchIpInput.getText().toString().trim())) {
            watchIpInput.setText(endpoint.ip());
        }
        String portText = Integer.toString(endpoint.port());
        if (endpoint.pairing()) {
            if (!portText.equals(watchPairPortInput.getText().toString().trim())) {
                watchPairPortInput.setText(portText);
            }
            watchScanStatusView.setText(activity.getString(R.string.watch_scan_found_pair, endpoint.ip(), endpoint.port()));
            watchScanStatusView.setTextColor(host.accentColor());
            if (watchPairCodeInput.getText().toString().trim().isEmpty()) {
                watchPairCodeInput.requestFocus();
            }
        } else {
            if (!portText.equals(watchConnectPortInput.getText().toString().trim())) {
                watchConnectPortInput.setText(portText);
            }
            watchScanStatusView.setText(activity.getString(R.string.watch_scan_found_connect, endpoint.ip(), endpoint.port()));
            watchScanStatusView.setTextColor(host.accentColor());
        }
    }

    void pairWatch() {
        if (runner.isBusy()) return;
        try {
            String ip = WatchAdb.localIp(watchIpInput.getText().toString());
            int port = WatchAdb.port(watchPairPortInput.getText().toString());
            String code = watchPairCodeInput.getText().toString().trim();
            if (!code.matches("[0-9]{6}")) {
                watchPairCodeInput.setError("请输入手表显示的六位配对码");
                return;
            }
            watchPairCodeInput.setText("");
            runner.start("正在与手表配对", "配对失败。请在手表上重新打开「使用配对码配对」并核对端口和配对码。", 40,
                    operation -> {
                        try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                            operation.attach(adb);
                            if (!adb.pair(ip, port, code)) {
                                throw new InstallFailure("手表拒绝配对，请重新获取配对码和配对端口。");
                            }
                            return activity.getString(R.string.watch_paired);
                        }
                    });
        } catch (IOException | IllegalArgumentException invalid) {
            host.setStatus(invalid.getMessage());
        }
    }

    void installWatch() {
        if (host.packages() == null || runner.isBusy()) return;
        try {
            String ip = WatchAdb.localIp(watchIpInput.getText().toString());
            int port = WatchAdb.port(watchConnectPortInput.getText().toString());
            String endpoint = watchEndpoint();
            GitHubRelease.Release release = host.updates().forTarget(InstallTarget.WATCH);
            InstallPackages.LocalPackage local = host.watchLocalPackage();
            watchProbeSequence++;
            watchReading = false;
            runner.runOperation("正在准备手表 APK", 140, false,
                    operation -> {
                        InstallPackages.Selected selected = host.installPackages().resolve(
                                InstallTarget.WATCH, release, local, operation::report);
                        try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                            operation.attach(adb);
                            WatchAdb.Result result = adb.install(ip, port, selected.bytes(), selected.versionCode(),
                                    operation::report);
                            host.deviceSettings().edit().putString("target", InstallTarget.WATCH.name())
                                    .putString("watchIp", ip).putString("watchPort", Integer.toString(port)).apply();
                            String model = result.model().isEmpty() || result.model().length() > 48
                                    ? activity.getString(R.string.watch_5) : result.model();
                            AppUpdate.Installed version = result.versionChecked()
                                    ? new AppUpdate.Installed(selected.version(), selected.versionCode()) : null;
                            String message = selected.label() + "\n" + (result.versionChecked()
                                    ? activity.getString(R.string.watch_confirmed, model)
                                    : activity.getString(R.string.watch_accepted));
                            return new WatchInstallOutcome(version, message);
                        }
                    }, outcome -> {
                        acceptWatchVersion(endpoint, outcome.version() != null, outcome.version());
                        host.showWearableInstallComplete(outcome.message());
                    }, ignored -> {}, failure -> {
                        if (watchSettingsView != null) watchSettingsView.setVisibility(View.VISIBLE);
                        host.setStatus(InstallerOperationRunner.failureMessage(failure,
                                "手表连接中断，请核对无线调试地址及连接端口，再查看手表安装状态。"));
                    });
        } catch (IOException | IllegalArgumentException invalid) {
            if (watchSettingsView != null) watchSettingsView.setVisibility(View.VISIBLE);
            host.setStatus(invalid.getMessage());
        }
    }

    void probeWatch(boolean manual) {
        if (!host.isVisible() || runner.isBusy() || watchReading) return;
        String endpoint = watchEndpoint();
        if (!manual) {
            String lastIp = host.deviceSettings().getString("watchIp", "");
            String lastPort = host.deviceSettings().getString("watchPort", "");
            if (lastIp.isEmpty() || lastPort.isEmpty() || !endpoint.equals(formatEndpointKey(lastIp, lastPort))) return;
            if (endpoint.equals(watchProbeEndpoint) && SystemClock.elapsedRealtime() - lastWatchProbe < 30_000) return;
        }
        final String ip;
        final int port;
        try {
            ip = WatchAdb.localIp(watchIpInput.getText().toString());
            port = WatchAdb.port(watchConnectPortInput.getText().toString());
        } catch (IOException | IllegalArgumentException invalid) {
            if (manual) host.setStatus(invalid.getMessage());
            return;
        }

        int sequence = ++watchProbeSequence;
        watchProbeEndpoint = endpoint;
        watchReading = true;
        watchRead = false;
        watchedVersion = null;
        host.refreshUpdates();
        runner.versionWorker().execute(() -> {
            AppUpdate.Installed installed = null;
            boolean read = false;
            try (WatchAdb adb = new WatchAdb(activity.getApplicationContext())) {
                ScheduledFuture<?> timeout = runner.deadlines().schedule(() -> {
                    try {
                        adb.close();
                    } catch (IOException ignored) {
                    }
                }, 10, TimeUnit.SECONDS);
                try {
                    installed = adb.readInstalled(ip, port);
                    read = true;
                } finally {
                    timeout.cancel(false);
                }
            } catch (Exception ignored) {
            }
            AppUpdate.Installed result = installed;
            boolean verified = read;
            main.post(() -> {
                if (!activity.isDestroyed() && sequence == watchProbeSequence) {
                    acceptWatchVersion(endpoint, verified, result);
                }
            });
        });
    }

    private void acceptWatchVersion(String endpoint, boolean read, AppUpdate.Installed version) {
        watchProbeEndpoint = endpoint;
        lastWatchProbe = SystemClock.elapsedRealtime();
        watchReading = false;
        watchRead = read;
        watchedVersion = version;
        host.refreshUpdates();
    }
}
