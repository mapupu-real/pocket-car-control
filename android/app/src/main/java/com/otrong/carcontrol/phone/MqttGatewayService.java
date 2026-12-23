package com.otrong.carcontrol.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import org.eclipse.paho.client.mqttv3.IMqttActionListener;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.IMqttToken;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

import java.nio.charset.StandardCharsets;

/**
 * Foreground service owning the outbound MQTT connection to the NAS Mosquitto broker.
 * Uses Paho automatic reconnect, a retained LWT "offline" and resubscribes on every reconnect.
 */
public class MqttGatewayService extends Service {
    static final String ACTION_START = "com.otrong.carcontrol.phone.action.MQTT_START";
    static final String ACTION_STOP = "com.otrong.carcontrol.phone.action.MQTT_STOP";
    static final String EXTRA_RECONNECT = "reconnect";

    private static final String TAG = "MqttGateway";
    private static final String CHANNEL = "mqtt_gateway";
    private static final int NOTICE_ID = 12;
    // Recover short outages faster without increasing the sustained retry rate.
    private static final long[] INITIAL_RETRIES_MS = {2_000L, 5_000L, 10_000L, 20_000L};
    private static final long RETRY_MAX_MS = 30_000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private BleGateway ble;
    private MqttGateway gateway;
    private MqttAsyncClient client;
    private boolean stopping;
    private boolean retryScheduled;
    private int retryAttempt;
    private boolean connectFailureReported;
    private final Runnable retry = () -> {
        retryScheduled = false;
        if (!stopping) connect();
    };
    private final MqttGateway.Transport transport = new MqttGateway.Transport() {
        @Override public void publish(String topic, String payload, boolean retained) {
            publishInternal(topic, payload, retained);
        }

        @Override public void disconnect() {
            shutdownClientAsync();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        gateway = ((GarageApp) getApplication()).mqtt;
        createChannel();
        startForegroundCompat(buildNotification("正在连接 MQTT"));
        if (gateway != null) gateway.attach(transport);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (gateway == null) gateway = ((GarageApp) getApplication()).mqtt;
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action) || gateway == null || !gateway.isEnabled()) {
            stopGateway();
            return START_NOT_STICKY;
        }
        stopping = false;
        if (ble == null) ble = new BleGateway(this, gateway);
        ble.start();
        // Give the old client a moment to leave the broker before the same client id reconnects.
        if (intent != null && intent.getBooleanExtra(EXTRA_RECONNECT, false) && client != null) {
            shutdownClientAsync();
            updateNotification();
            main.postDelayed(this::connect, 1_200L);
            return START_STICKY;
        }
        updateNotification();
        connect();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public void onDestroy() {
        if (ble != null) ble.stop();
        stopping = true;
        main.removeCallbacks(retry);
        retryScheduled = false;
        if (gateway != null) {
            gateway.detach(transport);
            gateway.onDetached();
        }
        shutdownClientAsync();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    static MqttConnectOptions commandSessionOptions(boolean tls) {
        MqttConnectOptions options = new MqttConnectOptions();
        options.setCleanSession(true);
        if (tls) {
            options.setSocketFactory(javax.net.ssl.SSLSocketFactory.getDefault());
            options.setHttpsHostnameVerificationEnabled(true);
        }
        return options;
    }

    static boolean admitsDelivery(MqttMessage message) {
        return message != null && !message.isRetained();
    }

    private void connect() {
        if (stopping || gateway == null) return;
        MqttGatewayConfig.Values values = gateway.config();
        if (!values.enabled() || !values.complete()) {
            if (gateway != null) gateway.onConnectionLost("配置不完整");
            stopSelf();
            return;
        }
        MqttAsyncClient current = client;
        if (current != null) {
            if (current.isConnected()) {
                gateway.onConnected(false);
            }
            return; // Connecting or waiting for automatic reconnect.
        }
        String uri = values.brokerUri();
        connectFailureReported = false;
        try {
            MqttAsyncClient created = new MqttAsyncClient(uri, gateway.clientId(), new MemoryPersistence());
            MqttConnectOptions options = commandSessionOptions(values.tls());
            options.setAutomaticReconnect(true);
            options.setMaxReconnectDelay((int) RETRY_MAX_MS);
            options.setConnectionTimeout(8);
            options.setKeepAliveInterval(30);
            options.setUserName(values.username());
            options.setPassword(values.password().toCharArray());
            options.setWill(MqttProtocol.TOPIC_AVAILABILITY,
                    MqttProtocol.AVAILABILITY_OFFLINE.getBytes(StandardCharsets.UTF_8), 1, true);
            created.setCallback(new MqttCallbackExtended() {
                @Override public void connectComplete(boolean reconnect, String serverURI) {
                    main.post(() -> onConnected(reconnect));
                }

                @Override public void connectionLost(Throwable cause) {
                    main.post(() -> onConnectionLost(cause));
                }

                @Override public void messageArrived(String topic, MqttMessage message) {
                    if (gateway != null && admitsDelivery(message)) gateway.onMessage(topic, message.getPayload());
                }

                @Override public void deliveryComplete(IMqttDeliveryToken token) { }
            });
            client = created;
            gateway.onConnecting(values.host() + ":" + values.port());
            IMqttToken connectToken = created.connect(options);
            connectToken.setActionCallback(new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken token) {
                    main.post(() -> {
                        retryAttempt = 0;
                        retryScheduled = false;
                    });
                }

                @Override public void onFailure(IMqttToken token, Throwable exception) {
                    main.post(() -> { if (client == created) onConnectFailed(exception); });
                }
            });
            // The initial connect can fail before the callback is attached; poll the token once
            // instead of staying "connecting" forever.
            main.postDelayed(() -> {
                if (stopping || client != created) return;
                if (created.isConnected()) return;
                if (!connectToken.isComplete() && connectToken.getException() == null) return;
                Throwable cause = connectToken.getException();
                onConnectFailed(cause != null ? cause : new MqttException(MqttException.REASON_CODE_CLIENT_TIMEOUT));
            }, 10_000L);
        } catch (MqttException | RuntimeException failed) {
            onConnectFailed(failed);
        }
    }

    private void onConnected(boolean reconnect) {
        if (stopping || gateway == null) return;
        retryAttempt = 0;
        retryScheduled = false;
        publishInternal(MqttProtocol.TOPIC_AVAILABILITY, MqttProtocol.AVAILABILITY_ONLINE, true);
        subscribeInternal();
        gateway.onConnected(reconnect);
        updateNotification();
    }

    private void onConnectionLost(Throwable cause) {
        if (stopping || gateway == null) return;
        if (client != null && client.isConnected()) return;
        gateway.onConnectionLost("连接断开，正在重连");
        updateNotification();
    }

    private void onConnectFailed(Throwable error) {
        if (stopping || gateway == null || connectFailureReported) return;
        connectFailureReported = true;
        Log.w(TAG, "connect failed: " + describe(error));
        MqttAsyncClient failed = client;
        client = null;
        if (failed != null) {
            try { failed.close(true); } catch (Exception ignored) { }
        }
        gateway.onConnectionLost("连接失败，稍后重试：" + describe(error));
        gateway.reportConnectFailure(describe(error));
        updateNotification();
        scheduleRetry();
    }

    private static String describe(Throwable error) {
        if (error instanceof MqttException) return "MQTT 错误码 " + ((MqttException) error).getReasonCode();
        return error == null ? "未知错误" : error.getClass().getSimpleName();
    }

    private void scheduleRetry() {
        if (stopping || retryScheduled) return;
        retryScheduled = true;
        long delay = retryAttempt < INITIAL_RETRIES_MS.length
                ? INITIAL_RETRIES_MS[retryAttempt++] : RETRY_MAX_MS;
        main.postDelayed(retry, delay);
    }

    private void subscribeInternal() {
        MqttAsyncClient current = client;
        if (current == null) return;
        try {
            current.subscribe(MqttProtocol.TOPIC_CMD, 1, null, new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken token) { }

                @Override public void onFailure(IMqttToken token, Throwable exception) {
                    Log.w(TAG, "subscribe failed", exception);
                }
            });
        } catch (MqttException | RuntimeException failed) {
            Log.w(TAG, "subscribe failed", failed);
        }
    }

    private void publishInternal(String topic, String payload, boolean retained) {
        MqttAsyncClient current = client;
        if (current == null || !current.isConnected()) return;
        try {
            current.publish(topic, payload.getBytes(StandardCharsets.UTF_8), 1, retained);
        } catch (MqttException | RuntimeException failed) {
            Log.w(TAG, "publish failed", failed);
        }
    }

    private void stopGateway() {
        if (ble != null) ble.stop();
        stopping = true;
        main.removeCallbacks(retry);
        retryScheduled = false;
        if (gateway != null) {
            gateway.detach(transport);
            gateway.onDisabled();
        }
        shutdownClientAsync();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void shutdownClientAsync() {
        MqttAsyncClient current = client;
        client = null;
        if (current == null) return;
        Thread thread = new Thread(() -> {
            try {
                if (current.isConnected()) {
                    current.publish(MqttProtocol.TOPIC_AVAILABILITY,
                            MqttProtocol.AVAILABILITY_OFFLINE.getBytes(StandardCharsets.UTF_8), 1, true)
                            .waitForCompletion(1_000);
                    current.disconnect().waitForCompletion(1_000);
                }
            } catch (Exception ignored) {
                // Broker/LWT covers abrupt disconnects.
            }
            try { current.close(); } catch (Exception ignored) { }
        }, "mqtt-shutdown");
        thread.setDaemon(true);
        thread.start();
    }

    private void createChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "MQTT 远程网关",
                NotificationManager.IMPORTANCE_LOW));
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, NOTICE_ID, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_garage)
                .setContentTitle("口袋车控 MQTT 网关")
                .setContentText(text)
                .setContentIntent(content)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .build();
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTICE_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTICE_ID, notification);
        }
    }

    private void updateNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null || gateway == null) return;
        manager.notify(NOTICE_ID, buildNotification(gateway.subtitle()));
    }
}
