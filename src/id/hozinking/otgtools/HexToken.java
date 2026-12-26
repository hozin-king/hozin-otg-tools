package id.hozinking.otgtools;

import java.nio.charset.Charset;

/**
 * Token sesi Xiaomi dalam format HEX, kode sendiri.
 *
 * Mekanisme setara perilaku pendukung akun pada umumnya: sesudah
 * pengguna login akun Xiaomi miliknya sendiri di halaman resmi,
 * cookie sesi (passToken, userId, deviceId) dibungkus JSON lalu
 * di-encode hex huruf besar supaya bisa disalin/dipindah antar HP
 * oleh pemilik akun sendiri. HEX ini setara kata sandi sesi:
 * jangan dibagikan ke siapa pun.
 */
public final class HexToken {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    public final String passToken, userId, deviceId;

    public HexToken(String passToken, String userId, String deviceId) {
        this.passToken = passToken == null ? "" : passToken;
        this.userId = userId == null ? "" : userId;
        this.deviceId = deviceId == null ? "" : deviceId;
    }

    public boolean complete() { return !passToken.isEmpty() && !userId.isEmpty(); }

    public String toHex() {
        String json = "{\"passToken\":\"" + esc(passToken)
                + "\",\"userId\":\"" + esc(userId)
                + "\",\"deviceId\":\"" + esc(deviceId) + "\"}";
        byte[] b = json.getBytes(UTF8);
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte v : b) sb.append(String.format("%02X", v & 0xff));
        return sb.toString();
    }

    /** Urai HEX (huruf besar/kecil, spasi diabaikan); null bila tidak valid. */
    public static HexToken fromHex(String hex) {
        if (hex == null) return null;
        String h = hex.replaceAll("\\s+", "");
        if (h.length() < 4 || (h.length() & 1) != 0 || !h.matches("[0-9a-fA-F]+")) return null;
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++)
            b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        String json = new String(b, UTF8);
        HexToken t = new HexToken(field(json, "passToken"), field(json, "userId"), field(json, "deviceId"));
        return t.complete() ? t : null;
    }

    /** Ambil passToken/userId/deviceId dari string cookie "a=1; b=2". */
    public static HexToken fromCookies(String cookie) {
        String p = "", u = "", d = "";
        if (cookie != null) {
            for (String part : cookie.split(";")) {
                int eq = part.indexOf('=');
                if (eq < 1) continue;
                String k = part.substring(0, eq).trim();
                String v = part.substring(eq + 1).trim();
                if (k.equals("passToken")) p = v;
                else if (k.equals("userId")) u = v;
                else if (k.equals("deviceId")) d = v;
            }
        }
        return new HexToken(p, u, d);
    }

    public String maskedUser() {
        if (userId.length() <= 2) return "***";
        return userId.substring(0, 2) + "***";
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private static String field(String json, String name) {
        String key = "\"" + name + "\"";
        int i = json.indexOf(key);
        if (i < 0) return "";
        int colon = json.indexOf(':', i + key.length());
        if (colon < 0) return "";
        int q = json.indexOf('"', colon);
        if (q < 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int j = q + 1; j < json.length(); j++) {
            char c = json.charAt(j);
            if (c == '\\' && j + 1 < json.length()) {
                char n = json.charAt(++j);
                sb.append(n == 'n' ? '\n' : n == 'r' ? '\r' : n == 't' ? '\t' : n);
            } else if (c == '"') break;
            else sb.append(c);
        }
        return sb.toString();
    }
}
