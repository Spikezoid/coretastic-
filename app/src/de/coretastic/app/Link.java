package de.coretastic.app;

import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.UUID;

/** Bluetooth-Verbindung zum Heltec. Alle Rueckmeldungen kommen im Haupt-Thread an. */
@SuppressWarnings({"deprecation", "MissingPermission"})
final class Link {
    interface Listener { void onState(String s, boolean connected); void onFrame(byte[] d); }
    static final UUID SVC = UUID.fromString("c07e7a57-1c00-4b1e-9e5d-c0de00000001");
    static final UUID TX = UUID.fromString("c07e7a57-1c00-4b1e-9e5d-c0de00000002");
    static final UUID RX = UUID.fromString("c07e7a57-1c00-4b1e-9e5d-c0de00000003");
    static final UUID CCC = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context ctx; private final Listener l;
    private final Handler h = new Handler(Looper.getMainLooper());
    private BluetoothLeScanner scanner; private BluetoothGatt gatt; private BluetoothGattCharacteristic rx;
    private Proto.Joiner join = new Proto.Joiner();
    private final ArrayDeque<byte[]> out = new ArrayDeque<byte[]>(); private boolean busy, ready, want, discovering, up; private BroadcastReceiver bondRec; private int fails, step;

    Link(Context c, Listener li) { ctx = c; l = li; }
    boolean active() { return want; }

    private BluetoothAdapter adapter() {
        BluetoothManager m = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        return m == null ? null : m.getAdapter();
    }

    void start() {
        BluetoothAdapter a = adapter();
        if (a == null || !a.isEnabled()) { l.onState("Bitte Bluetooth einschalten", false); return; }
        want = true; fails = 0; step = 0; scan(a);
    }

