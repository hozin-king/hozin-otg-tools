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
 */
public final class MainActivity extends Activity {
    private static final String ACTION_USB = "id.hozinking.otgtools.USB_PERMISSION";
    private static final int REQ_FILE = 7;
    private static final int REQ_LOGIN = 8;
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private UsbLink usb;
    private AdbClient adb;
    private FastbootClient fb;
    private TextView status, logView;
    private ScrollView logScroll;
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
        try { refreshStatus(); } catch (Exception e) { log("Status USB gagal dibaca: " + e.getMessage()); }
        String saved = null;
        try { saved = session.maskedAccount(); } catch (Exception ignored) {}
        if (saved != null) log("Token sesi Xiaomi tersimpan terenkripsi untuk akun " + saved + " (SQLite lokal, kunci Keystore).");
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
                else log("Izin USB ditolak.");
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(i.getAction())) {
                if (usb != null) usb.close();
                adb = null; fb = null;
                log("HP target terlepas.");
                refreshStatus();
            } else {
                refreshStatus();
            }
        }
    };

    // ---------- UI ----------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private TextView label(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp);
        t.setTextColor(Color.rgb(0x1c, 0x24, 0x20));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private Button btn(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(4); b.setLayoutParams(p);
        return b;
    }
    private EditText input(String hint, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setSingleLine(true);
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }
    private void section(LinearLayout root, String title) {
        TextView t = label(title, 15, true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(16); t.setLayoutParams(p);
        root.addView(t);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        root.setBackgroundColor(Color.rgb(0xf6, 0xf2, 0xea));
        scroll.addView(root);

        root.addView(label("Hozin OTG Tools", 22, true));
        root.addView(label("Alat servis dua HP lewat OTG. Open source, tanpa lisensi server, tanpa kendali remot.", 13, false));
        status = label("Status: mencari HP target…", 14, true);
        root.addView(status);
        root.addView(btn("Sambungkan HP target (OTG)", v -> requestConnect()));
        root.addView(label("Menu: Unlock Xiaomi · Flash · Recovery · Terminal · Debloat · Sideload. Gulir ke bawah, semua dalam satu layar.", 13, false));

        section(root, "Info dan reboot");
        root.addView(btn("Info perangkat", v -> run(() -> {
            if (adb != null) log(adb.shell("getprop ro.product.manufacturer; getprop ro.product.model; getprop ro.build.version.release; getprop ro.build.fingerprint", 15000));
            else if (fb != null) {
                log(fb.command("getvar:product", this::log));
                log(fb.command("getvar:version-bootloader", this::log));
                log(fb.command("getvar:unlocked", this::log));
            } else log("Belum tersambung.");
        })));
        root.addView(btn("Reboot sistem", v -> reboot("")));
        root.addView(btn("Reboot recovery", v -> reboot("recovery")));
        root.addView(btn("Reboot bootloader / fastboot", v -> reboot("bootloader")));

        section(root, "Terminal ADB / fastboot");
        cmdInput = input("Perintah shell ADB atau fastboot, mis. pm list packages", false);
        root.addView(cmdInput);
        root.addView(btn("Jalankan perintah", v -> {
            String cmd = cmdInput.getText().toString().trim();
            if (cmd.isEmpty()) return;
            run(() -> {
                if (adb != null) log("$ " + cmd + "\n" + adb.shell(cmd, 60000));
                else if (fb != null) log("> " + cmd + "\n" + fb.command(cmd, this::log));
                else log("Belum tersambung.");
            });
        }));

        section(root, "Flash dan recovery (fastboot)");
        partitionInput = input("Nama partisi, mis. recovery / boot / vbmeta", false);
        root.addView(partitionInput);
        root.addView(btn("Flash partisi dari berkas…", v -> pickFile("flash")));
        root.addView(btn("Pasang recovery (flash recovery)…", v -> pickFile("recovery")));
        root.addView(btn("Boot image sekali tanpa flash…", v -> pickFile("boot")));
        root.addView(btn("Hapus partisi (erase)", v -> {
            String part = partitionInput.getText().toString().trim();
            if (part.isEmpty()) { toast("Isi nama partisi dulu."); return; }
            confirm("Erase partisi " + part + "?", "Data di partisi itu hilang. Lanjutkan?",
                    () -> run(() -> { if (fb != null) log(fb.command("erase:" + part, this::log)); else log("Butuh mode fastboot."); }));
        }));

        section(root, "Sideload recovery (PERCOBAAN)");
        root.addView(btn("Kirim ZIP sideload…", v -> pickFile("sideload")));

        section(root, "Debloat (ADB)");
        packageInput = input("Nama paket, mis. com.miui.analytics", false);
        root.addView(packageInput);
        root.addView(btn("Daftar aplikasi sistem", v -> run(() -> {
            if (adb != null) log(adb.shell("pm list packages -s", 30000)); else log("Butuh mode ADB.");
        })));
        root.addView(btn("Nonaktifkan paket untuk pengguna 0", v -> debloat("pm disable-user --user 0 ")));
        root.addView(btn("Copot paket untuk pengguna 0", v -> debloat("pm uninstall --user 0 ")));
        root.addView(btn("Aktifkan lagi paket", v -> debloat("pm enable ")));

        section(root, "Unlock Xiaomi — akun milikmu sendiri (PERCOBAAN)");
        root.addView(label("Login memakai akun Xiaomi kamu sendiri di HP ini. Kredensial tidak dikirim ke server kami, tidak masuk log, kata sandi tidak disimpan. Hanya token sesi yang disimpan terenkripsi di SQLite lokal dengan kunci Android Keystore.", 13, false));
        root.addView(btn("Login Xiaomi akun saya (halaman resmi)", v ->
                startActivityForResult(new Intent(this, XiaomiLoginActivity.class), REQ_LOGIN)));
        root.addView(btn("Salin HEX token sesi saya", v -> {
            String hex = session.loadToken();
            if (hex == null || HexToken.fromHex(hex) == null) { toast("Belum ada token sesi. Login dulu."); return; }
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("hex-token", hex));
            toast("HEX disalin. Ini setara kata sandi sesi, jangan dibagikan.");
        }));
        final EditText hexIn = input("Tempel HEX token sesi dari HP lain", false);
        root.addView(hexIn);
        root.addView(btn("Impor HEX token sesi", v -> {
            HexToken t = HexToken.fromHex(hexIn.getText().toString());
            if (t == null) { toast("HEX tidak valid."); return; }
            boolean ok = session.saveToken(t.maskedUser(), t.toHex());
            hexIn.setText("");
            log(ok ? "HEX token sesi terimpor dan tersimpan terenkripsi untuk akun " + t.maskedUser() + "."
                   : "Gagal menyimpan HEX token sesi.");
        }));
        root.addView(btn("Logout Xiaomi (hapus cookie login)", v -> {
            Intent i = new Intent(this, XiaomiLoginActivity.class);
            i.putExtra(XiaomiLoginActivity.EXTRA_LOGOUT, true);
            startActivityForResult(i, REQ_LOGIN);
        }));
        final EditText acc = input("Akun Xiaomi (email / nomor / ID)", false);
        final EditText pwd = input("Kata sandi Xiaomi", true);
        root.addView(acc); root.addView(pwd);
        root.addView(btn("Simpan sesi akun saya", v -> {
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
            log(ok ? "Token sesi tersimpan terenkripsi di SQLite lokal. Kata sandi sudah dihapus dari memori dan tidak disimpan."
                   : "Gagal menyimpan token sesi.");
        }));
        root.addView(btn("Hapus token sesi tersimpan", v -> {
            session.clear(); xiaomi.wipe();
            log("Token sesi lokal dihapus.");
        }));
        root.addView(btn("Cek status unlock (fastboot)", v -> run(() -> {
            if (fb != null) log(fb.command("getvar:unlocked", this::log));
            else log("Sambungkan target dalam mode fastboot untuk cek status unlock.");
        })));

        section(root, "Log");
        logView = label("", 12, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setGravity(Gravity.TOP);
        logScroll = new ScrollView(this);
        logScroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(260)));
        logScroll.setBackgroundColor(Color.WHITE);
        logScroll.addView(logView);
        root.addView(logScroll);
        root.addView(btn("Salin log", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("log", logView.getText()));
            toast("Log disalin.");
        }));
        root.addView(btn("Bersihkan log", v -> logView.setText("")));

        setContentView(scroll);
    }

    // ---------- aksi ----------
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    private void confirm(String title, String msg, Runnable yes) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg)
                .setPositiveButton("Lanjut", (d, w) -> yes.run())
                .setNegativeButton("Batal", null).show();
    }
    private void run(Runnable r) { exec.execute(r); }

    public void log(String s) {
        if (s == null) return;
        runOnUiThread(() -> {
            logView.append(s.endsWith("\n") ? s : s + "\n");
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        });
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
        if (d == null) { log("Tidak ada HP target mode ADB/fastboot di USB."); refreshStatus(); return; }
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
            if (!usb.open(this, d)) { log("Gagal membuka USB target."); return; }
            if (usb.mode == UsbLink.MODE_ADB) {
                adb = new AdbClient(this, usb); fb = null;
                StringBuilder sb = new StringBuilder();
                boolean ok = adb.connect(sb);
                log(sb.toString());
                if (!ok) { usb.close(); adb = null; }
            } else {
                fb = new FastbootClient(usb); adb = null;
                log("Fastboot tersambung.");
                log(fb.command("getvar:product", this::log));
            }
            runOnUiThread(this::refreshStatus);
        });
    }

    private void reboot(String target) {
        run(() -> {
            if (adb != null) log(adb.shell("reboot " + target, 10000));
            else if (fb != null) {
                if (target.equals("bootloader")) log(fb.command("reboot-bootloader", this::log));
                else if (target.equals("recovery")) log(fb.command("reboot-recovery", this::log));
                else log(fb.command("reboot", this::log));
            } else log("Belum tersambung.");
        });
    }

    private void debloat(String prefix) {
        String pkg = packageInput.getText().toString().trim();
        if (pkg.isEmpty()) { toast("Isi nama paket dulu."); return; }
        if (!pkg.matches("[a-zA-Z0-9_.]+")) { toast("Nama paket tidak valid."); return; }
        confirm("Debloat " + pkg + "?", "Perintah: " + prefix + pkg,
                () -> run(() -> { if (adb != null) log(adb.shell(prefix + pkg, 30000)); else log("Butuh mode ADB."); }));
    }

    private void pickFile(String action) {
        pendingFileAction = action;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, REQ_FILE);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_LOGIN) {
            if (res == RESULT_OK && data != null)
                log("Login Xiaomi selesai untuk akun " + data.getStringExtra("maskedUser")
                        + (data.getBooleanExtra("saved", false)
                           ? ", token sesi tersimpan terenkripsi di SQLite lokal."
                           : ", token gagal disimpan."));
            return;
        }
        if (req != REQ_FILE || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String action = pendingFileAction;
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
                log("Gagal membaca berkas: " + e.getMessage());
                return;
            }
            log("Berkas dibaca: " + bytes.length + " byte.");
            if ("sideload".equals(action)) {
                if (adb == null) { log("Sideload butuh target di recovery mode ADB sideload."); return; }
                StringBuilder sb = new StringBuilder();
                boolean ok = adb.sideload(bytes, sb);
                log(sb.toString() + (ok ? "Sideload OK." : "Sideload belum berhasil (PERCOBAAN)."));
                return;
            }
            if (fb == null) { log("Flash/boot butuh mode fastboot."); return; }
            if ("flash".equals(action)) {
                if (part.isEmpty()) { log("Isi nama partisi dulu."); return; }
                log(fb.flash(part, bytes, this::log));
            } else if ("recovery".equals(action)) {
                log(fb.flash("recovery", bytes, this::log));
            } else if ("boot".equals(action)) {
                log(fb.boot(bytes, this::log));
            }
        });
    }
}
