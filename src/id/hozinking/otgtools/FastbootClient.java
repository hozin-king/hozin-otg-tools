package id.hozinking.otgtools;

import java.nio.charset.Charset;

/** Klien fastboot minimal protokol publik: INFO/OKAY/FAIL/DATA. */
public final class FastbootClient {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private final UsbLink usb;
    public FastbootClient(UsbLink usb) { this.usb = usb; }

    public interface Log { void line(String s); }

    /** Kirim perintah tanpa data, kembalikan teks OKAY/FAIL beserta INFO. */
    public String command(String cmd, Log log) {
        byte[] c = cmd.getBytes(UTF8);
        if (!usb.write(c, 0, c.length, 5000)) return "FAIL kirim perintah gagal";
        return readReply(log, null);
    }

    private String readReply(Log log, byte[] downloadData) {
        byte[] buf = new byte[512];
        long deadline = System.currentTimeMillis() + 120000;
        while (System.currentTimeMillis() < deadline) {
            int n = usb.readSome(buf, 30000);
            if (n <= 0) return "FAIL timeout menunggu fastboot";
            String r = new String(buf, 0, n, UTF8);
            if (r.startsWith("INFO")) { if (log != null) log.line(r.substring(4).trim()); continue; }
            if (r.startsWith("OKAY")) return r;
            if (r.startsWith("FAIL")) return r;
            if (r.startsWith("DATA")) {
                if (downloadData == null) return "FAIL target minta DATA tak terduga";
                int want;
                try { want = Integer.parseInt(r.substring(4, 12), 16); }
                catch (Exception e) { return "FAIL DATA tidak valid: " + r; }
                if (want != downloadData.length)
                    return "FAIL ukuran DATA target " + want + " != berkas " + downloadData.length;
                int off = 0;
                while (off < downloadData.length) {
                    int chunk = Math.min(16384, downloadData.length - off);
                    if (!usb.write(downloadData, off, chunk, 30000)) return "FAIL kirim data putus";
                    off += chunk;
                    if (log != null && (off % (1024 * 1024) < chunk || off == downloadData.length))
                        log.line("kirim " + (off / 1024) + " KB / " + (downloadData.length / 1024) + " KB");
                }
                continue;
            }
            if (log != null) log.line(r.trim());
        }
        return "FAIL timeout";
    }

    public String download(byte[] data, Log log) {
        String cmd = String.format("download:%08x", data.length);
        byte[] c = cmd.getBytes(UTF8);
        if (!usb.write(c, 0, c.length, 5000)) return "FAIL kirim download gagal";
        return readReply(log, data);
    }

    public String flash(String partition, byte[] data, Log log) {
        String r = download(data, log);
        if (!r.startsWith("OKAY")) return r;
        return command("flash:" + partition, log);
    }

    public String boot(byte[] data, Log log) {
        String r = download(data, log);
        if (!r.startsWith("OKAY")) return r;
        return command("boot", log);
    }
}