    private void scan(BluetoothAdapter a) {
        scanner = a.getBluetoothLeScanner();
        if (scanner == null) { want = false; l.onState("Bluetooth ist nicht bereit", false); return; }
        l.onState("Suche Heltec …", false);
        ScanFilter f = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SVC)).build();
        ScanSettings s = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        scanner.startScan(Collections.singletonList(f), s, scanCb);
        h.postDelayed(scanEnd, 15000);
    }

    private final Runnable scanEnd = new Runnable() { public void run() {
        stopScan(); want = false; l.onState("Kein Heltec gefunden. Ist die Coretastic-Firmware drauf?", false);
    } };
    private void stopScan() {
        h.removeCallbacks(scanEnd);
        if (scanner != null) { try { scanner.stopScan(scanCb); } catch (Exception ignored) { } scanner = null; }
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @Override public void onScanResult(int t, final ScanResult r) { h.post(new Runnable() { public void run() {
            if (scanner == null || !want) return;
            stopScan(); connect(r.getDevice());
        } }); }
        @Override public void onScanFailed(final int e) { h.post(new Runnable() { public void run() {
            stopScan(); want = false; l.onState("Suche fehlgeschlagen (Fehler " + e + ")", false);
        } }); }
    };

    private void connect(BluetoothDevice d) {
        l.onState("Verbinde …", false);
        join = new Proto.Joiner(); out.clear(); busy = false; ready = false; discovering = false; up = false;
        gatt = d.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
        h.postDelayed(connEnd, 90000);                      // Zeit fuer die PIN-Eingabe
    }
    private final Runnable connEnd = new Runnable() { public void run() { if (!ready) { stop(); l.onState("Verbindung klappt nicht. Bitte noch einmal versuchen.", false); } } };

    void stop() {
        want = false; stopScan(); drop(); l.onState("Nicht verbunden", false);
    }
    private void drop() {
        h.removeCallbacks(connEnd); h.removeCallbacks(discover); ready = false; rx = null;
        if (bondRec != null) { try { ctx.unregisterReceiver(bondRec); } catch (Exception ignored) { } bondRec = null; }
        if (gatt != null) { try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) { } gatt = null; }
    }

    void send(String cmd) { send(cmd.getBytes(StandardCharsets.UTF_8)); }
    void send(byte[] d) { if (!ready) return; out.add(d); pump(); }
    boolean ready() { return ready; }

    /** Der Heltec verlangt eine Kopplung mit der PIN vom Display. */
    private void pair(final BluetoothGatt g) {
        final BluetoothDevice d = g.getDevice();
        if (d.getBondState() == BluetoothDevice.BOND_BONDED) { next(g); return; }
        l.onState("Bitte die PIN vom Heltec-Display eingeben", false);
        bondRec = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) {
            BluetoothDevice e = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (g != gatt || e == null || !e.equals(d)) return;
            int st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, 0), old = i.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, 0);
            if (st == BluetoothDevice.BOND_BONDED) next(g);
            else if (st == BluetoothDevice.BOND_NONE && old == BluetoothDevice.BOND_BONDING) { stop(); l.onState("Die Kopplung hat nicht geklappt. Stimmt die PIN?", false); }
        } };
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        if (android.os.Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(bondRec, f, Context.RECEIVER_EXPORTED); else ctx.registerReceiver(bondRec, f);
        d.createBond();
    }
    /** Android merkt sich Dienste und Kopplung der frueheren Firmware (gleiche Adresse). Erst neu einlesen, dann die alte Kopplung loesen. */
    private void stale(final BluetoothGatt g) {
        if (step == 0) {
            step = 1; l.onState("Lese den Heltec neu ein …", false);
            try { BluetoothGatt.class.getMethod("refresh").invoke(g); } catch (Exception ignored) { }
            h.postDelayed(new Runnable() { public void run() { if (g == gatt) g.discoverServices(); } }, 1000);
        } else if (!unbond(g.getDevice())) { stop(); l.onState(HELP, false); }
    }
    private static final String HELP = "Dein Handy hält noch an der alten Kopplung fest. Bitte in den Bluetooth-Einstellungen alle Einträge des Heltec entfernen (Meshtastic, MeshCore, Coretastic), Bluetooth aus- und einschalten und neu verbinden.";
    /** true = alte Kopplung geloest, es wird neu gesucht */
    private boolean unbond(BluetoothDevice d) {
        if (step >= 2 || d.getBondState() != BluetoothDevice.BOND_BONDED) return false;
        step = 2; boolean ok = false;
        try { ok = Boolean.TRUE.equals(BluetoothDevice.class.getMethod("removeBond").invoke(d)); } catch (Exception ignored) { }
        if (!ok) return false;
        drop(); fails = 0; l.onState("Alte Kopplung gelöst, verbinde neu …", false);
        h.postDelayed(new Runnable() { public void run() { BluetoothAdapter a = adapter(); if (want && gatt == null && scanner == null && a != null && a.isEnabled()) scan(a); } }, 2500);
        return true;
    }
    private void next(BluetoothGatt g) { if (up) return; up = true; if (!g.requestMtu(517)) discover.run(); else h.postDelayed(discover, 2500); }
    private void pump() {
        if (busy || out.isEmpty() || gatt == null || rx == null) return;
        rx.setValue(out.peek());
        rx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        if (gatt.writeCharacteristic(rx)) { out.poll(); busy = true; }
        else h.postDelayed(new Runnable() { public void run() { pump(); } }, 200);
    }

    private final Runnable discover = new Runnable() { public void run() {
        if (gatt != null && !discovering) { discovering = true; gatt.discoverServices(); }
    } };

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(final BluetoothGatt g, int st, final int now) { h.post(new Runnable() { public void run() {
            if (g != gatt) return;
            if (now == BluetoothProfile.STATE_CONNECTED) pair(g);
            else if (now == BluetoothProfile.STATE_DISCONNECTED) {
                boolean was = ready, bonded = g.getDevice().getBondState() == BluetoothDevice.BOND_BONDED;
                fails = was ? 0 : fails + 1; drop();
                if (want && bonded && fails >= 2 && unbond(g.getDevice())) return;
                if (want && fails >= 4) { want = false; l.onState(bonded ? HELP : "Verbindung klappt nicht. Bitte noch einmal versuchen.", false); return; }
                if (want) { l.onState("Verbindung verloren, suche neu …", false); h.postDelayed(new Runnable() { public void run() { BluetoothAdapter a = adapter(); if (want && gatt == null && scanner == null && a != null && a.isEnabled()) scan(a); } }, 1500); }
            }
        } }); }
        @Override public void onMtuChanged(final BluetoothGatt g, int mtu, int st) { h.post(new Runnable() { public void run() { if (g == gatt) { h.removeCallbacks(discover); discover.run(); } } }); }
        @Override public void onServicesDiscovered(final BluetoothGatt g, int st) { h.post(new Runnable() { public void run() {
            if (g != gatt) return;
            BluetoothGattService s = g.getService(SVC);
            BluetoothGattCharacteristic tx = s == null ? null : s.getCharacteristic(TX);
            rx = s == null ? null : s.getCharacteristic(RX);
            BluetoothGattDescriptor d = tx == null ? null : tx.getDescriptor(CCC);
            if (rx == null || d == null) { stale(g); return; }
            g.setCharacteristicNotification(tx, true);
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE); g.writeDescriptor(d);
        } }); }
        @Override public void onDescriptorWrite(final BluetoothGatt g, BluetoothGattDescriptor d, int st) { h.post(new Runnable() { public void run() {
            if (g != gatt) return;
            h.removeCallbacks(connEnd); ready = true;
            String n = g.getDevice().getName();
            l.onState("Verbunden mit " + (n == null ? "Heltec" : n), true);
            send("app " + Proto.PROTO); send("hist"); send("status");
        } }); }
        @Override public void onCharacteristicWrite(final BluetoothGatt g, BluetoothGattCharacteristic c, int st) { h.post(new Runnable() { public void run() { if (g == gatt) { busy = false; pump(); } } }); }
        @Override public void onCharacteristicChanged(final BluetoothGatt g, BluetoothGattCharacteristic c) {
            final byte[] v = c.getValue() == null ? null : c.getValue().clone();
            h.post(new Runnable() { public void run() { if (g != gatt) return; byte[] f = join.add(v); if (f != null && f.length > 0) l.onFrame(f); } });
        }
    };
}
