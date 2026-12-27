package de.coretastic.app;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Liest Pakete beider Netze. Nur oeffentliche Kanaele mit den allgemein bekannten Standardschluesseln. */
public final class Proto {
    public static final int MC = 0, MT = 1;
    static final byte[] MC_KEY = hex("8b3387e9c5cdea6ac9e5edbaa115cd72");
    static final byte[] MT_KEY = hex("d4f1bb3a20290759f0bcffabcf4e6901");

    public static final class Msg {
        public int net;
        public String kind = "Unbekannt";   // Art in Klartext
        public String from;                 // Kennung oder Name
        public String name;                 // gelernter Name zur Kennung
        public String text;                 // nur bei Textnachrichten
        public String detail = "";
        public String key;                  // gleich fuer Wiederholungen derselben Nachricht
        public int hops = -1;
    }

    public static Msg parse(int net, byte[] p) {
        Msg m;
        try { m = net == MC ? meshcore(p) : meshtastic(p); }
        catch (RuntimeException e) { m = new Msg(); m.kind = "Nicht lesbar"; }
        m.net = net;
        if (m.key == null) m.key = net + ":" + toHex(sha(p), 8);
        return m;
    }

    // ---- MeshCore ----
    static final String[] MC_TYPES = {"Anfrage", "Antwort", "Private Nachricht", "Bestätigung", "Vorstellung", "Kanalnachricht",
        "Kanaldaten", "Anonyme Anfrage", "Weg", "Wegverfolgung", "Mehrteilig", "Steuerung", "Typ 12", "Typ 13", "Typ 14", "Eigenes Format"};

    static Msg meshcore(byte[] p) {
        Msg m = new Msg();
        int h = p[0] & 255, route = h & 3, type = (h >> 2) & 15, i = 1;
        if (route == 0 || route == 3) i += 4;
        int pl = p[i++] & 255, cnt = pl & 63, plen = cnt * ((pl >> 6) + 1);
        byte[] d = Arrays.copyOfRange(p, i + plen, p.length);
        if (i + plen > p.length) throw new IllegalArgumentException();
        m.kind = MC_TYPES[type];
        if (route < 2) m.hops = cnt;
        byte[] k = new byte[d.length + 1];
        k[0] = (byte) type; System.arraycopy(d, 0, k, 1, d.length);
        m.key = "0:" + toHex(sha(k), 8);
        if (type == 4 && d.length >= 101) {
            m.from = toHex(d, 4);
            int f = d[100] & 255, o = 101;
            String[] roles = {"", "Companion", "Repeater", "Raum", "Sensor"};
            int role = f & 15;
            m.detail = role < roles.length ? roles[role] : "";
            if ((f & 0x10) != 0) o += 8;
            if ((f & 0x20) != 0) o += 2;
            if ((f & 0x40) != 0) o += 2;
            if ((f & 0x80) != 0 && o < d.length) m.name = cut(d, o, d.length);
        } else if (type == 5 && d.length >= 19) {
            byte[] enc = Arrays.copyOfRange(d, 3, d.length);
            if (enc.length % 16 == 0) {
                byte[] mac = hmac(Arrays.copyOf(MC_KEY, 32), enc);
                if (mac[0] == d[1] && mac[1] == d[2]) {
                    byte[] c = aes("AES/ECB/NoPadding", MC_KEY, null, enc);
                    if (((c[4] & 255) >> 2) == 0) {
                        String s = cut(c, 5, c.length);
                        int q = s.indexOf(": ");
                        m.from = q > 0 ? s.substring(0, q) : "?";
                        m.text = q > 0 ? s.substring(q + 2) : s;
                        m.detail = "Public";
                    }
                } else m.detail = "anderer Kanal, verschlüsselt";
            }
        }
        return m;
    }

