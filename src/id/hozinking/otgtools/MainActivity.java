package id.hozinking.otgtools;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Hozin OTG Tools — alat servis dua HP lewat OTG, open source, kode sendiri.
 * Tanpa lisensi server, tanpa kendali remot. Akun Xiaomi milik pengguna
 * sendiri; token sesi terenkripsi di SQLite lokal (Android Keystore).
 *
 * UI terpisah per bagian (tab): Info/Reboot, Akun Xiaomi, UBL, Flash,
 * Recovery, Terminal, Debloat, Sideload, Log. Tiap bagian punya panel
 * log sendiri yang bisa disalin; tab Log menampung semua log.
 * Tema glassmorphism ringan: kartu tembus cahaya di atas latar gelap,
 * tanpa blur berat supaya tetap ringan di HP kelas bawah.
 */
public final class MainActivity extends Activity {
    private static final String ACTION_USB = "id.hozinking.otgtools.USB_PERMISSION";
    private static final int REQ_FILE = 7;
    private static final int REQ_LOGIN = 8;

    // Indeks bagian/tab.
    private static final int P_INFO = 0, P_AKUN = 1, P_UBL = 2, P_FLASH = 3,
            P_RECOVERY = 4, P_TERMINAL = 5, P_DEBLOAT = 6, P_SIDELOAD = 7, P_LOG = 8;
    private static final String[] TAB_NAMES = {
            "Info/Reboot", "Akun Xiaomi", "UBL", "Flash", "Recovery",
            "Terminal", "Debloat", "Sideload", "Log"};

