package de.coretastic.app;

import android.hardware.usb.*;
import java.io.IOException;

/** USB-Verbindung: CP2102 auf dem Heltec V3 oder der USB-Anschluss direkt im Chip des V4. */
final class Usb implements Esp.Port {
    static UsbDevice find(UsbManager m) {
        for (UsbDevice d : m.getDeviceList().values()) if (cp(d) || d.getVendorId() == 0x303A) return d;
        return null;
    }
    /** T114 meldet sich mit der Kennung von Adafruit. */
    static boolean t114(UsbManager m) { for (UsbDevice d : m.getDeviceList().values()) if (d.getVendorId() == 0x239A) return true; return false; }
    static boolean cp(UsbDevice d) { return d.getVendorId() == 0x10C4 && (d.getProductId() == 0xEA60 || d.getProductId() == 0xEA63); }

    private final UsbDeviceConnection c; private UsbInterface dat, ctl; private UsbEndpoint in, out; private final boolean cp;
    Usb(UsbManager m, UsbDevice d) throws IOException {
        cp = cp(d);
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            if (f.getInterfaceClass() == UsbConstants.USB_CLASS_COMM) ctl = f;
            if (dat != null || !(cp || f.getInterfaceClass() == UsbConstants.USB_CLASS_CDC_DATA)) continue;
            UsbEndpoint a = null, b = null;
            for (int k = 0; k < f.getEndpointCount(); k++) {
                UsbEndpoint e = f.getEndpoint(k);
                if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (e.getDirection() == UsbConstants.USB_DIR_IN) a = e; else b = e;
            }
            if (a != null && b != null) { dat = f; in = a; out = b; }
        }
        if (dat == null) throw new Esp.Problem("Der Heltec ist nicht bereit. Taste PRG halten, RST kurz drücken, PRG loslassen und erneut versuchen.");
        c = m.openDevice(d);
        if (c == null) throw new Esp.Problem("Der USB-Anschluss lässt sich nicht öffnen.");
        if (!c.claimInterface(dat, true) || (ctl != null && !c.claimInterface(ctl, true))) { c.close(); throw new Esp.Problem("Eine andere App benutzt den Heltec gerade."); }
        if (cp) { ctl(0x41, 0x00, 1, null); ctl(0x41, 0x03, 0x0800, null); }                       // einschalten, 8N1
    }
    private void ctl(int type, int req, int val, byte[] d) throws IOException {
        int idx = cp ? dat.getId() : ctl == null ? 0 : ctl.getId();
        if (c.controlTransfer(type, req, val, idx, d, d == null ? 0 : d.length, 1000) < 0) throw new Esp.Problem("Die USB-Verbindung ist abgebrochen.");
    }
    public boolean jtag() { return !cp; }
    public void baud(int b) throws IOException { if (cp) ctl(0x41, 0x1E, 0, Esp.words(b)); }
    public void lines(boolean dtr, boolean rts) throws IOException {
        if (cp) ctl(0x41, 0x07, 0x300 | (dtr ? 1 : 0) | (rts ? 2 : 0), null); else ctl(0x21, 0x22, (dtr ? 1 : 0) | (rts ? 2 : 0), null);
    }
    public void write(byte[] d) throws IOException {
        for (int o = 0; o < d.length; ) {
            int n = c.bulkTransfer(out, d, o, Math.min(d.length - o, 4096), 5000);
            if (n <= 0) throw new Esp.Problem("Die USB-Verbindung ist abgebrochen.");
            o += n;
        }
    }
    public int read(byte[] b, int t) { int n = c.bulkTransfer(in, b, b.length, Math.max(t, 1)); return Math.max(n, 0); }
    public void pause(int ms) throws IOException { try { Thread.sleep(ms); } catch (InterruptedException e) { throw new IOException(e); } }
    void close() { try { if (cp) ctl(0x41, 0x00, 0, null); } catch (IOException ignored) { } c.releaseInterface(dat); if (ctl != null) c.releaseInterface(ctl); c.close(); }
}
