package id.hozinking.otgtools;

import android.content.Context;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import java.util.Map;

/** Sambungan USB host ke HP target. Kode sendiri, protokol publik ADB/fastboot. */
public final class UsbLink {
    public static final int MODE_NONE = 0, MODE_ADB = 1, MODE_FASTBOOT = 2;
    public UsbDevice device;
    public UsbInterface iface;
    public UsbEndpoint epIn, epOut;
    public UsbDeviceConnection conn;
    public int mode = MODE_NONE;

    public static UsbDevice find(Context ctx, int[] modeOut) {
        UsbManager um = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        if (um == null) return null;
        for (Map.Entry<String, UsbDevice> e : um.getDeviceList().entrySet()) {
            UsbDevice d = e.getValue();
            int m = detectMode(d);
            if (m != MODE_NONE) { if (modeOut != null) modeOut[0] = m; return d; }
        }
        return null;
    }

    public static int detectMode(UsbDevice d) {
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            if (f.getInterfaceClass() == 0xFF && f.getInterfaceSubclass() == 0x42) {
                if (f.getInterfaceProtocol() == 1) return MODE_ADB;
                if (f.getInterfaceProtocol() == 3) return MODE_FASTBOOT;
            }
        }
        return MODE_NONE;
    }

    public boolean open(Context ctx, UsbDevice d) {
        UsbManager um = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        mode = detectMode(d);
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            if (f.getInterfaceClass() != 0xFF || f.getInterfaceSubclass() != 0x42) continue;
            UsbEndpoint in = null, out = null;
            for (int j = 0; j < f.getEndpointCount(); j++) {
                UsbEndpoint ep = f.getEndpoint(j);
                if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (ep.getDirection() == UsbConstants.USB_DIR_IN) in = ep; else out = ep;
            }
            if (in == null || out == null) continue;
            UsbDeviceConnection c = um.openDevice(d);
            if (c == null) return false;
            if (!c.claimInterface(f, true)) { c.close(); return false; }
            device = d; iface = f; epIn = in; epOut = out; conn = c;
            return true;
        }
        return false;
    }

    public boolean write(byte[] data, int off, int len, int timeoutMs) {
        int sent = 0;
        while (sent < len) {
            int n = conn.bulkTransfer(epOut, data, off + sent, len - sent, timeoutMs);
            if (n < 0) return false;
            sent += n;
        }
        return true;
    }

    /** Baca tepat len byte. Mengembalikan false bila gagal/timeout. */
    public boolean readFully(byte[] buf, int off, int len, int timeoutMs) {
        int got = 0;
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (got < len) {
            int remain = (int) Math.max(1, deadline - System.currentTimeMillis());
            int n = conn.bulkTransfer(epIn, buf, off + got, len - got, remain);
            if (n < 0) return false;
            got += n;
        }
        return true;
    }

    public int readSome(byte[] buf, int timeoutMs) {
        return conn.bulkTransfer(epIn, buf, buf.length, timeoutMs);
    }

    public void close() {
        try { if (conn != null && iface != null) conn.releaseInterface(iface); } catch (Exception ignored) {}
        try { if (conn != null) conn.close(); } catch (Exception ignored) {}
        conn = null; mode = MODE_NONE;
    }
}
