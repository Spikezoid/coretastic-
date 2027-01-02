package de.coretastic.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.zip.Deflater;

/** Schreibt eine Firmware ueber den eingebauten Startlader (ROM) des ESP32-S3. Ohne Android-Bezug, damit testbar. */
public final class Esp {
    public interface Port {
        void write(byte[] d) throws IOException;
        int read(byte[] b, int timeoutMs) throws IOException;   // 0 = nichts gekommen
        void baud(int b) throws IOException;
        void lines(boolean dtr, boolean rts) throws IOException;
        void pause(int ms) throws IOException;
        boolean jtag();                                          // true = USB direkt im Chip (V4), false = CP2102 (V3)
    }
    public interface Progress { void at(String text, int percent); }
    public static final class Problem extends IOException { public Problem(String s) { super(s); } }

    static final int BLOCK = 0x4000, FAST = 921600, CHUNK = 0x40000;
    private final Port p; private final Progress pr; private final byte[] stub;
    private final byte[] in = new byte[16384]; private int inPos, inLen;
    private long lastVal;
    /** stub: Hilfsprogramm von Espressif (assets/stub_s3.bin), laeuft nur im Arbeitsspeicher des Chips. */
    public Esp(Port port, byte[] stubFile, Progress progress) { p = port; stub = stubFile; pr = progress; }

    /** Prueft, ob die Datei eine vollstaendige ESP32-S3-Firmware ab Adresse 0 ist. */
    public static void check(byte[] f) throws Problem {
        if (f == null || f.length < 0x10010 || f.length > 16 * 1024 * 1024 || (f[0] & 255) != 0xE9 || (f[12] & 255) != 9 || (f[0x8000] & 255) != 0xAA || (f[0x8001] & 255) != 0x50)
            throw new Problem("Die Datei ist beschädigt oder keine vollständige Firmware für dieses Gerät.");
    }

    /** Verbindet, startet das Hilfsprogramm und liefert die Groesse des Speichers in Byte. */
    public int open() throws IOException {
        pr.at("Verbinde mit dem Heltec …", -1);
        connect();
        if (le(command(0x14, new byte[0], 0, 3000, 20), 12) != 9) throw new Problem("Das ist kein Heltec V3 oder V4.");
        if (p.jtag()) {                                                               // Wachhunde abschalten, sonst startet der Chip mittendrin neu
            reg(0x600080B0, 0x50D83AA1); reg(0x60008098, 0); reg(0x600080B0, 0);
            reg(0x600080B8, 0x8F1D312A); reg(0x600080B4, (int) (reg(0x600080B4) | 0x80000000L)); reg(0x600080B8, 0);
        }
        command(0x0D, new byte[8], 0, 3000, 0);
        int at = 20;
        for (int k = 0; k < 2; k++) {
            int start = (int) le(stub, 4 + 8 * k), len = (int) le(stub, 8 + 8 * k), step = 0x1800, n = (len + step - 1) / step;
            command(0x05, words(len, n, step, start), 0, 5000, 0);
            for (int i = 0; i < n; i++) data(0x07, Arrays.copyOfRange(stub, at + i * step, at + Math.min(len, (i + 1) * step)), i, 5000);
            at += len;
        }
        command(0x06, words(0, (int) le(stub, 0)), 0, 3000, 0);
        long end = System.nanoTime() + 3000000000L; byte[] r;
        do r = frame(end); while (!Arrays.equals(r, new byte[]{'O', 'H', 'A', 'I'}));
        if (!p.jtag()) { command(0x0F, words(FAST, 115200), 0, 3000, 0); p.baud(FAST); p.pause(50); drain(); }
        int size = flashSize();
        command(0x0B, words(0, size, 0x10000, 0x1000, 0x100, 0xFFFF), 0, 3000, 0);
        return size;
    }

    private long reg(int a) throws IOException { command(0x0A, words(a), 0, 3000, 0); return lastVal; }
    private void reg(int a, int v) throws IOException { command(0x09, words(a, v, -1, 0), 0, 3000, 0); }
    private int flashSize() throws IOException {
        int b = 0x60002000; long usr = reg(b + 0x18), usr2 = reg(b + 0x20);
        reg(b + 0x28, 23); reg(b + 0x18, 0x90000000); reg(b + 0x20, 0x7000009F); reg(b + 0x58, 0); reg(b, 1 << 18);
        for (int i = 0; (reg(b) & (1 << 18)) != 0; i++) if (i > 20) throw new Problem("Der Speicherbaustein antwortet nicht.");
        int cap = (int) (reg(b + 0x58) >> 16) & 255;
        reg(b + 0x18, (int) usr); reg(b + 0x20, (int) usr2);
        if (cap < 0x16 || cap > 0x19) throw new Problem("Unbekannter Speicherbaustein.");
        return 1 << cap;
    }

