package id.hozinking.otgtools;

import android.content.Context;
import android.util.Base64;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import javax.crypto.Cipher;

/** Klien ADB minimal protokol publik AOSP: CNXN/AUTH/OPEN/WRTE/OKAY/CLSE. */
public final class AdbClient {
    static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    private final UsbLink usb;
    private final Context ctx;
    private KeyPair keyPair;
    private int nextLocal = 1;
    public String banner = "";

    public AdbClient(Context ctx, UsbLink usb) { this.ctx = ctx; this.usb = usb; }

    static final class Packet {
        int cmd, arg0, arg1; byte[] data = new byte[0];
    }

    private boolean send(int cmd, int a0, int a1, byte[] data) {
        ByteBuffer h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        int sum = 0; if (data != null) for (byte b : data) sum += b & 0xff;
        h.putInt(cmd).putInt(a0).putInt(a1).putInt(data == null ? 0 : data.length)
         .putInt(sum).putInt(cmd ^ 0xffffffff);
        if (!usb.write(h.array(), 0, 24, 5000)) return false;
        return data == null || data.length == 0 || usb.write(data, 0, data.length, 5000);
    }

    private Packet recv(int timeoutMs) {
        byte[] h = new byte[24];
        if (!usb.readFully(h, 0, 24, timeoutMs)) return null;
        ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        Packet p = new Packet();
        p.cmd = b.getInt(); p.arg0 = b.getInt(); p.arg1 = b.getInt();
        int len = b.getInt(); b.getInt(); int magic = b.getInt();
        if (magic != (p.cmd ^ 0xffffffff) || len < 0 || len > 1024 * 1024) return null;
        if (len > 0) {
            p.data = new byte[len];
            if (!usb.readFully(p.data, 0, len, timeoutMs)) return null;
        }
        return p;
    }

    private KeyPair loadOrCreateKey() throws Exception {
        if (keyPair != null) return keyPair;
        File priv = new File(ctx.getFilesDir(), "adbkey.pkcs8");
        File pub = new File(ctx.getFilesDir(), "adbkey.x509");
        KeyFactory kf = KeyFactory.getInstance("RSA");
        if (priv.exists() && pub.exists()) {
            byte[] p1 = readAll(priv), p2 = readAll(pub);
            keyPair = new KeyPair(kf.generatePublic(new X509EncodedKeySpec(p2)),
                    kf.generatePrivate(new PKCS8EncodedKeySpec(p1)));
        } else {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            keyPair = g.generateKeyPair();
            writeAll(priv, keyPair.getPrivate().getEncoded());
            writeAll(pub, keyPair.getPublic().getEncoded());
        }
        return keyPair;
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        byte[] buf = new byte[(int) f.length()];
        int off = 0, n;
        while ((n = in.read(buf, off, buf.length - off)) > 0) off += n;
        in.close(); return buf;
    }
    private static void writeAll(File f, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        out.write(data); out.close();
    }

