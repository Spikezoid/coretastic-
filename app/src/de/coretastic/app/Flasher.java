package de.coretastic.app;

import android.app.PendingIntent;
import android.content.*;
import android.database.Cursor;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.SynchronousQueue;
import org.json.JSONObject;

/** Ablauf: USB-Erlaubnis, Firmware laden, nach der Sicherung fragen, sichern, aufspielen. */
final class Flasher {
    interface Answer { void pick(int i); }
    interface Listener {
        void onFlash(String text, int percent, boolean running, boolean ok);
        /** Zeigt eine Frage. Antwort: Nummer der gewaehlten Schaltflaeche, -1 = Abbruch. */
        void ask(String title, String text, String[] buttons, Answer a);
    }
    static final String BASE = "https://spikezoid.github.io/coretastic-/", ACT = "de.coretastic.app.USB";
    private static final class Cancel extends IOException { Cancel() { super("Abgebrochen. Am Heltec wurde nichts geändert."); } }
    private interface Job { String run() throws Exception; }
    private interface Fill { void to(OutputStream o) throws IOException; }
    private final Context x; private final Listener l; private final Handler h = new Handler(Looper.getMainLooper()); private boolean run; private BroadcastReceiver rec;
    Flasher(Context c, Listener li) { x = c; l = li; }

    private void say(final String s, final int p, final boolean r, final boolean ok) { h.post(new Runnable() { public void run() { l.onFlash(s, p, r, ok); } }); }
    private final Esp.Progress prog = new Esp.Progress() { public void at(String t, int p) { say(p < 0 ? t : t + " " + p + " %", p, true, false); } };
    private int ask(final String t, final String s, final String... b) throws IOException {
        final SynchronousQueue<Integer> q = new SynchronousQueue<Integer>();
        h.post(new Runnable() { public void run() { l.ask(t, s, b, new Answer() { public void pick(final int i) { new Thread(new Runnable() { public void run() { try { q.put(i); } catch (InterruptedException ignored) { } } }).start(); } }); } });
        try { return q.take(); } catch (InterruptedException e) { throw new Cancel(); }
    }
    private void go(final Job j) {
        run = true;
        new Thread(new Runnable() { public void run() {
            String m; boolean ok = false;
            try { m = j.run(); ok = true; } catch (OutOfMemoryError e) { m = "Zu wenig Arbeitsspeicher. Bitte andere Apps schließen."; }
            catch (Exception e) { m = e.getMessage() == null ? "Unbekannter Fehler" : e.getMessage(); }
            Flasher.this.run = false; say(m, ok ? 100 : -1, false, ok);
        } }, "flash").start();
    }

