package de.coretastic.app;

import android.hardware.usb.*;
import java.io.IOException;

/** Treiber fuer den USB-Baustein CP2102 auf dem Heltec V3. */
final class Usb implements Esp.Port {
    static UsbDevice find(UsbManager m) {
        for (UsbDevice d : m.getDeviceList().values()) if (d.getVendorId() == 0x10C4 && (d.getProductId() == 0xEA60 || d.getProductId() == 0xEA63)) return d;
        return null;
    }
    private final UsbDeviceConnection c; private final UsbInterface f; private UsbEndpoint in, out;
    Usb(UsbManager m, UsbDevice d) throws IOException {
        f = d.getInterface(0);
        for (int i = 0; i < f.getEndpointCount(); i++) {
            UsbEndpoint e = f.getEndpoint(i);
            if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (e.getDirection() == UsbConstants.USB_DIR_IN) in = e; else out = e;
        }
        c = m.openDevice(d);
        if (c == null || in == null || out == null) throw new Esp.Problem("Der USB-Anschluss lässt sich nicht öffnen.");
        if (!c.claimInterface(f, true)) { c.close(); throw new Esp.Problem("Eine andere App benutzt den Heltec gerade."); }
        ctl(0x00, 1, null);          // einschalten
        ctl(0x03, 0x0800, null);     // 8 Datenbits, keine Paritaet, 1 Stoppbit
    }
    private void ctl(int req, int val, byte[] d) throws IOException {
        if (c.controlTransfer(0x41, req, val, f.getId(), d, d == null ? 0 : d.length, 1000) < 0) throw new Esp.Problem("Die USB-Verbindung ist abgebrochen.");
    }
    public void baud(int b) throws IOException { ctl(0x1E, 0, Esp.words(b)); }
    public void lines(boolean dtr, boolean rts) throws IOException { ctl(0x07, 0x300 | (dtr ? 1 : 0) | (rts ? 2 : 0), null); }
    public void write(byte[] d) throws IOException {
        for (int o = 0; o < d.length; ) {
            int n = c.bulkTransfer(out, d, o, Math.min(d.length - o, 4096), 5000);
            if (n <= 0) throw new Esp.Problem("Die USB-Verbindung ist abgebrochen.");
            o += n;
        }
    }
    public int read(byte[] b, int t) { int n = c.bulkTransfer(in, b, b.length, Math.max(t, 1)); return Math.max(n, 0); }
    public void pause(int ms) throws IOException { try { Thread.sleep(ms); } catch (InterruptedException e) { throw new IOException(e); } }
    void close() { try { ctl(0x00, 0, null); } catch (IOException ignored) { } c.releaseInterface(f); c.close(); }
}
