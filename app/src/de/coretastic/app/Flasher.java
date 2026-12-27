package de.coretastic.app;

import android.app.PendingIntent;
import android.content.*;
import android.hardware.usb.*;
import android.os.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

/** Ablauf in der App: Erlaubnis fuer USB holen, Firmware laden, aufspielen. */
final class Flasher {
    interface Listener { void onFlash(String text, int percent, boolean running, boolean ok); }
    static final String BASE = "https://spikezoid.github.io/coretastic-/", ACT = "de.coretastic.app.USB";
    private final Context x; private final Listener l; private final Handler h = new Handler(Looper.getMainLooper()); private boolean run; private BroadcastReceiver rec;
    Flasher(Context c, Listener li) { x = c; l = li; }
    boolean running() { return run; }

    void start() {
        if (run) return;
        final UsbManager m = (UsbManager) x.getSystemService(Context.USB_SERVICE);
        final UsbDevice d = m == null ? null : Usb.find(m);
        if (d == null) { say("Kein Heltec am USB-Anschluss gefunden. Nötig ist ein USB-Datenkabel, eventuell mit OTG-Adapter.", -1, false, false); return; }
        run = true;
        if (m.hasPermission(d)) { work(m, d); return; }
        say("Bitte den USB-Zugriff erlauben.", -1, true, false);
        unreg();
        rec = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) {
            unreg();
            if (m.hasPermission(d)) work(m, d); else { run = false; say("Ohne USB-Zugriff kann die App nichts aufspielen.", -1, false, false); }
        } };
        if (Build.VERSION.SDK_INT >= 33) x.registerReceiver(rec, new IntentFilter(ACT), Context.RECEIVER_NOT_EXPORTED); else x.registerReceiver(rec, new IntentFilter(ACT));
        m.requestPermission(d, PendingIntent.getBroadcast(x, 0, new Intent(ACT).setPackage(x.getPackageName()), Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
    }
    private void unreg() { if (rec != null) { try { x.unregisterReceiver(rec); } catch (Exception ignored) { } rec = null; } }
    private void say(final String s, final int p, final boolean r, final boolean ok) { h.post(new Runnable() { public void run() { l.onFlash(s, p, r, ok); } }); }

    private void work(final UsbManager m, final UsbDevice d) {
        new Thread(new Runnable() { public void run() {
            Usb u = null; String msg; boolean ok = false;
            try {
                say("Lade Firmware …", -1, true, false);
                String[] ver = new String[1]; byte[] img = firmware(ver);
                u = new Usb(m, d);
                new Esp(u, new Esp.Progress() { public void at(String t, int p) { say(p < 0 ? t : t + " " + p + " %", p, true, false); } }).flash(img);
                ok = true; msg = "Fertig. Version " + ver[0] + " ist auf dem Heltec.";
            } catch (Esp.Problem e) { msg = e.getMessage(); }
            catch (Exception e) { msg = e.getMessage() == null ? "Unbekannter Fehler" : e.getMessage(); }
            if (u != null) u.close();
            Flasher.this.run = false; say(msg, ok ? 100 : -1, false, ok);
        } }, "flash").start();
    }

    /** Neueste Firmware aus dem Netz, sonst die zuletzt geladene. */
    private byte[] firmware(String[] ver) throws IOException {
        File fb = new File(x.getFilesDir(), "firmware.bin"), fv = new File(x.getFilesDir(), "firmware.txt");
        try {
            JSONObject j = new JSONObject(new String(get(BASE + "firmware.json"), "UTF-8"));
            ver[0] = j.getString("version"); byte[] b = get(BASE + j.getString("file") + "?v=" + ver[0]); Esp.check(b);
            fv.delete(); save(fb, b); save(fv, ver[0].getBytes("UTF-8")); return b;
        } catch (Exception e) {
            if (!fv.exists()) throw new Esp.Problem("Die Firmware ließ sich nicht laden. Beim ersten Mal braucht das Handy Internet.");
            ver[0] = new String(all(new FileInputStream(fv)), "UTF-8"); return all(new FileInputStream(fb));
        }
    }
    private static byte[] get(String u) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection(); c.setConnectTimeout(10000); c.setReadTimeout(20000); c.setUseCaches(false);
        try { if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode()); return all(c.getInputStream()); } finally { c.disconnect(); }
    }
    private static void save(File f, byte[] b) throws IOException { FileOutputStream o = new FileOutputStream(f); try { o.write(b); } finally { o.close(); } }
    private static byte[] all(InputStream i) throws IOException {
        try { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384]; int n; while ((n = i.read(b)) > 0) { o.write(b, 0, n); if (o.size() > 8 << 20) throw new IOException("Datei zu groß"); } return o.toByteArray(); } finally { i.close(); }
    }
}