    /** Liest den ganzen Speicher. Jeder Abschnitt wird mit der Pruefsumme des Chips verglichen und bei Fehlern wiederholt. */
    public void read(int size, OutputStream out) throws IOException {
        for (int a = 0; a < size; a += CHUNK) {
            int n = Math.min(CHUNK, size - a);
            out.write(sure(a, n)); pr.at("Sichere …", (int) ((a + (long) n) * 100 / size));
        }
    }
    private byte[] sure(int a, int n) throws IOException {
        for (int t = 0; ; t++) {
            try { return chunk(a, n); }
            catch (IOException e) {
                if (t >= 3) throw e;
                p.write(new byte[]{(byte) 0xC0, -1, -1, -1, -1, (byte) 0xC0}); p.pause(400); drain();                                                 // Hilfsprogramm auslaufen lassen
            }
        }
    }

    static final int TABLE = 0x8000, KEEP = 0x9000, KEEP_END = 0xE000;
    /** true = auf dem Geraet liegen schon Coretastic-Einstellungen, und die neue Firmware teilt den Speicher gleich auf. */
    public boolean keeps(byte[] img) throws IOException {
        check(img); byte[] d = sure(TABLE, KEEP_END - TABLE);
        for (int i = 0; i < 0xC00; i++) if (d[i] != img[TABLE + i]) return false;
        byte[] k = "coretastic\0".getBytes("ISO-8859-1");
        for (int i = KEEP - TABLE; i + k.length <= d.length; i++) { int j = 0; while (j < k.length && d[i + j] == k[j]) j++; if (j == k.length) return true; }
        return false;
    }
    private byte[] chunk(int a, int n) throws IOException {
        command(0xD2, words(a, n, 0x1000, 32), 0, 5000, 0);
        byte[] d = new byte[n]; int have = 0;
        while (have < n) {
            byte[] f = frame(System.nanoTime() + 3000000000L);
            if (f.length > n - have || f.length > 0x1000 || (f.length < 0x1000 && f.length != n - have)) throw new Problem("Beim Lesen ist ein Fehler aufgetreten.");
            System.arraycopy(f, 0, d, have, f.length); have += f.length;
            ByteArrayOutputStream o = new ByteArrayOutputStream(); o.write(0xC0); esc(o, words(have)); o.write(0xC0); p.write(o.toByteArray());
        }
        byte[] sum = frame(System.nanoTime() + 3000000000L);
        if (!Proto.toHex(sum, 16).equals(md5(d))) throw new Problem("Beim Lesen ist ein Prüffehler aufgetreten.");
        return d;
    }

    /** Schreibt ab Adresse 0 und vergleicht danach die Pruefsumme. keep = PIN, Kopplung und Einstellungen nicht anfassen. */
    public void write(byte[] img, int size, boolean keep) throws IOException {
        check(img);
        if (img.length > size) throw new Problem("Die Datei ist zu groß für dieses Gerät.");
        if (!keep) { part(0, img); return; }
        part(0, Arrays.copyOf(img, KEEP)); part(KEEP_END, Arrays.copyOfRange(img, KEEP_END, img.length));
    }
    private void part(int at, byte[] img) throws IOException {
        int pad = (4 - img.length % 4) % 4;
        byte[] raw = pad == 0 ? img : Arrays.copyOf(img, img.length + pad);
        for (int i = img.length; i < raw.length; i++) raw[i] = (byte) 0xFF;
        pr.at("Bereite vor …", -1);
        byte[] z = deflate(raw);
        int blocks = (z.length + BLOCK - 1) / BLOCK;
        command(0x10, words(raw.length, blocks, BLOCK, at), 0, 60000, 0);
        for (int s = 0; s < blocks; s++) {
            data(0x11, Arrays.copyOfRange(z, s * BLOCK, Math.min(z.length, (s + 1) * BLOCK)), s, 120000);
            pr.at("Schreibe …", (s + 1) * 100 / blocks);
        }
        pr.at("Prüfe …", -1);
        if (!Proto.toHex(command(0x13, words(at, raw.length, 0, 0), 0, 30000 + raw.length / 100, 16), 16).equals(md5(raw)))
            throw new Problem("Die Prüfung ist fehlgeschlagen. Bitte noch einmal aufspielen.");
    }
    public void restart() throws IOException { p.lines(false, true); p.pause(200); p.lines(false, false); p.pause(200); }