    /** Tanda tangan token AUTH: RSA PKCS#1 v1.5 atas DigestInfo SHA-1(token). */
    private byte[] signToken(byte[] token) throws Exception {
        byte[] prefix = {0x30,0x21,0x30,0x09,0x06,0x05,0x2b,0x0e,0x03,0x02,0x1a,0x05,0x00,0x04,0x10};
        // token ADB adalah digest SHA-1 20 byte; DigestInfo memakai 0x14
        prefix[14] = 0x14;
        int k = 256;
        byte[] em = new byte[k];
        em[1] = 1;
        int ps = k - prefix.length - token.length - 3;
        Arrays.fill(em, 2, 2 + ps, (byte) 0xff);
        System.arraycopy(prefix, 0, em, 3 + ps, prefix.length);
        System.arraycopy(token, 0, em, 3 + ps + prefix.length, token.length);
        Cipher c = Cipher.getInstance("RSA/ECB/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, loadOrCreateKey().getPrivate());
        return c.doFinal(em);
    }

    /** Kunci publik format ADB (struct android_pubkey), base64. */
    private byte[] publicKeyPayload() throws Exception {
        RSAPublicKey pub = (RSAPublicKey) loadOrCreateKey().getPublic();
        BigInteger n = pub.getModulus();
        int words = 64;
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = r32.subtract(n.modInverse(r32)).mod(r32);
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(n);
        ByteBuffer b = ByteBuffer.allocate(4 + 4 + words * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(words); b.putInt(n0inv.intValue());
        putWords(b, n, words); putWords(b, rr, words);
        b.putInt(pub.getPublicExponent().intValue());
        String s = Base64.encodeToString(b.array(), Base64.NO_WRAP) + " hozin-otg-tools@android\0";
        return s.getBytes("UTF-8");
    }
    private static void putWords(ByteBuffer b, BigInteger v, int words) {
        BigInteger mask = BigInteger.valueOf(0xffffffffL);
        for (int i = 0; i < words; i++) {
            b.putInt(v.shiftRight(i * 32).and(mask).intValue());
        }
    }

    public boolean connect(StringBuilder log) {
        try {
            if (!send(CNXN, 0x01000000, 262144, "host::\0".getBytes("UTF-8"))) return false;
            boolean sentKey = false;
            for (int i = 0; i < 6; i++) {
                Packet p = recv(10000);
                if (p == null) { log.append("ADB: tidak ada balasan. Cek kabel OTG dan USB debugging target.\n"); return false; }
                if (p.cmd == CNXN) {
                    banner = new String(p.data, "UTF-8");
                    log.append("ADB tersambung: ").append(banner.trim()).append('\n');
                    return true;
                }
                if (p.cmd == AUTH && p.arg0 == 1) {
                    if (!sentKey) {
                        send(AUTH, 2, 0, signToken(p.data));
                        sentKey = true;
                    } else {
                        log.append("ADB: setujui sidik jari RSA di layar HP target, lalu sambung lagi.\n");
                        send(AUTH, 3, 0, publicKeyPayload());
                        Packet p2 = recv(30000);
                        if (p2 != null && p2.cmd == CNXN) {
                            banner = new String(p2.data, "UTF-8");
                            log.append("ADB tersambung: ").append(banner.trim()).append('\n');
                            return true;
                        }
                        return false;
                    }
                }
            }
            return false;
        } catch (Exception e) {
            log.append("ADB gagal: ").append(e.getMessage()).append('\n');
            return false;
        }
    }

    /** Jalankan perintah shell, kumpulkan keluaran sampai CLSE/timeout. */
    public String shell(String command, int timeoutMs) {
        StringBuilder out = new StringBuilder();
        int local = nextLocal++;
        try {
            if (!send(OPEN, local, 0, ("shell:" + command + "\0").getBytes("UTF-8"))) return "[gagal membuka shell]\n";
            int remote = 0;
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                Packet p = recv((int) Math.max(1, deadline - System.currentTimeMillis()));
                if (p == null) break;
                if (p.cmd == OKAY) remote = p.arg0;
                else if (p.cmd == WRTE) {
                    out.append(new String(p.data, "UTF-8"));
                    send(OKAY, local, p.arg0, null);
                } else if (p.cmd == CLSE) {
                    send(CLSE, local, p.arg0, null);
                    break;
                }
            }
            if (remote != 0 && out.length() == 0) { /* perintah tanpa keluaran */ }
        } catch (Exception e) {
            out.append("[galat: ").append(e.getMessage()).append("]\n");
        }
        return out.toString();
    }

    /**
     * Sideload recovery (PERCOBAAN): layanan sideload-host:size:block.
     * Target meminta nomor blok 8 digit, host mengirim blok itu.
     */
    public boolean sideload(byte[] file, StringBuilder log) {
        int local = nextLocal++;
        int block = 65536;
        try {
            String svc = "sideload-host:" + file.length + ":" + block + "\0";
            if (!send(OPEN, local, 0, svc.getBytes("UTF-8"))) return false;
            int remote = 0;
            StringBuilder pending = new StringBuilder();
            long deadline = System.currentTimeMillis() + 30 * 60 * 1000L;
            while (System.currentTimeMillis() < deadline) {
                Packet p = recv(30000);
                if (p == null) { log.append("Sideload: timeout menunggu target.\n"); return false; }
                if (p.cmd == OKAY) { remote = p.arg0; continue; }
                if (p.cmd == CLSE) { log.append("Sideload: target menutup layanan.\n"); return false; }
                if (p.cmd != WRTE) continue;
                send(OKAY, local, p.arg0, null);
                pending.append(new String(p.data, "UTF-8"));
                while (pending.length() >= 8) {
                    String msg = pending.substring(0, 8);
                    pending.delete(0, 8);
                    if (msg.equals("DONEDONE")) { log.append("Sideload selesai.\n"); return true; }
                    if (msg.startsWith("STAT")) continue;
                    int idx;
                    try { idx = Integer.parseInt(msg.trim()); }
                    catch (NumberFormatException e) { log.append("Sideload: pesan tak dikenal ").append(msg).append('\n'); return false; }
                    int off = idx * block;
                    if (off >= file.length) { log.append("Sideload: blok di luar berkas.\n"); return false; }
                    int len = Math.min(block, file.length - off);
                    byte[] chunk = Arrays.copyOfRange(file, off, off + len);
                    if (!send(WRTE, local, remote, chunk)) return false;
                    Packet ack = recv(10000);
                    if (ack == null || ack.cmd != OKAY) { log.append("Sideload: tidak ada OKAY.\n"); return false; }
                }
            }
            return false;
        } catch (Exception e) {
            log.append("Sideload gagal: ").append(e.getMessage()).append('\n');
            return false;
        }
    }
}
