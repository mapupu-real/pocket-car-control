package com.otrong.carcontrol.phone;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.*;
import java.util.*;
import static android.bluetooth.BluetoothGatt.*;
import static android.bluetooth.BluetoothGattCharacteristic.*;

@SuppressLint("MissingPermission")
final class BleGateway {
    private static final UUID SERVICE = UUID.fromString("f7b8e511-747c-41fb-bf64-6535468eb701");
    private static final UUID PIPE = UUID.fromString("f7b8e511-747c-41fb-bf64-6535468eb702");
    private static final UUID CCC = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final BleCoordinator gateway;
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;
    private final AdvertiseCallback ads = new AdvertiseCallback() {
        @Override public void onStartFailure(int error) {
            main.post(() -> {
                if (server == null || error == AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED) return;
                stop();
            });
        }
    };
    BleGateway(Context context, BleCoordinator gateway) { this.context=context; this.gateway=gateway; }
    boolean running() { return server != null; }
    void start() {
        if (server != null) return;
        if (Build.VERSION.SDK_INT >= 31 && (context.checkSelfPermission("android.permission.BLUETOOTH_ADVERTISE") != android.content.pm.PackageManager.PERMISSION_GRANTED
                || context.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != android.content.pm.PackageManager.PERMISSION_GRANTED)) return;
        try {
            BluetoothManager manager=context.getSystemService(BluetoothManager.class);
            if (manager == null || manager.getAdapter()==null) return;
            advertiser=manager.getAdapter().getBluetoothLeAdvertiser();
            if (advertiser==null) return;
            Session session=new Session();
            server=session.owner=manager.openGattServer(context,session);
            BluetoothGattService svc=new BluetoothGattService(SERVICE,BluetoothGattService.SERVICE_TYPE_PRIMARY);
            session.pipe.addDescriptor(new BluetoothGattDescriptor(CCC,BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED));
            svc.addCharacteristic(session.pipe);
            if (server==null || !server.addService(svc)) stop();
        } catch (RuntimeException ex) { stop(); }
    }
    private void advertise() {
        if (server == null || advertiser == null) return;
        try {
            advertiser.startAdvertising(new AdvertiseSettings.Builder().setConnectable(true).build(),
                new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(SERVICE)).build(),
                new AdvertiseData.Builder().addServiceData(new ParcelUuid(SERVICE),"E5-GW".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).build(),ads);
        } catch (RuntimeException ex) { stop(); }
    }
    void stop() {
        BluetoothGattServer old=server; server=null;
        try { if (advertiser!=null) advertiser.stopAdvertising(ads); } catch (RuntimeException ignored) { }
        try { if (old!=null) old.close(); } catch (RuntimeException ignored) { }
        advertiser=null;
    }
    private final class Session extends BluetoothGattServerCallback {
        BluetoothGattServer owner;
        final BluetoothGattCharacteristic pipe=new BluetoothGattCharacteristic(PIPE,PROPERTY_WRITE|PROPERTY_NOTIFY,PERMISSION_WRITE_ENCRYPTED);
        final Map<BluetoothDevice,BleFrames> peers=new HashMap<>();
        void post(Runnable r) {
            main.post(() -> {
                if (server==null || server!=owner) return;
                try { r.run(); } catch (SecurityException e) { stop(); }
            });
        }
        @Override public void onServiceAdded(int status,BluetoothGattService svc) {
            post(() -> {
                if (status!=GATT_SUCCESS) { stop(); return; }
                advertise();
            });
        }
        @Override public void onConnectionStateChange(BluetoothDevice d,int status,int state) {
            post(() -> {
                peers.remove(d);
                advertise();
            });
        }
        @Override public void onDescriptorWriteRequest(BluetoothDevice d,int req,BluetoothGattDescriptor desc,
                boolean prepared,boolean response,int offset,byte[] value) {
            post(() -> {
                peers.remove(d);
                boolean ok=BleGatewayPolicy.descriptorWrite(CCC.equals(desc.getUuid()),prepared,response,offset,value,
                    d.getBondState()==BluetoothDevice.BOND_BONDED);
                if (ok && BleGatewayPolicy.enablesNotifications(value)) peers.put(d,new BleFrames());
                if (response) owner.sendResponse(d,req,ok?GATT_SUCCESS:GATT_FAILURE,0,null);
            });
        }
        @Override public void onCharacteristicWriteRequest(BluetoothDevice d,int req,BluetoothGattCharacteristic ch,
                boolean prepared,boolean response,int offset,byte[] value) {
            post(() -> {
                BleFrames frames=peers.get(d);
                boolean valid=BleGatewayPolicy.pipeWrite(frames!=null,PIPE.equals(ch.getUuid()),prepared,response,offset,
                    d.getBondState()==BluetoothDevice.BOND_BONDED);
                String command=null;
                if (valid) {
                    try { command=frames.append(value,d.getBondState()==BluetoothDevice.BOND_BONDED,SystemClock.elapsedRealtime()); }
                    catch (IllegalArgumentException e) { valid=false; }
                }
                if (!valid) peers.remove(d);
                if (response) owner.sendResponse(d,req,valid?GATT_SUCCESS:GATT_FAILURE,0,null);
                if (valid && command!=null) gateway.receiveBle(command,json -> post(() -> {
                    if (peers.get(d)!=frames || !BleGatewayPolicy.notifyTarget(true,d.getBondState()==BluetoothDevice.BOND_BONDED)) return;
                    try {
                        var obj = new org.json.JSONObject(json);
                        String id = obj.optString("requestId", obj.optString("id"));
                        BleFrames.trace(id, "notify_queue");
                        frames.enqueue(json, id);
                        send(d,frames);
                    } catch (org.json.JSONException ignored) { /* invalid local frame */ }
                }));
            });
        }
        @Override public void onNotificationSent(BluetoothDevice d,int status) {
            post(() -> {
                BleFrames f=peers.get(d);
                if (f==null) return;
                BleFrames.trace(f.sentId, status==GATT_SUCCESS ? "notify_done" : "notify_failed");
                if (status!=GATT_SUCCESS) { peers.remove(d); return; }
                f.sending=false; send(d,f);
            });
        }
        @SuppressWarnings("deprecation") void send(BluetoothDevice d,BleFrames f) {
            if (peers.get(d)!=f) return;
            if (!BleGatewayPolicy.notifyTarget(true,d.getBondState()==BluetoothDevice.BOND_BONDED)) { peers.remove(d); return; }
            if (f.sending || f.queue.isEmpty()) return;
            byte[] bytes=f.nextChunk();
            if (Build.VERSION.SDK_INT>=33) f.sending=owner.notifyCharacteristicChanged(d,pipe,false,bytes)==BluetoothStatusCodes.SUCCESS;
            else { pipe.setValue(bytes); f.sending=owner.notifyCharacteristicChanged(d,pipe,false); }
            if (!f.sending) { BleFrames.trace(f.sentId, "notify_rejected"); peers.remove(d); }
        }
    }
}