    private void data(int op, byte[] d, int seq, int timeout) throws IOException {
        byte[] m = new byte[16 + d.length];
        System.arraycopy(words(d.length, seq, 0, 0), 0, m, 0, 16); System.arraycopy(d, 0, m, 16, d.length);
        int c = 0xEF; for (byte x : d) c ^= x & 255;
        command(op, m, c, timeout, 0);
    }

    private void connect() throws IOException {
        byte[] sync = new byte[36]; sync[0] = 7; sync[1] = 7; sync[2] = 0x12; sync[3] = 0x20; Arrays.fill(sync, 4, 36, (byte) 0x55);
        p.baud(115200);
        for (int a = 0; a < 7; a++) {
            if (a == 0) { }                                                               // vielleicht wartet der Startlader schon (Taste PRG)
            else if (p.jtag()) {
                p.lines(false, false); p.pause(100); p.lines(true, false); p.pause(100);
                p.lines(true, true); p.lines(false, true); p.pause(100); p.lines(false, false);
            } else {
                p.lines(false, false); p.pause(20);
                p.lines(false, true); p.pause(100);                                       // RESET gedrueckt
                p.lines(true, false); p.pause(a % 2 == 1 ? 50 : 550);                     // PRG gedrueckt, Start
                p.lines(false, false);
            }
            drain();
            for (int i = 0; i < 5; i++) {
                try { command(0x08, sync, 0, 120, 0); p.pause(60); drain(); return; } catch (Late e) { p.pause(20); }
            }
        }
        throw new Problem("Der Heltec antwortet nicht. Taste PRG halten, RST kurz drücken, PRG loslassen und erneut versuchen.");
    }

    private static final class Late extends IOException { Late() { super("Keine Antwort vom Heltec. Sitzt das Kabel fest?"); } }

    private byte[] command(int op, byte[] d, int chk, int timeout, int want) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(d.length + 32);
        byte[] h = {0, (byte) op, (byte) d.length, (byte) (d.length >> 8), (byte) chk, 0, 0, 0};
        o.write(0xC0); esc(o, h); esc(o, d); o.write(0xC0);
        p.write(o.toByteArray());
        long end = System.nanoTime() + timeout * 1000000L;
        for (;;) {
            byte[] r = frame(end);
            if (r.length < 10 || r[0] != 1 || (r[1] & 255) != op) continue;
            lastVal = le(r, 4);
            if (r.length < 8 + want + 2) { if (r[8] != 0) throw refused(op, r[9]); throw new Problem("Unerwartete Antwort vom Heltec."); }
            if (r[8 + want] != 0) throw refused(op, r[8 + want + 1]);
            return Arrays.copyOfRange(r, 8, 8 + want);
        }
    }
    private static Problem refused(int op, int e) { return new Problem(String.format("Der Heltec meldet einen Fehler (%02x/%02x). Bitte noch einmal versuchen.", op, e & 255)); }

    private static void esc(ByteArrayOutputStream o, byte[] d) {
        for (byte x : d) { int v = x & 255; if (v == 0xC0) { o.write(0xDB); o.write(0xDC); } else if (v == 0xDB) { o.write(0xDB); o.write(0xDD); } else o.write(v); }
    }
    private int next(long end) throws IOException {
        while (inPos >= inLen) {
            long left = (end - System.nanoTime()) / 1000000L;
            if (left <= 0) throw new Late();
            inPos = 0; inLen = p.read(in, (int) Math.min(left, 200));
        }
        return in[inPos++] & 255;
    }
    private byte[] frame(long end) throws IOException {
        for (;;) {
            while (next(end) != 0xC0) { }
            ByteArrayOutputStream o = new ByteArrayOutputStream(); int c;
            while ((c = next(end)) != 0xC0) { if (c == 0xDB) { c = next(end); c = c == 0xDC ? 0xC0 : 0xDB; } o.write(c); }
            if (o.size() > 0) return o.toByteArray();
        }
    }
    private void drain() throws IOException { inPos = inLen = 0; for (int i = 0; i < 50 && p.read(in, 20) > 0; i++) { } }

    static byte[] deflate(byte[] d) {
        Deflater f = new Deflater(9); f.setInput(d); f.finish();
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384];
        while (!f.finished()) o.write(b, 0, f.deflate(b));
        f.end(); return o.toByteArray();
    }
    static String md5(byte[] d) { try { return Proto.toHex(MessageDigest.getInstance("MD5").digest(d), 16); } catch (Exception e) { throw new IllegalStateException(e); } }
    static byte[] words(int... w) { byte[] r = new byte[4 * w.length]; for (int i = 0; i < w.length; i++) for (int k = 0; k < 4; k++) r[4 * i + k] = (byte) (w[i] >>> 8 * k); return r; }
    static long le(byte[] b, int o) { return Proto.le32(b, o); }
}
