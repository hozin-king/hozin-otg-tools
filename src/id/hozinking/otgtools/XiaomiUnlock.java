package id.hozinking.otgtools;

import java.util.Arrays;

/**
 * Alur akun Xiaomi milik pengguna sendiri.
 *
 * Aturan keras:
 * - Kredensial hanya hidup di memori proses ini selama alur berjalan,
 *   dihapus (di-nol-kan) sesudah dipakai atau dibatalkan.
 * - Tidak pernah dikirim ke server Hozin, tidak ditulis ke berkas,
 *   tidak masuk log, tidak ada di repo.
 * - Tujuan jaringan yang diizinkan hanya endpoint resmi Xiaomi di bawah.
 *
 * Status: PERCOBAAN. Protokol token unlock resmi Xiaomi belum terbukti
 * dari kode sendiri di perangkat Kas; modul ini menyiapkan alur aman
 * (input, penahanan memori, pembersihan) dan menolak berjalan bila
 * endpoint bukan resmi. Jangan mengklaim unlock berhasil sebelum uji
 * perangkat dengan akun dan HP milik Kas sendiri.
 */
public final class XiaomiUnlock {
    /** Endpoint resmi Xiaomi untuk login/unlock. Selain ini ditolak. */
    public static final String[] OFFICIAL_HOSTS = {
            "account.xiaomi.com",
            "unlock.update.miui.com",
            "eu-unlock.update.miui.com",
            "ru-unlock.update.miui.com",
            "in-unlock.update.miui.com"
    };

    private char[] account;
    private char[] password;

    public void setCredentials(String account, String password) {
        wipe();
        this.account = account == null ? new char[0] : account.toCharArray();
        this.password = password == null ? new char[0] : password.toCharArray();
    }

    public boolean hasCredentials() {
        return account != null && account.length > 0 && password != null && password.length > 0;
    }

    /** Nama akun untuk ditampilkan sebagian saja, tanpa kata sandi. */
    public String maskedAccount() {
        if (account == null || account.length == 0) return "(kosong)";
        int show = Math.min(2, account.length);
        return new String(account, 0, show) + "***";
    }

    public static boolean isOfficialHost(String host) {
        if (host == null) return false;
        for (String h : OFFICIAL_HOSTS) if (h.equalsIgnoreCase(host)) return true;
        return false;
    }

    public void wipe() {
        if (account != null) Arrays.fill(account, '\0');
        if (password != null) Arrays.fill(password, '\0');
        account = null;
        password = null;
    }
}
