package app.nadeem.chat;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.speech.RecognizerIntent;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * غلاف التطبيق، بنسختين من نفس الكود:
 * الشخصية: الواجهة مضمّنة داخل الملف، والمفتاح مشفّر على الجوال.
 * العملاء: فيها assets/server.txt بعنوان الخادم، فتُعرض الواجهة منه ولا يوجد في الجوال أي مفتاح.
 */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net"; // نطاق محجوز من Google للملفات المضمّنة
    private static final String HOME = "https://" + HOST + "/";
    private static final int PICK = 1, SPEECH = 2;
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' blob: data:; "
            + "connect-src 'self' https://api.anthropic.com; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

    private WebView web;
    private String server; // null في النسخة الشخصية
    private String home = HOME;
    private ValueCallback<Uri[]> picking;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        server = readServer();
        if (server != null) home = server + "/";
        web = new WebView(this);
        web.setBackgroundColor(getResources().getColor(R.color.ground, getTheme()));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        web.setWebViewClient(new Pages());
        web.setWebChromeClient(new Chooser());
        web.addJavascriptInterface(server == null ? new KeyBridge() : new Bridge(), "NadeemNative");
        setContentView(web);
        String url = state == null ? null : state.getString("url");
        web.loadUrl(url != null && url.startsWith(home) ? url : home);
    }

    private String readServer() {
        try {
            InputStream in = getAssets().open("server.txt");
            try {
                byte[] b = new byte[300];
                int n = in.read(b);
                String s = new String(b, 0, Math.max(n, 0), "UTF-8").trim();
                return s.startsWith("https://") ? s : null;
            } finally {
                in.close();
            }
        } catch (IOException e) {
            return null;
        }
    }

    private boolean ours(Uri u) {
        return "https".equals(u.getScheme()) && (HOST.equals(u.getHost())
                || (server != null && Uri.parse(server).getAuthority().equals(u.getAuthority())));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("url", web.getUrl());
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.NadeemBack ? NadeemBack() : null", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String handled) {
                if ("true".equals(handled)) return;
                // null: صفحة خارج المحادثة مثل سياسة الخصوصية
                if ("null".equals(handled) && web.canGoBack()) web.goBack();
                else moveTaskToBack(true);
            }
        });
    }

    private void open(Uri uri) {
        String scheme = uri.getScheme();
        if (!"https".equals(scheme) && !"http".equals(scheme) && !"mailto".equals(scheme)) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException e) {
            Log.w("Nadeem", "no app for link");
        }
    }

    /** يقدّم ملفات الواجهة من داخل التطبيق، ويفتح أي رابط خارجي في المتصفح. */
    private class Pages extends WebViewClient {
        // بلا @Override: أُضيفت في API 24 ونبني على 23، والنظام يستدعيها لأن الحد الأدنى 24
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            if ("nadeem".equals(r.getUrl().getScheme())) { // زر «حاول مرة ثانية» في offline.html
                web.loadUrl(home);
                return true;
            }
            if (ours(r.getUrl())) return false;
            open(r.getUrl());
            return true;
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onReceivedError(WebView v, int code, String text, String url) { // للصفحة الرئيسية فقط
            if (server != null && url != null && url.startsWith(home)) v.loadUrl(HOME + "offline.html");
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if (!HOST.equals(u.getHost())) return null;
            String path = u.getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) path = "/index.html";
            Map<String, String> h = new HashMap<String, String>();
            h.put("Content-Security-Policy", CSP);
            h.put("X-Content-Type-Options", "nosniff");
            h.put("Cache-Control", "no-cache");
            try {
                InputStream in = getAssets().open("www" + path);
                String type = type(path);
                return new WebResourceResponse(type, type.startsWith("text/") ? "utf-8" : null, 200, "OK", h, in);
            } catch (IOException e) {
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", h, new ByteArrayInputStream(new byte[0]));
            }
        }

        private String type(String p) {
            if (p.endsWith(".html")) return "text/html";
            if (p.endsWith(".js")) return "text/javascript";
            if (p.endsWith(".css")) return "text/css";
            if (p.endsWith(".svg")) return "image/svg+xml";
            if (p.endsWith(".png")) return "image/png";
            if (p.endsWith(".woff2")) return "font/woff2";
            return "application/octet-stream";
        }
    }

    private class Chooser extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> done, FileChooserParams p) {
            if (picking != null) picking.onReceiveValue(null);
            picking = done;
            Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf", "text/*", "application/json"})
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try {
                startActivityForResult(i, PICK);
            } catch (ActivityNotFoundException e) {
                picking = null;
                return false;
            }
            return true;
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK && picking != null) {
            ArrayList<Uri> uris = new ArrayList<Uri>();
            if (result == RESULT_OK && data != null) {
                ClipData c = data.getClipData();
                if (c != null) for (int i = 0; i < c.getItemCount(); i++) uris.add(c.getItemAt(i).getUri());
                else if (data.getData() != null) uris.add(data.getData());
            }
            picking.onReceiveValue(uris.isEmpty() ? null : uris.toArray(new Uri[0]));
            picking = null;
        }
        if (request == SPEECH) {
            ArrayList<String> said = result == RESULT_OK && data != null ? data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS) : null;
            heard(said == null || said.isEmpty() ? "" : said.get(0));
        }
    }

    private void heard(String text) {
        web.evaluateJavascript("(window.NadeemLocal || window.NadeemHost).onSpeech(" + (text == null ? "null" : JSONObject.quote(text)) + ")", null);
    }

    /** ما تستدعيه الواجهة. لا تُحمَّل في هذا العارض أي صفحة خارجية، فلا يصل إليه غيرها. */
    private class KeyBridge extends Bridge {
        @JavascriptInterface
        public String getKey() {
            return Vault.read(MainActivity.this);
        }

        @JavascriptInterface
        public boolean setKey(String key) {
            return Vault.write(MainActivity.this, key);
        }
    }

    private class Bridge {
        @JavascriptInterface
        public void copy(final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    ((ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("نديم", text));
                }
            });
        }

        @JavascriptInterface
        public void listen() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-SA");
                    try {
                        startActivityForResult(i, SPEECH);
                    } catch (ActivityNotFoundException e) {
                        heard(null);
                    }
                }
            });
        }
    }

    /** يحفظ المفتاح مشفرًا بمفتاح AES لا يغادر مخزن مفاتيح أندرويد. */
    private static class Vault {
        private static final String ALIAS = "nadeem";

        private static SharedPreferences prefs(Context c) {
            return c.getSharedPreferences("vault", Context.MODE_PRIVATE);
        }

        private static SecretKey secret() throws Exception {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            return g.generateKey();
        }

        static synchronized boolean write(Context c, String key) {
            if (key == null || key.isEmpty()) return prefs(c).edit().clear().commit();
            try {
                Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
                x.init(Cipher.ENCRYPT_MODE, secret());
                String iv = Base64.encodeToString(x.getIV(), Base64.NO_WRAP);
                String body = Base64.encodeToString(x.doFinal(key.getBytes("UTF-8")), Base64.NO_WRAP);
                return prefs(c).edit().putString("iv", iv).putString("key", body).commit();
            } catch (Exception e) {
                Log.e("Nadeem", "vault write", e);
                return false;
            }
        }

        static synchronized String read(Context c) {
            String iv = prefs(c).getString("iv", null), body = prefs(c).getString("key", null);
            if (iv == null || body == null) return "";
            try {
                Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
                x.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
                return new String(x.doFinal(Base64.decode(body, Base64.NO_WRAP)), "UTF-8");
            } catch (Exception e) {
                Log.e("Nadeem", "vault read", e);
                return "";
            }
        }
    }
}
