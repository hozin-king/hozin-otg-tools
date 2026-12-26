package id.hozinking.otgtools;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.Charset;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Penyimpanan token sesi akun Xiaomi di SQLite lokal perangkat pengguna.
 *
 * - Yang disimpan hanya token sesi, terenkripsi AES-256-GCM.
 * - Kunci enkripsi dibuat dan tinggal di Android Keystore, tidak pernah
 *   keluar dari perangkat dan tidak ada di repo.
 * - Kata sandi TIDAK pernah disimpan, polos maupun terenkripsi.
 * - Tidak ada pengiriman ke server mana pun dari kelas ini.
 */
public final class SessionStore extends SQLiteOpenHelper {
    private static final String KEY_ALIAS = "hozin_otg_session_key";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public SessionStore(Context ctx) { super(ctx, "sesi.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sesi (id INTEGER PRIMARY KEY CHECK (id=1),"
                + " akun_samar TEXT, token_enkripsi TEXT, iv TEXT, dibuat INTEGER)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) {
        db.execSQL("DROP TABLE IF EXISTS sesi"); onCreate(db);
    }

    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) return (SecretKey) ks.getKey(KEY_ALIAS, null);
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }

    /** Simpan token sesi terenkripsi. akunSamar hanya untuk tampilan. */
    public boolean saveToken(String akunSamar, String token) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] enc = c.doFinal(token.getBytes(UTF8));
            ContentValues v = new ContentValues();
            v.put("id", 1);
            v.put("akun_samar", akunSamar);
            v.put("token_enkripsi", Base64.encodeToString(enc, Base64.NO_WRAP));
            v.put("iv", Base64.encodeToString(iv, Base64.NO_WRAP));
            v.put("dibuat", System.currentTimeMillis());
            SQLiteDatabase db = getWritableDatabase();
            db.insertWithOnConflict("sesi", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            db.close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Baca token sesi; null bila tidak ada atau gagal dekripsi. */
    public String loadToken() {
        try {
            SQLiteDatabase db = getReadableDatabase();
            Cursor cur = db.query("sesi", new String[]{"token_enkripsi", "iv"}, "id=1", null, null, null, null);
            String enc = null, iv = null;
            if (cur.moveToFirst()) { enc = cur.getString(0); iv = cur.getString(1); }
            cur.close(); db.close();
            if (enc == null || iv == null) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(enc, Base64.NO_WRAP)), UTF8);
        } catch (Exception e) {
            return null;
        }
    }

    public String maskedAccount() {
        try {
            SQLiteDatabase db = getReadableDatabase();
            Cursor cur = db.query("sesi", new String[]{"akun_samar"}, "id=1", null, null, null, null);
            String s = null;
            if (cur.moveToFirst()) s = cur.getString(0);
            cur.close(); db.close();
            return s;
        } catch (Exception e) { return null; }
    }

    public void clear() {
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.delete("sesi", null, null);
            db.close();
        } catch (Exception ignored) {}
    }
}