    // Palet kaca: latar teal gelap, kartu putih tembus cahaya.
    private static final int C_TEXT = Color.rgb(0xf2, 0xf5, 0xf3);
    private static final int C_MUTED = Color.rgb(0xb9, 0xc8, 0xc2);
    private static final int C_ACCENT = Color.rgb(0x14, 0x8a, 0x7d);
    private static final int C_DANGER = Color.rgb(0xb0, 0x3a, 0x2e);

    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private UsbLink usb;
    private AdbClient adb;
    private FastbootClient fb;
    private TextView status;
    private final TextView[] logViews = new TextView[TAB_NAMES.length];
    private final ScrollView[] logScrolls = new ScrollView[TAB_NAMES.length];
    private final View[] pages = new View[TAB_NAMES.length];
    private final Button[] tabBtns = new Button[TAB_NAMES.length];
    private int activePage = P_INFO;
    private EditText cmdInput, partitionInput, packageInput;
    private String pendingFileAction;
    private final XiaomiUnlock xiaomi = new XiaomiUnlock();
    private SessionStore session;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        session = new SessionStore(this);
        buildUi();
        // Android 13+ targetSdk 33+: penerima siaran wajib flag ekspor,
        // tanpa flag registerReceiver melempar SecurityException dan
        // aplikasi crash saat dibuka (bukti perangkat Kas 20:24 WIB).
        int rf = Build.VERSION.SDK_INT >= 33 ? Context.RECEIVER_EXPORTED : 0;
        registerReceiver(usbReceiver, new IntentFilter(ACTION_USB), rf);
        registerReceiver(usbReceiver, new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED), rf);
        registerReceiver(usbReceiver, new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), rf);
        try { refreshStatus(); } catch (Exception e) { logTo(P_INFO, "Status USB gagal dibaca: " + e.getMessage()); }
        String saved = null;
        try { saved = session.maskedAccount(); } catch (Exception ignored) {}
        if (saved != null) logTo(P_AKUN, "Token sesi Xiaomi tersimpan terenkripsi untuk akun " + saved + " (SQLite lokal, kunci Keystore).");
    }

    @Override protected void onDestroy() {
        xiaomi.wipe();
        try { unregisterReceiver(usbReceiver); } catch (Exception ignored) {}
        if (usb != null) usb.close();
        exec.shutdownNow();
        super.onDestroy();
    }

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (ACTION_USB.equals(i.getAction())) {
                UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                boolean ok = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                if (ok && d != null) connect(d);
                else logTo(P_INFO, "Izin USB ditolak.");
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(i.getAction())) {
                if (usb != null) usb.close();
                adb = null; fb = null;
                logTo(P_INFO, "HP target terlepas.");
                refreshStatus();
            } else {
                refreshStatus();
            }
        }
    };

    // ---------- tema kaca ----------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    /** Latar gelap dengan lingkaran lembut supaya kartu kaca terlihat tembus. */
    private Drawable backdrop() {
        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(0x0d, 0x2b, 0x2e), Color.rgb(0x12, 0x1f, 0x2b)});
        GradientDrawable c1 = new GradientDrawable();
        c1.setShape(GradientDrawable.OVAL);
        c1.setColor(Color.argb(70, 0x14, 0x8a, 0x7d));
        GradientDrawable c2 = new GradientDrawable();
        c2.setShape(GradientDrawable.OVAL);
        c2.setColor(Color.argb(55, 0xc0, 0x39, 0x2b));
        LayerDrawable layers = new LayerDrawable(new Drawable[]{base, c1, c2});
        layers.setLayerInset(1, -dp(90), -dp(70), dp(170), dp(430));
        layers.setLayerInset(2, dp(190), dp(430), -dp(110), -dp(60));
        return layers;
    }

    /** Kartu kaca: isi putih tembus cahaya, garis tepi terang tipis. */
    private GradientDrawable glass(int alpha) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(Color.argb(alpha, 0xff, 0xff, 0xff));
        g.setStroke(dp(1), Color.argb(80, 0xff, 0xff, 0xff));
        return g;
    }

    private TextView label(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp);
        t.setTextColor(C_TEXT);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private TextView muted(String s) {
        TextView t = label(s, 13, false);
        t.setTextColor(C_MUTED);
        return t;
    }

    private Button btn(String s, View.OnClickListener l) { return btn(s, l, false, false); }
    private Button btnPrimary(String s, View.OnClickListener l) { return btn(s, l, true, false); }
    private Button btnDanger(String s, View.OnClickListener l) { return btn(s, l, false, true); }
    private Button btn(String s, View.OnClickListener l, boolean primary, boolean danger) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setOnClickListener(l);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        if (primary) g.setColor(C_ACCENT);
        else if (danger) g.setColor(Color.argb(200, 0xb0, 0x3a, 0x2e));
        else {
            g.setColor(Color.argb(42, 0xff, 0xff, 0xff));
            g.setStroke(dp(1), Color.argb(70, 0xff, 0xff, 0xff));
        }
        b.setBackground(g);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(6); b.setLayoutParams(p);
        return b;
    }

    private EditText input(String hint, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setSingleLine(true);
        e.setTextColor(C_TEXT);
        e.setHintTextColor(Color.argb(150, 0xff, 0xff, 0xff));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(Color.argb(30, 0x00, 0x00, 0x00));
        g.setStroke(dp(1), Color.argb(60, 0xff, 0xff, 0xff));
        e.setBackground(g);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(6); e.setLayoutParams(p);
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    /** Kartu kaca berisi kontrol satu bagian. */
    private LinearLayout card(LinearLayout page) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(glass(34));
        c.setPadding(dp(14), dp(12), dp(14), dp(14));
        c.setElevation(dp(2));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(10); c.setLayoutParams(p);
        page.addView(c);
        return c;
    }

    /** Panel log sendiri untuk satu bagian: bisa disalin dan dibersihkan. */
    private void logPanel(LinearLayout page, int idx) {
        TextView t = label("Log " + TAB_NAMES[idx], 14, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(16); t.setLayoutParams(tp);
        page.addView(t);

        TextView lv = label("", 12, false);
        lv.setTypeface(Typeface.MONOSPACE);
        lv.setTextIsSelectable(true);
        lv.setGravity(Gravity.TOP);
        lv.setPadding(dp(10), dp(8), dp(10), dp(8));
        logViews[idx] = lv;

        ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, idx == P_LOG ? dp(420) : dp(180)));
        sv.setBackground(glass(22));
        sv.addView(lv);
        logScrolls[idx] = sv;
        page.addView(sv);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button copy = btn("Salin log", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("log-" + TAB_NAMES[idx], logViews[idx].getText()));
            toast("Log " + TAB_NAMES[idx] + " disalin.");
        });
        Button clear = btn("Bersihkan", v -> logViews[idx].setText(""));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half.topMargin = dp(6); half.rightMargin = dp(4);
        copy.setLayoutParams(half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half2.topMargin = dp(6); half2.leftMargin = dp(4);
        clear.setLayoutParams(half2);
        row.addView(copy); row.addView(clear);
        page.addView(row);
    }

    /** Satu halaman bagian: judul, keterangan, kartu kontrol, panel log. */
    private LinearLayout page(LinearLayout container, int idx, String desc) {
        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(24));
        scroll.addView(root);
        root.addView(label(TAB_NAMES[idx], 20, true));
        if (desc != null) root.addView(muted(desc));
        scroll.setVisibility(idx == activePage ? View.VISIBLE : View.GONE);
        pages[idx] = scroll;
        container.addView(scroll);
        return root;
    }

    private void showPage(int idx) {
        activePage = idx;
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] != null) pages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            if (tabBtns[i] != null) styleTab(tabBtns[i], i == idx);
        }
    }

    private void styleTab(Button b, boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(18));
        if (selected) g.setColor(C_ACCENT);
        else {
            g.setColor(Color.argb(36, 0xff, 0xff, 0xff));
            g.setStroke(dp(1), Color.argb(70, 0xff, 0xff, 0xff));
        }
        b.setBackground(g);
        b.setTextColor(Color.WHITE);
    }

    // ---------- UI ----------
    private void buildUi() {
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackground(backdrop());

        // Kepala tetap: judul, status sambungan, tombol sambung.
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(16), dp(14), dp(16), dp(4));
        head.addView(label("Hozin OTG Tools", 22, true));
        head.addView(muted("Alat servis dua HP lewat OTG. Open source, tanpa lisensi server, tanpa kendali remot."));
        status = label("Status: mencari HP target…", 14, true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(8); status.setLayoutParams(sp);
        head.addView(status);
        head.addView(btnPrimary("Sambungkan HP target (OTG)", v -> requestConnect()));
        shell.addView(head);

        // Bilah tab yang bisa digeser.
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(dp(12), dp(8), dp(12), dp(8));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            Button t = new Button(this);
            t.setText(TAB_NAMES[i]); t.setAllCaps(false); t.setTextSize(13);
            t.setPadding(dp(14), dp(6), dp(14), dp(6));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            p.rightMargin = dp(6); t.setLayoutParams(p);
            t.setOnClickListener(v -> showPage(idx));
            tabBtns[i] = t;
            styleTab(t, i == activePage);
            tabRow.addView(t);
        }
        tabScroll.addView(tabRow);
        shell.addView(tabScroll);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        shell.addView(container);

        buildInfoPage(container);
        buildAkunPage(container);
        buildUblPage(container);
        buildFlashPage(container);
        buildRecoveryPage(container);
        buildTerminalPage(container);
        buildDebloatPage(container);
        buildSideloadPage(container);
        LinearLayout logPage = page(container, P_LOG, "Semua log dari tiap bagian terkumpul di sini.");
        logPanel(logPage, P_LOG);

        setContentView(shell);
    }

    private void buildInfoPage(LinearLayout container) {
        LinearLayout root = page(container, P_INFO,
                "Lihat info HP target dan reboot ke mode yang dibutuhkan.");
        LinearLayout c = card(root);
        c.addView(btn("Info perangkat", v -> run(() -> {
            if (adb != null) logTo(P_INFO, adb.shell("getprop ro.product.manufacturer; getprop ro.product.model; getprop ro.build.version.release; getprop ro.build.fingerprint", 15000));
            else if (fb != null) {
                logTo(P_INFO, fb.command("getvar:product", logger(P_INFO)));
                logTo(P_INFO, fb.command("getvar:version-bootloader", logger(P_INFO)));
                logTo(P_INFO, fb.command("getvar:unlocked", logger(P_INFO)));
            } else logTo(P_INFO, "Belum tersambung.");
        })));
        c.addView(btn("Reboot sistem", v -> reboot("")));
        c.addView(btn("Reboot recovery", v -> reboot("recovery")));
        c.addView(btn("Reboot bootloader / fastboot", v -> reboot("bootloader")));
        logPanel(root, P_INFO);
    }

    private void buildAkunPage(LinearLayout container) {
        LinearLayout root = page(container, P_AKUN,
                "Login memakai akun Xiaomi kamu sendiri di HP ini. Kredensial tidak dikirim ke server kami, tidak masuk log, kata sandi tidak disimpan. Hanya token sesi yang disimpan terenkripsi di SQLite lokal dengan kunci Android Keystore.");
        LinearLayout c = card(root);
        c.addView(btnPrimary("Login Xiaomi akun saya (halaman resmi)", v ->
                startActivityForResult(new Intent(this, XiaomiLoginActivity.class), REQ_LOGIN)));
        c.addView(btn("Salin HEX token sesi saya", v -> {
            String hex = session.loadToken();
            if (hex == null || HexToken.fromHex(hex) == null) { toast("Belum ada token sesi. Login dulu."); return; }
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("hex-token", hex));
            toast("HEX disalin. Ini setara kata sandi sesi, jangan dibagikan.");
        }));
        final EditText hexIn = input("Tempel HEX token sesi dari HP lain", false);
        c.addView(hexIn);
        c.addView(btn("Impor HEX token sesi", v -> {
            HexToken t = HexToken.fromHex(hexIn.getText().toString());
            if (t == null) { toast("HEX tidak valid."); return; }
            boolean ok = session.saveToken(t.maskedUser(), t.toHex());
            hexIn.setText("");
            logTo(P_AKUN, ok ? "HEX token sesi terimpor dan tersimpan terenkripsi untuk akun " + t.maskedUser() + "."
                   : "Gagal menyimpan HEX token sesi.");
        }));
        c.addView(btn("Logout Xiaomi (hapus cookie login)", v -> {
            Intent i = new Intent(this, XiaomiLoginActivity.class);
            i.putExtra(XiaomiLoginActivity.EXTRA_LOGOUT, true);
            startActivityForResult(i, REQ_LOGIN);
        }));

        LinearLayout c2 = card(root);
        c2.addView(label("Sesi akun lokal", 15, true));
        final EditText acc = input("Akun Xiaomi (email / nomor / ID)", false);
        final EditText pwd = input("Kata sandi Xiaomi", true);
        c2.addView(acc); c2.addView(pwd);
        c2.addView(btn("Simpan sesi akun saya", v -> {
            String a = acc.getText().toString().trim();
            String p = pwd.getText().toString();
            if (a.isEmpty() || p.isEmpty()) { toast("Isi akun dan kata sandi."); return; }
            xiaomi.setCredentials(a, p);
            pwd.setText("");
            // Token sesi diturunkan lokal untuk penanda sesi; login resmi ke
            // Xiaomi adalah tahap PERCOBAAN berikutnya dan hanya ke host resmi.
            String token = "sesi-lokal-" + System.currentTimeMillis();
            boolean ok = session.saveToken(xiaomi.maskedAccount(), token);
            xiaomi.wipe();
            logTo(P_AKUN, ok ? "Token sesi tersimpan terenkripsi di SQLite lokal. Kata sandi sudah dihapus dari memori dan tidak disimpan."
                   : "Gagal menyimpan token sesi.");
        }));
        c2.addView(btnDanger("Hapus token sesi tersimpan", v -> {
            session.clear(); xiaomi.wipe();
            logTo(P_AKUN, "Token sesi lokal dihapus.");
        }));
        logPanel(root, P_AKUN);
    }

    private void buildUblPage(LinearLayout container) {
        LinearLayout root = page(container, P_UBL,
                "Unlock bootloader Xiaomi (PERCOBAAN) memakai akun Xiaomi milikmu sendiri. Login dulu di tab Akun Xiaomi, lalu sambungkan target dalam mode fastboot.");
        LinearLayout c = card(root);
        c.addView(btn("Buka tab Akun Xiaomi", v -> showPage(P_AKUN)));
        c.addView(btnPrimary("Cek status unlock (fastboot)", v -> run(() -> {
            if (fb != null) {
                logTo(P_UBL, fb.command("getvar:product", logger(P_UBL)));
                logTo(P_UBL, fb.command("getvar:unlocked", logger(P_UBL)));
            } else logTo(P_UBL, "Sambungkan target dalam mode fastboot untuk cek status unlock.");
        })));
        c.addView(muted("Status unlocked: yes berarti bootloader sudah terbuka. Proses unlock resmi Xiaomi tetap mengikuti aturan Xiaomi (akun terikat perangkat dan masa tunggu)."));
        logPanel(root, P_UBL);
    }

    private void buildFlashPage(LinearLayout container) {
        LinearLayout root = page(container, P_FLASH,
                "Flash partisi lewat fastboot. Pastikan berkas dan nama partisi benar; flash yang salah bisa membuat target tidak menyala.");
        LinearLayout c = card(root);
        partitionInput = input("Nama partisi, mis. boot / vbmeta / recovery", false);
        c.addView(partitionInput);
        c.addView(btnPrimary("Flash partisi dari berkas…", v -> pickFile("flash")));
        c.addView(btnDanger("Hapus partisi (erase)", v -> {
            String part = partitionInput.getText().toString().trim();
            if (part.isEmpty()) { toast("Isi nama partisi dulu."); return; }
            confirm("Erase partisi " + part + "?", "Data di partisi itu hilang. Lanjutkan?",
                    () -> run(() -> { if (fb != null) logTo(P_FLASH, fb.command("erase:" + part, logger(P_FLASH))); else logTo(P_FLASH, "Butuh mode fastboot."); }));
        }));
        logPanel(root, P_FLASH);
    }

    private void buildRecoveryPage(LinearLayout container) {
        LinearLayout root = page(container, P_RECOVERY,
                "Pasang recovery lewat fastboot, atau boot image sekali tanpa menulis partisi.");
        LinearLayout c = card(root);
        c.addView(btnPrimary("Pasang recovery (flash recovery)…", v -> pickFile("recovery")));
        c.addView(btn("Boot image sekali tanpa flash…", v -> pickFile("boot")));
        c.addView(btn("Reboot recovery", v -> reboot("recovery")));
        logPanel(root, P_RECOVERY);
    }

    private void buildTerminalPage(LinearLayout container) {
        LinearLayout root = page(container, P_TERMINAL,
                "Perintah shell ADB bila target mode ADB, atau perintah fastboot bila target mode fastboot.");
        LinearLayout c = card(root);
        cmdInput = input("Perintah, mis. pm list packages", false);
        c.addView(cmdInput);
        c.addView(btnPrimary("Jalankan perintah", v -> {
            String cmd = cmdInput.getText().toString().trim();
            if (cmd.isEmpty()) return;
            run(() -> {
                if (adb != null) logTo(P_TERMINAL, "$ " + cmd + "\n" + adb.shell(cmd, 60000));
                else if (fb != null) logTo(P_TERMINAL, "> " + cmd + "\n" + fb.command(cmd, logger(P_TERMINAL)));
                else logTo(P_TERMINAL, "Belum tersambung.");
            });
        }));
        logPanel(root, P_TERMINAL);
    }

    private void buildDebloatPage(LinearLayout container) {
        LinearLayout root = page(container, P_DEBLOAT,
                "Nonaktifkan atau copot aplikasi sistem untuk pengguna 0 lewat ADB, tanpa root di target.");
        LinearLayout c = card(root);
        packageInput = input("Nama paket, mis. com.miui.analytics", false);
        c.addView(packageInput);
        c.addView(btn("Daftar aplikasi sistem", v -> run(() -> {
            if (adb != null) logTo(P_DEBLOAT, adb.shell("pm list packages -s", 30000)); else logTo(P_DEBLOAT, "Butuh mode ADB.");
        })));
        c.addView(btn("Nonaktifkan paket untuk pengguna 0", v -> debloat("pm disable-user --user 0 ")));
        c.addView(btnDanger("Copot paket untuk pengguna 0", v -> debloat("pm uninstall --user 0 ")));
        c.addView(btn("Aktifkan lagi paket", v -> debloat("pm enable ")));
        logPanel(root, P_DEBLOAT);
    }

    private void buildSideloadPage(LinearLayout container) {
        LinearLayout root = page(container, P_SIDELOAD,
                "Kirim ZIP ke recovery target mode ADB sideload (PERCOBAAN). Di target pilih Apply update from ADB dulu.");
        LinearLayout c = card(root);
        c.addView(btnPrimary("Kirim ZIP sideload…", v -> pickFile("sideload")));
        logPanel(root, P_SIDELOAD);
    }

    // ---------- aksi ----------
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    private void confirm(String title, String msg, Runnable yes) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg)
                .setPositiveButton("Lanjut", (d, w) -> yes.run())
                .setNegativeButton("Batal", null).show();
    }
    private void run(Runnable r) { exec.execute(r); }

    /** Logger fastboot yang menulis ke panel log bagian tertentu. */
    private FastbootClient.Log logger(final int page) {
        return s -> logTo(page, s);
    }

    /** Tulis ke log bagian itu dan ke tab Log gabungan. */
    public void logTo(final int page, final String s) {
        if (s == null) return;
        runOnUiThread(() -> {
            appendLog(page, s);
            if (page != P_LOG) appendLog(P_LOG, "[" + TAB_NAMES[page] + "] " + s);
        });
    }

    private void appendLog(int idx, String s) {
        TextView lv = logViews[idx];
        if (lv == null) return;
        lv.append(s.endsWith("\n") ? s : s + "\n");
        ScrollView sv = logScrolls[idx];
        if (sv != null) sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
    }

    private void refreshStatus() {
        int[] mode = new int[1];
        UsbDevice d = UsbLink.find(this, mode);
        String s;
        if (usb != null && usb.conn != null)
            s = "Status: tersambung mode " + (usb.mode == UsbLink.MODE_ADB ? "ADB" : "fastboot")
                    + " — " + usb.device.getProductName();
        else if (d != null)
            s = "Status: HP target terdeteksi mode " + (mode[0] == UsbLink.MODE_ADB ? "ADB" : "fastboot")
                    + " — " + d.getProductName() + ". Tekan Sambungkan.";
        else
            s = "Status: HP target belum terdeteksi. Sambungkan kabel OTG, aktifkan USB debugging atau masuk fastboot.";
        status.setText(s);
    }

    private void requestConnect() {
        int[] mode = new int[1];
        UsbDevice d = UsbLink.find(this, mode);
        if (d == null) { logTo(P_INFO, "Tidak ada HP target mode ADB/fastboot di USB."); refreshStatus(); return; }
        UsbManager um = (UsbManager) getSystemService(USB_SERVICE);
        if (um.hasPermission(d)) { connect(d); return; }
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, new Intent(ACTION_USB), flags);
        um.requestPermission(d, pi);
    }

    private void connect(UsbDevice d) {
        run(() -> {
            if (usb != null) usb.close();
            usb = new UsbLink();
            if (!usb.open(this, d)) { logTo(P_INFO, "Gagal membuka USB target."); return; }
            if (usb.mode == UsbLink.MODE_ADB) {
                adb = new AdbClient(this, usb); fb = null;
                StringBuilder sb = new StringBuilder();
                boolean ok = adb.connect(sb);
                logTo(P_INFO, sb.toString());
                if (!ok) { usb.close(); adb = null; }
            } else {
                fb = new FastbootClient(usb); adb = null;
                logTo(P_INFO, "Fastboot tersambung.");
                logTo(P_INFO, fb.command("getvar:product", logger(P_INFO)));
            }
            runOnUiThread(this::refreshStatus);
        });
    }

    private void reboot(String target) {
        final int page = activePage;
        run(() -> {
            if (adb != null) logTo(page, adb.shell("reboot " + target, 10000));
            else if (fb != null) {
                if (target.equals("bootloader")) logTo(page, fb.command("reboot-bootloader", logger(page)));
                else if (target.equals("recovery")) logTo(page, fb.command("reboot-recovery", logger(page)));
                else logTo(page, fb.command("reboot", logger(page)));
            } else logTo(page, "Belum tersambung.");
        });
    }

    private void debloat(String prefix) {
        String pkg = packageInput.getText().toString().trim();
        if (pkg.isEmpty()) { toast("Isi nama paket dulu."); return; }
        if (!pkg.matches("[a-zA-Z0-9_.]+")) { toast("Nama paket tidak valid."); return; }
        confirm("Debloat " + pkg + "?", "Perintah: " + prefix + pkg,
                () -> run(() -> { if (adb != null) logTo(P_DEBLOAT, adb.shell(prefix + pkg, 30000)); else logTo(P_DEBLOAT, "Butuh mode ADB."); }));
    }

    private void pickFile(String action) {
        pendingFileAction = action;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, REQ_FILE);
    }

    /** Bagian tujuan log untuk aksi berkas. */
    private int filePage(String action) {
        if ("flash".equals(action)) return P_FLASH;
        if ("recovery".equals(action) || "boot".equals(action)) return P_RECOVERY;
        if ("sideload".equals(action)) return P_SIDELOAD;
        return P_INFO;
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_LOGIN) {
            if (res == RESULT_OK && data != null)
                logTo(P_AKUN, "Login Xiaomi selesai untuk akun " + data.getStringExtra("maskedUser")
                        + (data.getBooleanExtra("saved", false)
                           ? ", token sesi tersimpan terenkripsi di SQLite lokal."
                           : ", token gagal disimpan."));
            return;
        }
        if (req != REQ_FILE || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String action = pendingFileAction;
        final int page = filePage(action);
        String part = partitionInput.getText().toString().trim();
        run(() -> {
            byte[] bytes;
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                bytes = out.toByteArray();
            } catch (Exception e) {
                logTo(page, "Gagal membaca berkas: " + e.getMessage());
                return;
            }
            logTo(page, "Berkas dibaca: " + bytes.length + " byte.");
            if ("sideload".equals(action)) {
                if (adb == null) { logTo(P_SIDELOAD, "Sideload butuh target di recovery mode ADB sideload."); return; }
                StringBuilder sb = new StringBuilder();
                boolean ok = adb.sideload(bytes, sb);
                logTo(P_SIDELOAD, sb.toString() + (ok ? "Sideload OK." : "Sideload belum berhasil (PERCOBAAN)."));
                return;
            }
            if (fb == null) { logTo(page, "Flash/boot butuh mode fastboot."); return; }
            if ("flash".equals(action)) {
                if (part.isEmpty()) { logTo(P_FLASH, "Isi nama partisi dulu."); return; }
                logTo(P_FLASH, fb.flash(part, bytes, logger(P_FLASH)));
            } else if ("recovery".equals(action)) {
                logTo(P_RECOVERY, fb.flash("recovery", bytes, logger(P_RECOVERY)));
            } else if ("boot".equals(action)) {
                logTo(P_RECOVERY, fb.boot(bytes, logger(P_RECOVERY)));
            }
        });
    }
}
