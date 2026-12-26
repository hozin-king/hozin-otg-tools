package id.hozinking.otgtools;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.net.URI;

/**
 * Pendukung akun sendiri: login akun Xiaomi milik pengguna di halaman
 * resmi Xiaomi lewat WebView, lalu cookie sesi (passToken/userId/
 * deviceId) diambil dari CookieManager perangkat ini sendiri dan
 * disimpan terenkripsi (SessionStore). Kata sandi hanya dimasukkan
 * pengguna ke halaman resmi Xiaomi, tidak pernah dibaca aplikasi ini.
 * Navigasi dibatasi host resmi Xiaomi.
 */
public final class XiaomiLoginActivity extends Activity {
    public static final String EXTRA_LOGOUT = "logout";
    private static final String LOGIN_URL =
            "https://account.xiaomi.com/pass/serviceLogin?sid=unlockApi&json=false"
            + "&passive=true&hidden=false&checkSafePhone=true&_locale=en";
    private WebView web;
    private boolean done;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);
        if (getIntent().getBooleanExtra(EXTRA_LOGOUT, false)) {
            cm.removeAllCookies(null);
            cm.flush();
            web.clearCache(false);
            web.clearHistory();
            web.clearFormData();
        }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String host = r.getUrl().getHost();
                if (host != null && (host.equals("account.xiaomi.com")
                        || host.endsWith(".xiaomi.com") || host.endsWith(".mi.com"))) return false;
                Toast.makeText(XiaomiLoginActivity.this,
                        "Navigasi di luar host resmi Xiaomi diblokir.", Toast.LENGTH_SHORT).show();
                return true;
            }
            @Override public void onPageStarted(WebView v, String url, Bitmap f) { scan(url); }
            @Override public void onPageFinished(WebView v, String url) { scan(url); }
        });
        web.loadUrl(LOGIN_URL);
    }

    private void scan(String url) {
        if (done) return;
        try {
            String host = new URI(url).getHost();
            if (host == null || !(host.equals("account.xiaomi.com")
                    || host.endsWith(".xiaomi.com") || host.endsWith(".mi.com"))) return;
        } catch (Exception e) { return; }
        CookieManager cm = CookieManager.getInstance();
        HexToken t = HexToken.fromCookies(cm.getCookie(url));
        if (!t.complete()) t = HexToken.fromCookies(cm.getCookie(LOGIN_URL));
        if (!t.complete()) return;
        done = true;
        boolean ok = new SessionStore(this).saveToken(t.maskedUser(), t.toHex());
        Intent out = new Intent();
        out.putExtra("maskedUser", t.maskedUser());
        out.putExtra("saved", ok);
        setResult(RESULT_OK, out);
        Toast.makeText(this, ok ? "Token sesi tersimpan terenkripsi."
                : "Login terdeteksi, gagal menyimpan token.", Toast.LENGTH_LONG).show();
        finish();
    }

    @Override protected void onDestroy() {
        if (web != null) { web.stopLoading(); web.loadUrl("about:blank"); web.destroy(); }
        super.onDestroy();
    }
}
