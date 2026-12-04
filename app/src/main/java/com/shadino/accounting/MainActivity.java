package com.shadino.accounting;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.view.Window;
import android.webkit.WebViewClient;

import java.io.OutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {

    private static final int REQ_OPEN = 11;   // pick backup file
    private static final int REQ_SAVE = 12;   // save backup / csv
    private static final String APP_URL = "file:///android_asset/www/index.html";

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;   // for <input type=file> (restore)
    private String pendingSaveName = null;       // backup / csv file name
    private String pendingSaveMime = null;
    private String pendingSaveData = null;       // base64 payload

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // dark status bar to match the app theme
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 21) {
            w.setStatusBarColor(Color.parseColor("#111111"));
        }

        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // localStorage = app database
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setTextZoom(100);                    // ignore system font scale, keep layout intact

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                // keep the app inside the WebView; only http(s) can jump out
                if (url.startsWith(APP_URL)) return false;
                if (url.startsWith("http")) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (Exception ignored) { }
                    return true;
                }
                return false;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            // <input type="file"> support for restoring backups
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(Intent.createChooser(i, "انتخاب فایل بکاپ"), REQ_OPEN);
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        web.addJavascriptInterface(new Bridge(), "ShadinoAndroid");
        web.loadUrl(APP_URL);

        requestSmsPermission();
    }

    private static final int REQ_SMS = 21;

    /** Ask the user once for the SMS permission (Android 6+). */
    private void requestSmsPermission() {
        if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission("android.permission.RECEIVE_SMS")
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(
                        new String[]{"android.permission.RECEIVE_SMS"}, REQ_SMS);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           String[] permissions, int[] results) {
        if (requestCode == REQ_SMS && results.length > 0
                && results[0] == PackageManager.PERMISSION_GRANTED) {
            // permission granted: SmsReceiver will now collect bank SMS
        }
    }

    /** JS bridge: window.ShadinoAndroid.saveFile(...) and SMS queue access */
    class Bridge {
        @JavascriptInterface
        public String getSmsQueue() {
            try {
                return getSharedPreferences("shadino_sms", MODE_PRIVATE)
                        .getString("queue", "[]");
            } catch (Exception e) {
                return "[]";
            }
        }

        @JavascriptInterface
        public void clearSmsQueue() {
            try {
                getSharedPreferences("shadino_sms", MODE_PRIVATE)
                        .edit().putString("queue", "[]").apply();
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void setSmsEnabled(String on) {
            try {
                getSharedPreferences("shadino_sms", MODE_PRIVATE)
                        .edit().putBoolean("enabled", "1".equals(on)).apply();
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void setSmsCfg(String sendersJson, String account) {
            try {
                getSharedPreferences("shadino_sms", MODE_PRIVATE).edit()
                        .putString("senders", sendersJson == null ? "[]" : sendersJson)
                        .putString("ac", account == null ? "" : account)
                        .apply();
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void removeSmsItem(String ts) {
            try {
                SharedPreferences sp =
                        getSharedPreferences("shadino_sms", MODE_PRIVATE);
                JSONArray q = new JSONArray(sp.getString("queue", "[]"));
                JSONArray nq = new JSONArray();
                for (int i = 0; i < q.length(); i++) {
                    JSONObject it = q.optJSONObject(i);
                    if (it == null || !String.valueOf(it.optLong("ts")).equals(ts)) {
                        nq.put(q.get(i));
                    }
                }
                sp.edit().putString("queue", nq.toString()).apply();
            } catch (Exception ignored) { }
        }
        @JavascriptInterface
        public void saveFile(String name, String mime, String base64) {
            if (name == null || name.isEmpty()) name = "shadino-backup.json";
            if (mime == null || mime.isEmpty()) mime = "application/json";
            pendingSaveName = name;
            pendingSaveMime = mime;
            pendingSaveData = base64;
            runOnUiThread(new Runnable() {
                @Override public void run() { launchSaver(); }
            });
        }
    }

    private void launchSaver() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(pendingSaveMime);
        i.putExtra(Intent.EXTRA_TITLE, pendingSaveName);
        try {
            startActivityForResult(i, REQ_SAVE);
        } catch (ActivityNotFoundException e) {
            toast("مدیر فایل روی این گوشی در دسترس نیست");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_OPEN) {
            Uri[] out = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                out = new Uri[]{ data.getData() };
            }
            if (fileCallback != null) {
                fileCallback.onReceiveValue(out);
                fileCallback = null;
            }
            return;
        }
        if (requestCode == REQ_SAVE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null
                    && pendingSaveData != null) {
                writeOut(data.getData(), pendingSaveData);
            }
            pendingSaveData = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    /** Decode base64 payload and write it to the user-chosen location. */
    private void writeOut(Uri dest, String base64) {
        try {
            byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
            OutputStream os = getContentResolver().openOutputStream(dest, "w");
            if (os != null) {
                os.write(bytes);
                os.flush();
                os.close();
            }
            toast("✅ فایل ذخیره شد");
        } catch (Exception e) {
            toast("ذخیره فایل انجام نشد");
        }
    }

    private void toast(String msg) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        // single-screen app: back minimizes instead of leaving the data view
        moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