    // ---- Meshtastic ----
    static Msg meshtastic(byte[] p) {
        if (p.length < 16) throw new IllegalArgumentException();
        Msg m = new Msg();
        long to = le32(p, 0), from = le32(p, 4), id = le32(p, 8);
        int fl = p[12] & 255, chan = p[13] & 255;
        m.from = String.format("!%08x", from);
        m.key = "1:" + from + ":" + id;
        int start = fl >> 5, left = fl & 7;
        if (start >= left && start > 0) m.hops = start - left;
        byte[] iv = new byte[16];
        System.arraycopy(p, 8, iv, 0, 4);
        System.arraycopy(p, 4, iv, 8, 4);
        m.kind = "Verschlüsselt";
        m.detail = to == 0xffffffffL ? "anderer Kanal" : "privat an " + String.format("!%08x", to);
        if (p.length == 16) { m.kind = "Leer"; return m; }
        if (chan == 0 && to != 0xffffffffL) return m;
        byte[] c = aes("AES/CTR/NoPadding", MT_KEY, new IvParameterSpec(iv), Arrays.copyOfRange(p, 16, p.length));
        Fields f = Fields.read(c);
        if (f == null || f.port <= 0 || f.port > 511) return m;
        byte[] d = f.data == null ? new byte[0] : f.data;
        if (f.port == 1) {
            String s = strict(d);
            if (s == null) return m;
            m.kind = "Nachricht"; m.text = s; m.detail = to == 0xffffffffL ? "Öffentlich" : "an " + String.format("!%08x", to);
        } else if (f.port == 4) {
            Fields u = Fields.read(d);
            if (u == null) return m;
            m.kind = "Vorstellung"; m.detail = "";
            if (u.data != null) m.name = strict(u.data);
        } else if (f.port == 3) { m.kind = "Position"; m.detail = ""; }
        else if (f.port == 5) { m.kind = "Bestätigung"; m.detail = ""; }
        else if (f.port == 67) { m.kind = "Messwerte"; m.detail = ""; }
        else if (f.port == 70) { m.kind = "Wegverfolgung"; m.detail = ""; }
        else if (f.port == 71) { m.kind = "Nachbarliste"; m.detail = ""; }
        else if (f.port == 73) { m.kind = "Kartenbericht"; m.detail = ""; }
        else if (chan == 8) { m.kind = "Daten"; m.detail = "Art " + f.port; }
        return m;
    }

    /** Kleiner Protobuf-Leser: Feld 1 als Zahl (port), Feld 2 als Bytes (data). null = kein gueltiges Protobuf. */
    static final class Fields {
        long port = -1; byte[] data;
        static Fields read(byte[] b) {
            Fields f = new Fields(); int[] i = {0};
            while (i[0] < b.length) {
                long t = varint(b, i); if (t < 0) return null;
                int num = (int) (t >> 3), w = (int) (t & 7);
                if (num <= 0 || num > 2000) return null;
                if (w == 0) { long v = varint(b, i); if (i[0] > b.length || i[0] < 0) return null; if (num == 1) f.port = v; }
                else if (w == 5) i[0] += 4;
                else if (w == 1) i[0] += 8;
                else if (w == 2) {
                    long n = varint(b, i);
                    if (n < 0 || i[0] + n > b.length) return null;
                    if (num == 2) f.data = Arrays.copyOfRange(b, i[0], i[0] + (int) n);
                    i[0] += (int) n;
                } else return null;
                if (i[0] < 0 || i[0] > b.length) return null;
            }
            return f;
        }
        static long varint(byte[] b, int[] i) {
            long v = 0;
            for (int s = 0; s < 64; s += 7) {
                if (i[0] >= b.length) { i[0] = Integer.MIN_VALUE; return -1; }
                int x = b[i[0]++];
                v |= (long) (x & 127) << s;
                if ((x & 128) == 0) return v;
            }
            i[0] = Integer.MIN_VALUE; return -1;
        }
    }

    static long le32(byte[] b, int o) { return (b[o] & 255L) | (b[o + 1] & 255L) << 8 | (b[o + 2] & 255L) << 16 | (b[o + 3] & 255L) << 24; }
    static String cut(byte[] b, int o, int e) { int q = o; while (q < e && b[q] != 0) q++; return new String(b, o, q - o, StandardCharsets.UTF_8); }
    static String strict(byte[] b) {
        try { return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString(); }
        catch (CharacterCodingException e) { return null; }
    }
    static byte[] aes(String mode, byte[] key, IvParameterSpec iv, byte[] d) {
        try {
            Cipher c = Cipher.getInstance(mode);
            if (iv == null) c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES")); else c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), iv);
            return c.doFinal(d);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    static byte[] hmac(byte[] k, byte[] d) {
        try { Mac m = Mac.getInstance("HmacSHA256"); m.init(new SecretKeySpec(k, "HmacSHA256")); return m.doFinal(d); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    static byte[] sha(byte[] d) {
        try { return MessageDigest.getInstance("SHA-256").digest(d); } catch (Exception e) { throw new IllegalStateException(e); }
    }
    public static String toHex(byte[] b, int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n && i < b.length; i++) s.append(String.format("%02x", b[i] & 255));
        return s.toString();
    }
    static byte[] hex(String s) {
        byte[] r = new byte[s.length() / 2];
        for (int i = 0; i < r.length; i++) r[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return r;
    }

    /** Setzt Bluetooth-Haeppchen wieder zusammen: [Nr][Teil<<4 | Anzahl][Daten...] */
    public static final class Joiner {
        private int seq = -1, next = 0; private java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        public byte[] add(byte[] b) {
            if (b == null || b.length < 2) return null;
            int s = b[0] & 255, part = (b[1] >> 4) & 15, total = b[1] & 15;
            if (part == 0) { seq = s; next = 0; buf.reset(); }
            if (s != seq || part != next) { seq = -1; return null; }
            buf.write(b, 2, b.length - 2); next++;
            if (next < total) return null;
            seq = -1; return buf.toByteArray();
        }
    }
}
