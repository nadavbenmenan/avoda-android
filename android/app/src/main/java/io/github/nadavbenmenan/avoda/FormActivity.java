package io.github.nadavbenmenan.avoda;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;

/**
 * טופס הגשה בתוך האפליקציה (מ-v7): דף המשרה נפתח כאן ולא בכרום. בכל טעינת דף רץ הסקריפט מהליבה
 * (formFillJs) שממלא שם, מייל, טלפון ומצרף את קו"ח. נדב בודק ולוחץ שליחה בעצמו.
 * כשהטופס נשלח (submit) הסקריפט קורא ל-AvodaForm.submitted(), ובסגירה חוזר submitted לדף.
 * אם צירוף הקובץ בסקריפט לא הצליח, לחיצה על שדה הקובץ מצרפת את קו"ח מיד (בלי בורר).
 */
public class FormActivity extends Activity {
    static final int PICK = 41;
    WebView web;
    TextView status;
    String script = "";
    File cv;
    volatile boolean submitted = false;
    ValueCallback<Uri[]> pending;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        String url = in.getStringExtra("url");
        try { script = PhonePlugin.readAll(new File(in.getStringExtra("script"))); } catch (Exception e) { script = ""; }
        String cvPath = in.getStringExtra("cv");
        cv = cvPath != null && !cvPath.isEmpty() ? new File(cvPath) : null;
        if (cv != null && !cv.exists()) cv = null;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#14532D"));
        int p = (int) (8 * getResources().getDisplayMetrics().density);
        bar.setPadding(p, p, p, p);
        bar.setLayoutDirection(android.view.View.LAYOUT_DIRECTION_RTL);
        Button close = new Button(this);
        close.setText("✕ סגירה");
        close.setOnClickListener(v -> done());
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(14);
        status.setPadding(p, 0, p, 0);
        status.setText("📝 ממלא את הטופס…");
        Button chrome = new Button(this);
        chrome.setText("🌐 כרום");
        chrome.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(web.getUrl() != null ? web.getUrl() : url))); } catch (Exception e) { }
        });
        bar.addView(close);
        bar.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(chrome);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        web.addJavascriptInterface(new Bridge(), "AvodaForm");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String sc = r.getUrl().getScheme();
                if ("http".equals(sc) || "https".equals(sc)) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception e) { }
                return true;
            }
            @Override
            public void onPageFinished(WebView v, String u) {
                if (!script.isEmpty()) v.evaluateJavascript(script, null);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams prm) {
                if (pending != null) pending.onReceiveValue(null);
                pending = null;
                if (cv != null) {
                    try {
                        Uri u = FileProvider.getUriForFile(FormActivity.this, getPackageName() + ".fileprovider", cv);
                        cb.onReceiveValue(new Uri[]{u});
                        return true;
                    } catch (Exception e) { }
                }
                pending = cb;
                try { startActivityForResult(prm.createIntent(), PICK); } catch (Exception e) { pending = null; cb.onReceiveValue(null); }
                return true;
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        web.loadUrl(url);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK && pending != null) {
            pending.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            pending = null;
        }
    }

    class Bridge {
        @JavascriptInterface
        public void submitted() {
            submitted = true;
            runOnUiThread(() -> status.setText("✓ נשלח"));
        }
        @JavascriptInterface
        public void filled(String what) {
            if (submitted) return;
            runOnUiThread(() -> status.setText(what == null || what.isEmpty() ? "📝 לא נמצאו שדות למילוי" : "✓ מולא: " + names(what) + ". לבדוק וללחוץ שליחה"));
        }
    }

    static String names(String what) {
        StringBuilder sb = new StringBuilder();
        for (String k : what.split(",")) {
            String n = "first".equals(k) ? "שם פרטי" : "last".equals(k) ? "שם משפחה" : "full".equals(k) ? "שם" : "email".equals(k) ? "מייל" : "phone".equals(k) ? "טלפון" : "cv".equals(k) ? "קו\"ח" : k;
            if (sb.length() > 0) sb.append(", ");
            sb.append(n);
        }
        return sb.toString();
    }

    void done() {
        Intent r = new Intent();
        r.putExtra("submitted", submitted);
        setResult(RESULT_OK, r);
        finish();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else done();
    }

    @Override
    protected void onDestroy() {
        if (web != null) { web.destroy(); web = null; }
        super.onDestroy();
    }

    /** שמירת קו"ח מ-base64 לקובץ במטמון (לבורר הקבצים של הטופס) */
    static File writeCv(File dir, String name, String b64) throws Exception {
        dir.mkdirs();
        for (File old : dir.listFiles() != null ? dir.listFiles() : new File[0]) old.delete();
        File f = new File(dir, name.replaceAll("[\\\\/:*?\"<>|]", "_"));
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(Base64.decode(b64, Base64.DEFAULT)); }
        return f;
    }
}
