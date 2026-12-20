package com.example.multicamcontroller;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertisingSet;
import android.bluetooth.le.AdvertisingSetCallback;
import android.bluetooth.le.AdvertisingSetParameters;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanRecord;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelUuid;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final String PREFS = "paired_cameras";
    private static final String DIAG_TAG = "MultiCamBLE";
    private final ExecutorService diagnosticWriter = Executors.newSingleThreadExecutor();
    // Encoded little-endian as the two bytes 'W' and 'K' in the DJI raw AD structure.
    private static final int DJI_WAKE_MANUFACTURER_ID = 0x4B57;
    private static final ParcelUuid DJI_SERVICE_UUID = ParcelUuid.fromString("0000fff0-0000-1000-8000-00805f9b34fb");
    private final Map<String, CameraCandidate> discovered = new LinkedHashMap<>();
    private LinearLayout content;
    private LinearLayout savedContainer;
    private LinearLayout resultsContainer;
    private TextView resultSummary;
    private TextView status;
    private Runnable scanTimeout;
    private Runnable wakeTimeout;
    private Runnable wakeFollowup;
    private BluetoothLeAdvertiser wakeAdvertiser;
    private AdvertisingSet wakeAdvertisingSet;
    private AdvertisingSetCallback wakeAdvertisingCallback;
    private String originalBluetoothName;
    private String pendingWakeAddress;
    private boolean wakeSawSleepMode;
    private boolean sleepTestPending;
    private int lastCameraPowerMode = -1;
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private CameraLinkClient activeLink;
    private String linkingAddress;
    private String linkingName;
    private ActivityResultLauncher<String[]> permissionRequest;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        permissionRequest = registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
            if (hasBlePermissions()) startScan();
            else setStatus("Permesso Bluetooth negato. Abilitalo nelle impostazioni dell'app.");
        });
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        BluetoothManager manager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = manager == null ? null : manager.getAdapter();
        buildUi();
    }

    private void buildUi() {
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        content.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("Collegamento Actioncam");
        title.setTextSize(24);
        content.addView(title);
        TextView note = new TextView(this);
        note.setText("Accendi la Actioncam e premi Avvia link. L'app apre il collegamento BLE DJI; la camera mostra una richiesta di autorizzazione da confermare sul display. Non serve una modalità di pairing avviata manualmente.");
        note.setTextSize(15);
        content.addView(note);
        status = new TextView(this);
        status.setText("Pronto");
        status.setPadding(0, dp(12), 0, dp(8));
        content.addView(status);
        Button scan = new Button(this);
        scan.setText("1. Cerca Actioncam");
        scan.setOnClickListener(v -> requestPermissionsAndScan());
        content.addView(scan);
        Button wakeAll = new Button(this);
        wakeAll.setText("Wake BLE: prova da standby");
        wakeAll.setOnClickListener(v -> attemptWakeForSavedCameras());
        content.addView(wakeAll);
        Button sleepTest = new Button(this);
        sleepTest.setText("Sleep DJI: test con GATT attivo");
        sleepTest.setOnClickListener(v -> requestSleepTest());
        content.addView(sleepTest);
        TextView paired = new TextView(this);
        paired.setText("Camere collegate");
        paired.setTextSize(18);
        paired.setPadding(0, dp(18), 0, dp(4));
        content.addView(paired);
        savedContainer = new LinearLayout(this);
        savedContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(savedContainer);
        TextView foundHeader = new TextView(this);
        foundHeader.setText("Actioncam DJI trovate");
        foundHeader.setTextSize(18);
        foundHeader.setPadding(0, dp(18), 0, dp(4));
        content.addView(foundHeader);
        resultSummary = new TextView(this);
        resultSummary.setText("Avvia una ricerca per trovare le camere vicine.");
        content.addView(resultSummary);
        resultsContainer = new LinearLayout(this);
        resultsContainer.setOrientation(LinearLayout.VERTICAL);
        content.addView(resultsContainer);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content);
        setContentView(scroll);
        renderRows();
    }

    private void requestPermissionsAndScan() {
        if (adapter == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            setStatus("Questo dispositivo non supporta BLE.");
            return;
        }
        if (!adapter.isEnabled()) {
            setStatus("Attiva il Bluetooth e riprova.");
            return;
        }
        if (!hasBlePermissions()) {
            if (Build.VERSION.SDK_INT >= 31) {
                permissionRequest.launch(new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE});
            } else {
                permissionRequest.launch(new String[]{Manifest.permission.ACCESS_FINE_LOCATION});
            }
            return;
        }
        startScan();
    }

    private boolean hasBlePermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void startScan() {
        try {
            stopScan(null);
            scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) { setStatus("Scanner BLE non disponibile."); return; }
            discovered.clear();
            renderRows();
            setStatus("Ricerca BLE in corso. Tieni la Actioncam accesa e vicina al telefono.");
            resultSummary.setText("Ricerca delle Actioncam DJI…");
            scanCallback = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    ScanRecord record = result.getScanRecord();
                    BluetoothDevice device = result.getDevice();
                    String name = getCameraName(device, record);
                    boolean djiAdvertisement = isDjiCameraAdvertisement(record);
                    boolean actionName = isActionCameraName(name);
                    String address = device.getAddress();
                    logScanResult(type, result, name, djiAdvertisement, actionName);
                    if (!djiAdvertisement && !actionName) return;
                    String key = cameraKey(name, address);
                    logDiagnostic("CANDIDATE name=\"" + safe(name) + "\" address=" + address + " key=" + key);
                    runOnUiThread(() -> {
                        boolean isNewCamera = !discovered.containsKey(key);
                        discovered.put(key, new CameraCandidate(device, name, address));
                        resultSummary.setText(discovered.size() + (discovered.size() == 1
                                ? " Actioncam DJI rilevata."
                                : " Actioncam DJI rilevate."));
                        if (isNewCamera) renderRows();
                    });
                }
                @Override public void onScanFailed(int error) {
                    logDiagnostic("SCAN_FAILED error=" + error);
                    runOnUiThread(() -> {
                        cancelScanTimeout();
                        setStatus("Scansione BLE non riuscita (codice " + error + ").");
                        resultSummary.setText("Controlla Bluetooth e permesso Dispositivi nelle vicinanze.");
                    });
                }
            };
            logDiagnostic("SCAN_STARTED durationMs=15000 filter=none appFilter=service:FFF0|manufacturer-marker|action-name");
            scanner.startScan(scanCallback);
            scanTimeout = () -> {
                stopScan(null);
                logDiagnostic("SCAN_FINISHED candidateCount=" + discovered.size());
                int count = discovered.size();
                if (count == 0) {
                    setStatus("Ricerca terminata. Nessuna Actioncam DJI rilevata.");
                    resultSummary.setText("Sulla camera controlla Impostazioni > Connessione wireless, poi riprova.");
                } else {
                    setStatus("Ricerca terminata. Seleziona una Actioncam per avviare il link.");
                    resultSummary.setText(count + (count == 1
                            ? " Actioncam DJI compatibile trovata."
                            : " Actioncam DJI compatibili trovate."));
                }
            };
            content.postDelayed(scanTimeout, 15000);
        } catch (SecurityException e) { setStatus("Permesso Bluetooth mancante."); }
    }

    private void logScanResult(int callbackType, ScanResult result, String resolvedName,
                               boolean djiAdvertisement, boolean actionName) {
        ScanRecord record = result.getScanRecord();
        BluetoothDevice device = result.getDevice();
        String advertisedName = record == null ? null : record.getDeviceName();
        StringBuilder manufacturer = new StringBuilder();
        if (record != null) {
            android.util.SparseArray<byte[]> data = record.getManufacturerSpecificData();
            if (data != null) {
                for (int i = 0; i < data.size(); i++) {
                    if (manufacturer.length() > 0) manufacturer.append(',');
                    manufacturer.append(String.format(Locale.US, "0x%04X:", data.keyAt(i)))
                            .append(hex(data.valueAt(i), 0, data.valueAt(i).length));
                }
            }
        }
        String services = record == null || record.getServiceUuids() == null ? "" : record.getServiceUuids().toString();
        StringBuilder serviceData = new StringBuilder();
        if (record != null && record.getServiceData() != null) {
            for (Map.Entry<ParcelUuid, byte[]> entry : record.getServiceData().entrySet()) {
                if (serviceData.length() > 0) serviceData.append(',');
                serviceData.append(entry.getKey()).append(':').append(hex(entry.getValue(), 0, entry.getValue().length));
            }
        }
        String raw = record == null || record.getBytes() == null ? "" : hex(record.getBytes(), 0, record.getBytes().length);
        logDiagnostic("SCAN_RESULT callbackType=" + callbackType
                + " address=" + device.getAddress()
                + " advertisedName=\"" + safe(advertisedName) + "\""
                + " resolvedName=\"" + safe(resolvedName) + "\""
                + " rssi=" + result.getRssi()
                + " txPower=" + result.getTxPower()
                + " connectable=" + result.isConnectable()
                + " services=" + safe(services)
                + " manufacturer={" + manufacturer + "}"
                + " serviceData={" + serviceData + "}"
                + " raw=" + raw
                + " djiAdvertisement=" + djiAdvertisement
                + " actionName=" + actionName);
    }

    private void logDiagnostic(String message) {
        String line = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(new Date())
                + " elapsedMs=" + android.os.SystemClock.elapsedRealtime() + " " + message;
        Log.i(DIAG_TAG, line);
        diagnosticWriter.execute(() -> {
            File directory = getExternalFilesDir(null);
            if (directory == null) return;
            File file = new File(directory, "ble-diagnostics.log");
            try (FileWriter writer = new FileWriter(file, true)) {
                writer.write(line);
                writer.write(System.lineSeparator());
            } catch (IOException error) {
                Log.e(DIAG_TAG, "Cannot append diagnostics file " + file, error);
            }
        });
    }

    private String safe(String value) {
        return value == null ? "" : value.replace("\n", " ").replace("\r", " ").replace("\"", "'");
    }

    private String hex(byte[] value, int offset, int length) {
        if (value == null) return "";
        StringBuilder result = new StringBuilder(length * 2);
        for (int i = offset; i < offset + length && i < value.length; i++) {
            result.append(String.format(Locale.US, "%02X", value[i] & 0xFF));
        }
        return result.toString();
    }

    private boolean isDjiCameraAdvertisement(ScanRecord record) {
        if (record == null) return false;
        if (record.getServiceUuids() != null && record.getServiceUuids().contains(DJI_SERVICE_UUID)) return true;
        android.util.SparseArray<byte[]> manufacturerData = record.getManufacturerSpecificData();
        if (manufacturerData == null) return false;
        for (int i = 0; i < manufacturerData.size(); i++) {
            byte[] data = manufacturerData.valueAt(i);
            if (hasDjiCameraMarker(data, 0) || hasDjiCameraMarker(data, 2)) return true;
        }
        return false;
    }

    private boolean hasDjiCameraMarker(byte[] data, int offset) {
        return data != null && data.length >= offset + 5
                && (data[offset] & 0xFF) == 0xAA
                && (data[offset + 1] & 0xFF) == 0x08
                && (data[offset + 4] & 0xFF) == 0xFA;
    }

    @android.annotation.SuppressLint("MissingPermission")
    private String getCameraName(BluetoothDevice device, ScanRecord record) {
        String advertisedName = record == null ? null : record.getDeviceName();
        if (isActionCameraName(advertisedName)) return advertisedName.trim();
        String name = null;
        try { name = device.getName(); } catch (SecurityException ignored) { }
        if (isActionCameraName(name)) return name.trim();
        if (name == null || name.trim().isEmpty()) name = advertisedName;
        return name == null || name.trim().isEmpty() ? "Actioncam DJI" : name.trim();
    }

    private boolean isActionCameraName(String name) {
        if (name == null) return false;
        String normalized = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return normalized.startsWith("osmoaction")
                || normalized.startsWith("djiosmoaction")
                || normalized.contains("action4")
                || normalized.contains("action5");
    }

    private String cameraKey(String name, String address) {
        String normalized = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return normalized.startsWith("osmoaction") ? "name:" + normalized : "address:" + address;
    }

    private static final class CameraCandidate {
        final BluetoothDevice device;
        final String name;
        final String address;
        CameraCandidate(BluetoothDevice device, String name, String address) {
            this.device = device;
            this.name = name;
            this.address = address;
        }
    }

    private void cancelScanTimeout() {
        if (scanTimeout != null && content != null) content.removeCallbacks(scanTimeout);
        scanTimeout = null;
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void stopScan(String message) {
        cancelScanTimeout();
        logDiagnostic("SCAN_STOP requested=" + (message == null ? "timeout-or-restart" : safe(message)));
        try { if (scanner != null && scanCallback != null) scanner.stopScan(scanCallback); }
        catch (SecurityException ignored) { }
        if (message != null) setStatus(message);
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void renderRows() {
        if (savedContainer == null || resultsContainer == null) return;
        savedContainer.removeAllViews();
        resultsContainer.removeAllViews();
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String address = entry.getKey();
            String name = String.valueOf(entry.getValue());
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView label = new TextView(this);
            label.setText(name + "\\n" + address);
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            Button connect = new Button(this);
            connect.setText("CONNETTI");
            connect.setOnClickListener(v -> {
                try { beginLink(adapter.getRemoteDevice(address), name, address); }
                catch (IllegalArgumentException e) { setStatus("Indirizzo camera non valido."); }
            });
            row.addView(connect);
            Button wake = new Button(this);
            wake.setText("Wake da standby");
            wake.setOnClickListener(v -> attemptWake(address));
            row.addView(wake);
            Button remove = new Button(this);
            remove.setText("Rimuovi");
            remove.setOnClickListener(v -> { prefs.edit().remove(address).apply(); renderRows(); });
            row.addView(remove);
            savedContainer.addView(row);
        }
        for (CameraCandidate camera : discovered.values()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView label = new TextView(this);
            label.setText(camera.name + "\\n" + camera.address);
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            Button pair = new Button(this);
            boolean alreadyPaired = prefs.contains(camera.address);
            pair.setText(alreadyPaired ? "CONNETTI" : "ASSOCIA");
            pair.setOnClickListener(v -> beginLink(camera.device, camera.name, camera.address));
            row.addView(pair);
            resultsContainer.addView(row);
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void beginLink(BluetoothDevice device, String name, String address) {
        if (!hasBlePermissions()) {
            setStatus("Concedi i permessi Bluetooth e avvia di nuovo il link.");
            requestPermissionsAndScan();
            return;
        }
        boolean alreadyPaired = getSharedPreferences(PREFS, MODE_PRIVATE).contains(address);
        logDiagnostic("LINK_SELECTED name=" + safe(name) + " address=" + address
                + " mode=" + (alreadyPaired ? "reconnect" : "first_pairing"));
        stopScan("Apro il link DJI…");
        if (activeLink != null) activeLink.close();
        linkingAddress = address;
        linkingName = name;
        activeLink = new CameraLinkClient(this, new CameraLinkClient.Listener() {
            @Override public void onStatus(String message) {
                runOnUiThread(() -> setStatus(message));
            }
            @Override public void onLinked() {
                runOnUiThread(() -> {
                    if (linkingAddress != null && linkingName != null) {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(linkingAddress, linkingName).apply();
                        renderRows();
                        setStatus("Link DJI completato con " + linkingName + ".");
                    }
                });
            }
            @Override public void onPowerMode(int mode) {
                lastCameraPowerMode = mode;
                onCameraPowerMode(mode);
            }
        }, alreadyPaired);
        activeLink.connect(device);
    }

    private void requestSleepTest() {
        if (activeLink == null) {
            setStatus("Prima premi CONNETTI e attendi il completamento del link DJI.");
            return;
        }
        logDiagnostic("SLEEP_TEST_REQUEST target=" + linkingAddress);
        sleepTestPending = activeLink.requestSleep();
    }

    private final java.util.ArrayList<String> wakeQueue = new java.util.ArrayList<>();
    private int wakeQueueIndex;

    private void attemptWakeForSavedCameras() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.getAll().isEmpty()) { setStatus("Nessuna camera associata."); return; }
        wakeQueue.clear();
        for (String address : prefs.getAll().keySet()) wakeQueue.add(address);
        wakeQueueIndex = 0;
        sendNextWakeAdvertisement();
    }

    private void attemptWake(String address) {
        wakeQueue.clear();
        wakeQueue.add(address);
        wakeQueueIndex = 0;
        sendNextWakeAdvertisement();
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void sendNextWakeAdvertisement() {
        if (wakeQueueIndex >= wakeQueue.size()) {
            wakeQueue.clear();
            return;
        }
        if (!hasBlePermissions()) { requestPermissionsAndScan(); return; }
        if (adapter == null || !adapter.isEnabled()) {
            setStatus("Attiva il Bluetooth prima di inviare il wake.");
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            setStatus("La sequenza Telesin richiede Android 8 o successivo.");
            scheduleNextWake();
            return;
        }

        String address = wakeQueue.get(wakeQueueIndex++);
        logDiagnostic("WAKE_TARGET address=" + address + " queueIndex=" + wakeQueueIndex + "/" + wakeQueue.size() + " previousPowerMode=" + lastCameraPowerMode);
        try {
            wakeAdvertiser = adapter.getBluetoothLeAdvertiser();
            if (wakeAdvertiser == null || !adapter.isMultipleAdvertisementSupported()) {
                setStatus("Il telefono non supporta BLE advertising.");
                return;
            }

            byte[] mac = parseAddress(address);
            byte[] manufacturerData = new byte[7];
            manufacturerData[0] = 0x50;
            for (int i = 0; i < 6; i++) manufacturerData[i + 1] = mac[5 - i];

            if (originalBluetoothName == null) originalBluetoothName = adapter.getName();
            boolean nameSet = adapter.setName("TELESIN_RC2");
            logDiagnostic("WAKE_T13_NAME set=" + nameSet + " previous=" + safe(originalBluetoothName));

            AdvertiseData wakeData = new AdvertiseData.Builder()
                    .addManufacturerData(DJI_WAKE_MANUFACTURER_ID, manufacturerData)
                    .setIncludeDeviceName(true)
                    .setIncludeTxPowerLevel(true)
                    .build();
            AdvertiseData followupData = new AdvertiseData.Builder()
                    .addServiceUuid(new ParcelUuid(java.util.UUID.fromString("0000feff-0000-1000-8000-00805f9b34fb")))
                    .setIncludeDeviceName(true)
                    .setIncludeTxPowerLevel(true)
                    .build();

            AdvertisingSetParameters.Builder parameterBuilder = new AdvertisingSetParameters.Builder()
                    .setLegacyMode(true)
                    .setConnectable(true)
                    .setScannable(true)
                    .setInterval(320) // 320 x 0.625 ms = 200 ms, as observed from the Telesin.
                    .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH);
            if (Build.VERSION.SDK_INT >= 34) parameterBuilder.setDiscoverable(true);
            AdvertisingSetParameters parameters = parameterBuilder.build();

            logDiagnostic("WAKE_T13_SEQUENCE_REQUEST target=" + address
                    + " wkp=0AFF574B50" + hex(manufacturerData, 1, 6)
                    + " intervalMs=200 wkpWindowMs=600 followupUuid=FEFF totalMs=2000"
                    + " name=TELESIN_RC2 txPowerIncluded=true ownAddressType=ANDROID_DEFAULT");
            pendingWakeAddress = address;
            wakeSawSleepMode = lastCameraPowerMode == 3;
            wakeAdvertisingCallback = new AdvertisingSetCallback() {
                @Override public void onAdvertisingSetStarted(AdvertisingSet set, int txPower, int status) {
                    if (status != ADVERTISE_SUCCESS) {
                        logDiagnostic("WAKE_T13_START_FAILED target=" + address + " status=" + status);
                        runOnUiThread(() -> {
                            stopWakeAdvertisement();
                            setStatus("Avvio advertising stile Telesin fallito (codice " + status + ").");
                            scheduleNextWake();
                        });
                        return;
                    }
                    wakeAdvertisingSet = set;
                    logDiagnostic("WAKE_T13_STARTED target=" + address + " actualTxPower=" + txPower);
                    runOnUiThread(() -> setStatus("Sequenza Telesin: WKP per 3 intervalli, poi annuncio FEFF."));

                    wakeFollowup = () -> {
                        if (wakeAdvertisingSet != set) return;
                        try {
                            logDiagnostic("WAKE_T13_FOLLOWUP_REQUEST target=" + address + " uuid=FEFF");
                            set.setAdvertisingData(followupData);
                        } catch (SecurityException error) {
                            logDiagnostic("WAKE_T13_FOLLOWUP_FAILED target=" + address + " reason=" + safe(error.getMessage()));
                        }
                    };
                    content.postDelayed(wakeFollowup, 600);
                    wakeTimeout = () -> {
                        stopWakeAdvertisement();
                        logDiagnostic("WAKE_T13_STOPPED target=" + address + " linkedTarget=" + (activeLink != null && address.equals(linkingAddress)));
                        if (activeLink != null && address.equals(linkingAddress)) {
                            content.postDelayed(() -> {
                                if (address.equals(pendingWakeAddress)) {
                                    setStatus(wakeSawSleepMode
                                            ? "Sequenza Telesin inviata, nessuna conferma di risveglio."
                                            : "Sequenza inviata; non avevo uno stato standby da verificare.");
                                    scheduleNextWake();
                                }
                            }, 5000);
                        } else {
                            setStatus("Sequenza Telesin inviata. Controlla se la camera si è risvegliata.");
                            scheduleNextWake();
                        }
                    };
                    content.postDelayed(wakeTimeout, 2000);
                }

                @Override public void onAdvertisingDataSet(AdvertisingSet set, int status) {
                    logDiagnostic("WAKE_T13_FOLLOWUP_SET target=" + address + " status=" + status);
                }
            };
            wakeAdvertiser.startAdvertisingSet(parameters, wakeData, null, null, null, 0, 0, wakeAdvertisingCallback);
        } catch (IllegalArgumentException | SecurityException error) {
            logDiagnostic("WAKE_T13_REQUEST_FAILED target=" + address + " reason=" + safe(error.getMessage()));
            stopWakeAdvertisement();
            setStatus("Impossibile inviare la sequenza Telesin: " + error.getMessage());
            scheduleNextWake();
        }
    }

    private byte[] parseAddress(String address) {
        String[] parts = address.split(":");
        if (parts.length != 6) throw new IllegalArgumentException("Indirizzo BLE non valido");
        byte[] bytes = new byte[6];
        for (int i = 0; i < parts.length; i++) bytes[i] = (byte) Integer.parseInt(parts[i], 16);
        return bytes;
    }

    @android.annotation.SuppressLint("MissingPermission")
    private void stopWakeAdvertisement() {
        if (wakeTimeout != null && content != null) content.removeCallbacks(wakeTimeout);
        if (wakeFollowup != null && content != null) content.removeCallbacks(wakeFollowup);
        wakeTimeout = null;
        wakeFollowup = null;
        if (wakeAdvertiser != null && wakeAdvertisingCallback != null) {
            try { wakeAdvertiser.stopAdvertisingSet(wakeAdvertisingCallback); }
            catch (SecurityException ignored) { }
        }
        wakeAdvertiser = null;
        wakeAdvertisingSet = null;
        wakeAdvertisingCallback = null;
        if (adapter != null && originalBluetoothName != null) {
            String restoreName = originalBluetoothName;
            originalBluetoothName = null;
            if (!restoreName.equals(adapter.getName())) {
                boolean restored = adapter.setName(restoreName);
                logDiagnostic("WAKE_T13_NAME_RESTORED success=" + restored + " name=" + safe(restoreName));
            }
        }
    }

    private void scheduleNextWake() {
        pendingWakeAddress = null;
        if (wakeQueueIndex < wakeQueue.size()) {
            content.postDelayed(this::sendNextWakeAdvertisement, 250);
        } else {
            wakeQueue.clear();
        }
    }

    private void onCameraPowerMode(int mode) {
        if (sleepTestPending && mode == 3) {
            sleepTestPending = false;
            logDiagnostic("SLEEP_TEST_CONFIRMED powerMode=3 gattActive=true target=" + linkingAddress);
            setStatus("Camera in sleep (power_mode=03). Ora premi Wake: il test mantiene GATT aperto.");
        }
        if (pendingWakeAddress == null || !pendingWakeAddress.equals(linkingAddress)) return;
        if (mode == 3) {
            wakeSawSleepMode = true;
            setStatus("Actioncam in standby; annuncio wake in corso.");
        } else if (mode == 0 && wakeSawSleepMode) {
            stopWakeAdvertisement();
            setStatus("Risveglio confermato dalla Actioncam.");
            scheduleNextWake();
        }
    }

    private void setStatus(String message) { if (status != null) status.setText(message); }
    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    @Override protected void onDestroy() {
        stopScan(null);
        stopWakeAdvertisement();
        if (activeLink != null) activeLink.close();
        super.onDestroy();
    }
}
