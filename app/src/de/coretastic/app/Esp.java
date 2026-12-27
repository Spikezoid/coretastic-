package de.coretastic.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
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
    }
    public interface Progress { void at(String text, int percent); }
    public static final class Problem extends IOException { public Problem(String s) { super(s); } }

    static final int BLOCK = 0x400, FAST = 460800;
    private final Port p; private final Progress pr;
    private final byte[] in = new byte[4096]; private int inPos, inLen;
    private long lastVal;
    public Esp(Port port, Progress progress) { p = port; pr = progress; }

    /** Prueft, ob die Datei eine vollstaendige ESP32-S3-Firmware ab Adresse 0 ist. */
    public static void check(byte[] f) throws Problem {
        if (f == null || f.length < 0x10010 || f.length > 8 * 1024 * 1024 || (f[0] & 255) != 0xE9 || (f[0x10000] & 255) != 0xE9
            || (f[12] & 255) != 9 || (f[0x1000C] & 255) != 9 || (f[0x8000] & 255) != 0xAA || (f[0x8001] & 255) != 0x50)
            throw new Problem("Die Firmware-Datei ist beschädigt oder passt nicht zum Heltec V3.");
    }

    public void flash(byte[] img) throws IOException {
        check(img);
        pr.at("Verbinde mit dem Heltec …", -1);
        connect();
        byte[] si = command(0x14, new byte[0], 0, 3000, 20);
        if (le(si, 12) != 9) throw new Problem("Das ist kein ESP32-S3. Bitte nur den Heltec V3 anschließen.");
        command(0x0D, new byte[8], 0, 3000, 0);                                       // Flash anbinden
        command(0x0B, words(0, 8 * 1024 * 1024, 0x10000, 0x1000, 0x100, 0xFFFF), 0, 3000, 0);
        command(0x0F, words(FAST, 0), 0, 3000, 0);
        p.baud(FAST); p.pause(50); drain();

        int pad = (4 - img.length % 4) % 4;
        byte[] raw = Arrays.copyOf(img, img.length + pad);
        for (int i = img.length; i < raw.length; i++) raw[i] = (byte) 0xFF;
        byte[] z = deflate(raw);
        int blocks = (z.length + BLOCK - 1) / BLOCK, erase = (raw.length + BLOCK - 1) / BLOCK * BLOCK;
        pr.at("Lösche alten Speicher …", -1);
        command(0x10, words(erase, blocks, BLOCK, 0, 0), 0, 60000, 0);
        for (int s = 0; s < blocks; s++) {
            byte[] d = Arrays.copyOfRange(z, s * BLOCK, Math.min(z.length, (s + 1) * BLOCK));
            byte[] m = new byte[16 + d.length];
            System.arraycopy(words(d.length, s, 0, 0), 0, m, 0, 16); System.arraycopy(d, 0, m, 16, d.length);
            int c = 0xEF; for (byte x : d) c ^= x & 255;
            command(0x11, m, c, 30000, 0);
            pr.at("Schreibe …", (s + 1) * 100 / blocks);
        }
        pr.at("Prüfe …", -1);
        String have = new String(command(0x13, words(0, raw.length, 0, 0), 0, 30000, 32), "US-ASCII");
        if (!have.equalsIgnoreCase(md5(raw))) throw new Problem("Die Prüfung ist fehlgeschlagen. Bitte noch einmal aufspielen.");
        p.lines(false, true); p.pause(100); p.lines(false, false);                       // Neustart
    }

    private void connect() throws IOException {
        byte[] sync = new byte[36]; sync[0] = 7; sync[1] = 7; sync[2] = 0x12; sync[3] = 0x20; Arrays.fill(sync, 4, 36, (byte) 0x55);
        p.baud(115200);
        for (int a = 0; a < 7; a++) {
            p.lines(false, false); p.pause(20);
            p.lines(false, true); p.pause(100);                                           // RESET gedrueckt
            p.lines(true, false); p.pause(a % 2 == 0 ? 50 : 550);                         // PRG gedrueckt, Start
            p.lines(false, false); drain();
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
