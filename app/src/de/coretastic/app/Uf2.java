package de.coretastic.app;

/** Prueft UF2-Dateien des T114. */
public final class Uf2 {
    static final long NRF52840 = 0xADA52840L;
    /** Liefert die Zahl der Bloecke oder wirft eine verstaendliche Meldung. */
    public static int check(byte[] f, boolean ours) throws Esp.Problem {
        Esp.Problem bad = new Esp.Problem("Die UF2-Datei ist unvollständig oder nicht für den T114.");
        if (f == null || f.length < 512 || f.length % 512 != 0) throw bad;
        int n = f.length / 512;
        for (int i = 0; i < n; i++) {
            int o = i * 512;
            if (Proto.le32(f, o) != 0x0A324655L || Proto.le32(f, o + 4) != 0x9E5D5157L || Proto.le32(f, o + 508) != 0x0AB16F30L || Proto.le32(f, o + 20) != i || Proto.le32(f, o + 24) != n) throw bad;
            if (ours && (Proto.le32(f, o + 28) != NRF52840 || Proto.le32(f, o + 12) < 0x26000 || Proto.le32(f, o + 12) >= 0xED000)) throw bad;
        }
        return n;
    }
}