    // ---------- V3 und V4 ----------
    /** restore = null: Coretastic aufspielen, sonst diese Sicherung zurueckspielen. */
    void start(final Uri restore) {
        if (run) return;
        final UsbManager m = (UsbManager) x.getSystemService(Context.USB_SERVICE);
        final UsbDevice d = m == null ? null : Usb.find(m);
        if (d == null) {
            say(m != null && Usb.t114(m) ? "Das ist ein T114. Bitte unten „Heltec T114“ verwenden." : "Kein Heltec V3 oder V4 am USB-Anschluss gefunden. Nötig ist ein USB-Datenkabel, eventuell mit OTG-Adapter.", -1, false, false); return;
        }
        final Job j = new Job() { public String run() throws Exception { return restore == null ? install(m, d) : putBack(m, d, restore); } };
        if (m.hasPermission(d)) { go(j); return; }
        run = true; say("Bitte den USB-Zugriff erlauben.", -1, true, false); unreg();
        rec = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) {
            unreg(); if (m.hasPermission(d)) go(j); else { run = false; say("Ohne USB-Zugriff geht es nicht.", -1, false, false); }
        } };
        if (Build.VERSION.SDK_INT >= 33) x.registerReceiver(rec, new IntentFilter(ACT), Context.RECEIVER_NOT_EXPORTED); else x.registerReceiver(rec, new IntentFilter(ACT));
        m.requestPermission(d, PendingIntent.getBroadcast(x, 0, new Intent(ACT).setPackage(x.getPackageName()), Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
    }
    private void unreg() { if (rec != null) { try { x.unregisterReceiver(rec); } catch (Exception ignored) { } rec = null; } }

    private static final class Dev { Usb u; Esp e; int size; }
    private Dev open(UsbManager m, UsbDevice d) throws IOException {
        Dev v = new Dev(); v.u = new Usb(m, d);
        try { v.e = new Esp(v.u, all(x.getAssets().open("stub_s3.bin")), prog); v.size = v.e.open(); return v; } catch (IOException e) { v.u.close(); throw e; }
    }

    /** true = sichern, false = bewusst ohne Sicherung */
    private boolean wantBackup(String extra) throws IOException {
        int a = ask("Jetzige Firmware sichern?", "Die Sicherung liegt danach im Ordner Download/Coretastic auf diesem Handy. " + extra, "Sichern und aufspielen", "Ohne Sicherung");
        if (a < 0) throw new Cancel();
        if (a == 0) return true;
        if (ask("Wirklich ohne Sicherung?", "Die jetzige Firmware geht verloren. Bei Meshtastic oder MeshCore betrifft das auch alle Schlüssel und Einstellungen.", "Trotzdem überschreiben") != 0) throw new Cancel();
        return false;
    }
    private void failed(Exception e) throws IOException {
        if (ask("Sicherung fehlgeschlagen", e.getMessage() + "\n\nTrotzdem überschreiben? Die jetzige Firmware geht dann verloren. Bei Meshtastic oder MeshCore betrifft das auch alle Schlüssel und Einstellungen.", "Trotzdem überschreiben") != 0) throw new Cancel();
    }

    private String install(UsbManager m, UsbDevice d) throws Exception {
        boolean v3 = Usb.cp(d); String[] ver = new String[1];
        say("Lade Firmware …", -1, true, false);
        byte[] img = firmware(v3 ? "v3" : "v4", ver); Esp.check(img);
        boolean save = wantBackup("Das dauert etwa " + (v3 ? "2 bis 4" : "2 bis 6") + " Minuten. Sie enthält auch deine geheimen Schlüssel, gib sie also nicht weiter.");
        Dev v = open(m, d); String where = ""; boolean keep;
        try {
            if (v.size != (v3 ? 8 : 16) << 20) throw new Esp.Problem("Das Gerät hat " + (v.size >> 20) + " MB Speicher. Das passt nicht zum Heltec " + (v3 ? "V3" : "V4") + ". Es wurde nichts geändert.");
            if (save) {
                try {
                    final Dev w = v; final Kind k = new Kind();
                    String n = store("Heltec-" + (v3 ? "V3" : "V4"), ".bin", k, new Fill() { public void to(OutputStream o) throws IOException { w.e.read(w.size, o); } });
                    where = " Sicherung: " + n;
                } catch (Exception e) {
                    failed(e); v.u.close(); v = open(m, d);                            // Verbindung frisch aufbauen
                }
            }
            keep = v.e.keeps(img);
            v.e.write(img, v.size, keep); v.e.restart();
        } finally { v.u.close(); }
        return "Fertig. Version " + ver[0] + " ist aufgespielt. " + (keep ? "PIN, Kopplung und Einstellungen sind geblieben." : "Die PIN zum Koppeln steht auf dem Display.") + " Bleibt das Display dunkel, einmal RST drücken." + where;
    }

    private String putBack(UsbManager m, UsbDevice d, Uri f) throws Exception {
        byte[] img = all(x.getContentResolver().openInputStream(f)); Esp.check(img);
        if (ask("Sicherung zurückspielen?", "Der ganze Speicher des Heltec wird durch die Sicherung ersetzt.", "Zurückspielen") != 0) throw new Cancel();
        Dev v = open(m, d);
        try {
            if (img.length != v.size) throw new Esp.Problem("Die Sicherung stammt von einem anderen Gerät. Es wurde nichts geändert.");
            v.e.write(img, v.size, false); v.e.restart();
        } finally { v.u.close(); }
        return "Fertig. Die Sicherung ist zurückgespielt. Bleibt das Display dunkel, einmal RST drücken.";
    }

    // ---------- T114: Laufwerk des Startladers ----------
    void t114(final Uri tree) {
        if (run) return;
        go(new Job() { public String run() throws Exception {
            String[] ver = new String[1]; say("Lade Firmware …", -1, true, false);
            byte[] fw = firmware("t114", ver); Uf2.check(fw, true);
            Uri info = child(tree, "INFO_UF2.TXT"), cur = child(tree, "CURRENT.UF2");
            if (info == null) throw new Esp.Problem("Das ist nicht das Laufwerk des T114.");
            String t = new String(all(x.getContentResolver().openInputStream(info)), "UTF-8");
            if (!t.toLowerCase(Locale.ROOT).contains("n5262") && !t.toLowerCase(Locale.ROOT).contains("t114")) throw new Esp.Problem("Dieses Laufwerk gehört zu einem anderen Gerät.");
            String where = "";
            if (wantBackup("Beim T114 enthält sie nur das Programm. Einstellungen und Schlüssel liegen in einem Bereich, den Coretastic nicht überschreibt. Sichere sie zusätzlich in der jeweiligen App.")) {
                try {
                    if (cur == null) throw new Esp.Problem("Das Laufwerk enthält keine Datei CURRENT.UF2.");
                    say("Sichere …", -1, true, false);
                    final byte[] old = all(x.getContentResolver().openInputStream(cur)); Uf2.check(old, false);
                    where = " Sicherung: " + store("Heltec-T114", ".uf2", new Kind(), new Fill() { public void to(OutputStream o) throws IOException { o.write(old); } });
                } catch (Exception e) { failed(e); }
            }
            say("Schreibe …", -1, true, false);
            Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            Uri out = DocumentsContract.createDocument(x.getContentResolver(), root, "application/octet-stream", "coretastic.uf2");
            if (out == null) throw new Esp.Problem("Das Handy kann auf dieses Laufwerk nicht schreiben. Bitte den Web-Flasher am PC verwenden.");
            OutputStream o = x.getContentResolver().openOutputStream(out);
            o.write(fw);
            try { o.close(); } catch (IOException ignored) { }                          // der T114 startet neu und zieht das Laufwerk weg
            return "Geschrieben. Zeigt das Display jetzt „Coretastic“, hat es geklappt." + where;
        } });
    }
    private Uri child(Uri tree, String name) {
        Uri u = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Cursor c = x.getContentResolver().query(u, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
        if (c == null) return null;
        try { while (c.moveToNext()) if (name.equalsIgnoreCase(c.getString(1))) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)); } finally { c.close(); }
        return null;
    }

    // ---------- Ablage ----------
    /** Merkt sich beim Durchlaufen, welche Firmware in der Sicherung steckt. */
    private static final class Kind {
        boolean mt, mc, ct;
        void look(byte[] b, int o, int n) {
            String s; try { s = new String(b, o, n, "ISO-8859-1"); } catch (UnsupportedEncodingException e) { return; }
            if (s.contains("Coretastic ")) ct = true; if (s.contains("MeshCore")) mc = true; if (s.contains("meshtastic")) mt = true;
        }
        String name() { return ct ? "Coretastic" : mt && !mc ? "Meshtastic" : mc && !mt ? "MeshCore" : "Firmware"; }
    }
    /** Schreibt die Sicherung und liest sie zur Kontrolle wieder ein. Erst dann gilt sie als erfolgreich. */
    private String store(String dev, String ext, final Kind k, Fill f) throws Exception {
        String base = dev + "_" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(new Date()), name = base + ext;
        MessageDigest a = MessageDigest.getInstance("SHA-256"), b = MessageDigest.getInstance("SHA-256"); ContentResolver r = x.getContentResolver();
        Uri u = null; File file = null;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues(); v.put(MediaStore.MediaColumns.DISPLAY_NAME, name); v.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Coretastic"); v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            u = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (u == null) throw new Esp.Problem("Die Sicherung lässt sich auf dem Handy nicht anlegen.");
        } else { File dir = x.getExternalFilesDir(null); if (dir == null) throw new Esp.Problem("Der Handyspeicher ist nicht verfügbar."); file = new File(dir, name); }
        try {
            OutputStream raw = u != null ? r.openOutputStream(u) : new FileOutputStream(file);
            OutputStream o = new DigestOutputStream(raw, a) { @Override public void write(byte[] d, int s, int n) throws IOException { k.look(d, s, n); super.write(d, s, n); } @Override public void write(byte[] d) throws IOException { write(d, 0, d.length); } };
            try { f.to(o); } finally { o.close(); }
            InputStream i = new DigestInputStream(u != null ? r.openInputStream(u) : new FileInputStream(file), b);
            try { byte[] t = new byte[65536]; while (i.read(t) >= 0) { } } finally { i.close(); }
            if (!Arrays.equals(a.digest(), b.digest())) throw new Esp.Problem("Die gespeicherte Datei stimmt nicht mit dem Heltec überein.");
        } catch (Exception e) { if (u != null) r.delete(u, null, null); else file.delete(); throw e; }
        String fin = base + "_" + k.name() + ext;
        if (u != null) { ContentValues v = new ContentValues(); v.put(MediaStore.MediaColumns.DISPLAY_NAME, fin); v.put(MediaStore.MediaColumns.IS_PENDING, 0); r.update(u, v, null, null); return "Download/Coretastic/" + fin; }
        File t = new File(file.getParentFile(), fin); return (file.renameTo(t) ? t : file).getAbsolutePath();
    }

    /** Neueste Firmware aus dem Netz, sonst die zuletzt geladene. */
    private byte[] firmware(String dev, String[] ver) throws IOException {
        File fb = new File(x.getFilesDir(), dev + ".fw"), fv = new File(x.getFilesDir(), dev + ".txt");
        try {
            JSONObject j = new JSONObject(new String(get(BASE + "firmware.json"), "UTF-8"));
            ver[0] = j.getString("version"); byte[] b = get(BASE + j.getString(dev) + "?v=" + ver[0]);
            if (dev.equals("t114")) Uf2.check(b, true); else Esp.check(b);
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
    static byte[] all(InputStream i) throws IOException {
        if (i == null) throw new Esp.Problem("Die Datei lässt sich nicht lesen.");
        try { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[65536]; int n; while ((n = i.read(b)) > 0) { o.write(b, 0, n); if (o.size() > 16 << 20) throw new Esp.Problem("Die Datei ist zu groß."); } return o.toByteArray(); } finally { i.close(); }
    }
}
