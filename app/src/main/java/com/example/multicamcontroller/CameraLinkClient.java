package com.example.multicamcontroller;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.util.UUID;

final class CameraLinkClient {
    interface Listener {
        void onStatus(String message);
        void onLinked();
        void onPowerMode(int mode);
    }

    private static final UUID DJI_SERVICE = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb");
    private static final UUID NOTIFY_UUID = UUID.fromString("0000fff4-0000-1000-8000-00805f9b34fb");
    private static final UUID WRITE_UUID = UUID.fromString("0000fff5-0000-1000-8000-00805f9b34fb");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context context;
    private final Listener listener;
    private final boolean alreadyPaired;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ByteArrayOutputStream incoming = new ByteArrayOutputStream();
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeCharacteristic;
    private int sequence = 1;
    private int mtuPayload = 20;
    private boolean linked;
    private boolean authorizationAccepted;
    private boolean notifiedLinked;
    private long nextWriteAtMillis;

    CameraLinkClient(Context context, Listener listener, boolean alreadyPaired) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.alreadyPaired = alreadyPaired;
    }

    @SuppressLint("MissingPermission")
    void connect(BluetoothDevice device) {
        listener.onStatus("Connessione GATT alla camera…");
        if (Build.VERSION.SDK_INT >= 23) {
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE);
        } else {
            gatt = device.connectGatt(context, false, callback);
        }
    }

    boolean requestSleep() {
        if (!linked || gatt == null || writeCharacteristic == null) {
            postStatus("Collega prima la Actioncam: il test Sleep richiede una sessione DJI attiva.");
            return false;
        }
        postStatus("Invio comando Sleep DJI sulla connessione GATT attiva…");
        send(DjiRProtocol.sleep(nextSequence()));
        return true;
    }

    @SuppressLint("MissingPermission")
    void close() {
        if (gatt != null) {
            gatt.disconnect();
            gatt.close();
            gatt = null;
        }
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        @Override public void onConnectionStateChange(BluetoothGatt currentGatt, int status, int newState) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                postStatus("Errore connessione BLE (codice " + status + ").");
                close();
                return;
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                postStatus("Camera collegata via BLE; ricerca servizio DJI…");
                currentGatt.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                postStatus(linked ? "Link DJI interrotto." : "Camera disconnessa prima del completamento del link.");
                linked = false;
                currentGatt.close();
            }
        }

        @Override public void onMtuChanged(BluetoothGatt currentGatt, int mtu, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtuPayload = Math.max(20, mtu - 3);
            enableNotifications(currentGatt);
        }

        @SuppressLint("MissingPermission")
        @Override public void onServicesDiscovered(BluetoothGatt currentGatt, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) { postStatus("Ricerca servizi BLE fallita."); return; }
            BluetoothGattService service = currentGatt.getService(DJI_SERVICE);
            if (service == null) { postStatus("Servizio DJI FFF0 assente. Verifica che la Actioncam sia accesa."); close(); return; }
            BluetoothGattCharacteristic notify = service.getCharacteristic(NOTIFY_UUID);
            writeCharacteristic = service.getCharacteristic(WRITE_UUID);
            if (notify == null || writeCharacteristic == null) {
                postStatus("Caratteristiche DJI FFF4/FFF5 non trovate.");
                close();
                return;
            }
            if (!currentGatt.requestMtu(247)) enableNotifications(currentGatt);
        }

        @Override public void onDescriptorWrite(BluetoothGatt currentGatt, BluetoothGattDescriptor descriptor, int status) {
            if (!CCCD.equals(descriptor.getUuid())) return;
            if (status != BluetoothGatt.GATT_SUCCESS) { postStatus("Attivazione notifiche FFF4 fallita."); return; }
            postStatus(alreadyPaired
                    ? "Notifiche attive. Riconnessione DJI a una camera già associata…"
                    : "Notifiche attive. Invio richiesta di primo collegamento DJI…");
            String identityHex = context.getSharedPreferences("dji_link", Context.MODE_PRIVATE).getString("identity", "");
            if (identityHex.length() != 12) {
                byte[] generated = new byte[6];
                new java.security.SecureRandom().nextBytes(generated);
                StringBuilder hex = new StringBuilder();
                for (byte value : generated) hex.append(String.format(java.util.Locale.US, "%02x", value & 0xFF));
                identityHex = hex.toString();
                context.getSharedPreferences("dji_link", Context.MODE_PRIVATE).edit().putString("identity", identityHex).apply();
            }
            byte[] identity = new byte[6];
            for (int i = 0; i < 6; i++) identity[i] = (byte) Integer.parseInt(identityHex.substring(i * 2, i * 2 + 2), 16);
            int code = new java.security.SecureRandom().nextInt(10000);
            int verifyMode = alreadyPaired ? 0 : 1;
            if (alreadyPaired) {
                postStatus("Richiesta di riconnessione inviata senza richiedere un nuovo codice di associazione.");
            } else {
                postStatus("Richiesta inviata. Approva il collegamento sul display della Actioncam (codice remoto " + String.format(java.util.Locale.US, "%04d", code) + ").");
            }
            send(DjiRProtocol.connectionRequest(identity, verifyMode, code, nextSequence()));
        }

        @Override public void onCharacteristicChanged(BluetoothGatt currentGatt, BluetoothGattCharacteristic characteristic) {
            if (NOTIFY_UUID.equals(characteristic.getUuid())) processNotification(characteristic.getValue());
        }

        @Override public void onCharacteristicChanged(BluetoothGatt currentGatt, BluetoothGattCharacteristic characteristic, byte[] value) {
            if (NOTIFY_UUID.equals(characteristic.getUuid())) processNotification(value);
        }

        @Override public void onCharacteristicWrite(BluetoothGatt currentGatt, BluetoothGattCharacteristic characteristic, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) postStatus("Scrittura comando BLE fallita (codice " + status + ").");
        }
    };

    @SuppressLint("MissingPermission")
    private void enableNotifications(BluetoothGatt currentGatt) {
        BluetoothGattService service = currentGatt.getService(DJI_SERVICE);
        if (service == null) return;
        BluetoothGattCharacteristic notify = service.getCharacteristic(NOTIFY_UUID);
        if (notify == null || !currentGatt.setCharacteristicNotification(notify, true)) {
            postStatus("Impossibile abilitare le notifiche FFF4.");
            return;
        }
        BluetoothGattDescriptor descriptor = notify.getDescriptor(CCCD);
        if (descriptor == null) { postStatus("Descriptor notifiche FFF4 assente."); return; }
        if (Build.VERSION.SDK_INT >= 33) {
            currentGatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        } else {
            descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            currentGatt.writeDescriptor(descriptor);
        }
    }

    private void processNotification(byte[] value) {
        if (value == null || value.length == 0) return;
        for (byte[] frame : DjiRProtocol.appendAndExtract(incoming, value)) {
            int[] request = DjiRProtocol.connectionRequestInfo(frame);
            if (request != null) {
                if (request[1] != 0) {
                    postStatus(alreadyPaired
                            ? "La camera ha rifiutato la riconnessione. Se ha perso l’associazione, rimuovila dall’app e ripeti il primo collegamento."
                            : "La camera ha rifiutato il link. Riprova e conferma il popup sulla Actioncam.");
                    close();
                    return;
                }
                postStatus("Consenso ricevuto dalla Actioncam. Attendo il primo stato camera…");
                authorizationAccepted = true;
                send(DjiRProtocol.connectionResponse(frame, 0));
                send(DjiRProtocol.statusSubscription(nextSequence()));
            } else if (DjiRProtocol.isStatusPush(frame)) {
                if (authorizationAccepted && !notifiedLinked) {
                    linked = true;
                    notifiedLinked = true;
                    handler.post(listener::onLinked);
                }
                if (frame.length > 42) {
                    int powerMode = frame[42] & 0xFF;
                    handler.post(() -> listener.onPowerMode(powerMode));
                }
            }
        }
    }

    private void send(byte[] frame) {
        if (gatt == null || writeCharacteristic == null) return;
        writeCharacteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        long now = SystemClock.uptimeMillis();
        long firstWriteAt = Math.max(now, nextWriteAtMillis);
        int partIndex = 0;
        for (int offset = 0; offset < frame.length; offset += mtuPayload) {
            int end = Math.min(frame.length, offset + mtuPayload);
            byte[] part = new byte[end - offset];
            System.arraycopy(frame, offset, part, 0, part.length);
            handler.postAtTime(() -> writePart(part), firstWriteAt + partIndex * 35L);
            partIndex++;
        }
        nextWriteAtMillis = firstWriteAt + partIndex * 35L;
    }

    @SuppressLint("MissingPermission")
    private void writePart(byte[] value) {
        if (gatt == null || writeCharacteristic == null) return;
        if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeCharacteristic(writeCharacteristic, value, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        } else {
            writeCharacteristic.setValue(value);
            gatt.writeCharacteristic(writeCharacteristic);
        }
    }

    private int nextSequence() { return sequence++ & 0xFFFF; }
    private void postStatus(String message) { handler.post(() -> listener.onStatus(message)); }
}
