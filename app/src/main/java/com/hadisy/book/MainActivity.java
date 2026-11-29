package com.hadisy.book;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.Html;
import android.util.Base64;
import android.view.HapticFeedbackConstants;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    WebView w;
    ValueCallback<Uri[]> fileCb;
    static final int REQ_FILE = 101;
    static final String HOST = "appassets.androidplatform.net";

    static String stripHtml(String html) {
        if (html == null) return "";
        String pre = html
            .replaceAll("(?i)<br\\s*/?>", "\n")
            .replaceAll("(?i)</p>", "\n")
            .replaceAll("(?i)</div>", "\n");
        String txt;
        if (Build.VERSION.SDK_INT >= 24) {
            txt = Html.fromHtml(pre, Html.FROM_HTML_MODE_LEGACY).toString();
        } else {
            txt = Html.fromHtml(pre).toString();
        }
        return txt.replace('\u00A0', ' ')
            .replaceAll("[ \\t]+", " ")
            .replaceAll("\\n\\s*\\n+", "\n")
            .trim();
    }

    static String httpGet(String urlStr) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(10000);
        c.setReadTimeout(12000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
        c.setRequestProperty("Accept", "application/json");
        int code = c.getResponseCode();
        int redir = 0;
        while ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && redir++ < 4) {
            String loc = c.getHeaderField("Location");
            c.disconnect();
            c = (HttpURLConnection) new URL(loc).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
            code = c.getResponseCode();
        }
        if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }

    static void fetchWpSource(String baseUrl, String siteLabel, String encodedQ, JSONArray out) {
        try {
            String json = httpGet(baseUrl + "/wp-json/wp/v2/posts?search=" + encodedQ + "&per_page=8&_fields=title,content,excerpt,link");
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject p = arr.getJSONObject(i);
                String title = stripHtml(p.optJSONObject("title") != null ? p.getJSONObject("title").optString("rendered", "") : "");
                String content = stripHtml(p.optJSONObject("content") != null ? p.getJSONObject("content").optString("rendered", "") : "");
                if (content.length() < 30) {
                    content = stripHtml(p.optJSONObject("excerpt") != null ? p.getJSONObject("excerpt").optString("rendered", "") : "");
                }
                if (content.length() > 1800) content = content.substring(0, 1800) + "…";
                String link = p.optString("link", "");
                if (content.length() > 15) {
                    JSONObject item = new JSONObject();
                    item.put("title", title);
                    item.put("text", content);
                    item.put("link", link);
                    item.put("site", siteLabel);
                    out.put(item);
                }
            }
        } catch (Exception ignored) {}
    }

    class Bridge {
        @JavascriptInterface public void exit() { runOnUiThread(() -> finish()); }
        @JavascriptInterface public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return ""; }
        }
        @JavascriptInterface public int versionCode() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (Exception e) { return 0; }
        }
        @JavascriptInterface public void copy(String t) {
            ClipboardManager c = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            c.setPrimaryClip(ClipData.newPlainText("text", t));
        }
        @JavascriptInterface public void tick() {
            runOnUiThread(() -> {
                if (w != null) w.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            });
        }
        @JavascriptInterface public void openUrl(String url) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    startActivity(i);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
        }
        @JavascriptInterface public void webSearch(String query, String cbId) {
            new Thread(() -> {
                JSONObject res = new JSONObject();
                JSONArray items = new JSONArray();
                try {
                    String enc = URLEncoder.encode(query, "UTF-8");
                    fetchWpSource("https://hadis.uk", "hadis.uk", enc, items);
                    if (items.length() < 4) {
                        fetchWpSource("https://hadis.info", "hadis.info", enc, items);
                    }
                    res.put("ok", true);
                    res.put("items", items);
                } catch (Exception e) {
                    try {
                        res.put("ok", false);
                        res.put("err", String.valueOf(e.getMessage()));
                        res.put("items", items);
                    } catch (Exception ignored) {}
                }
                final String b64 = Base64.encodeToString(res.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                final String safeId = cbId.replaceAll("[^a-zA-Z0-9_]", "");
                runOnUiThread(() -> {
                    if (w != null) w.evaluateJavascript("window.__webRes&&window.__webRes('" + safeId + "','" + b64 + "')", null);
                });
            }).start();
        }
        @JavascriptInterface public void share(String t) {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, t);
                startActivity(Intent.createChooser(i, "Поделиться хадисом"));
            });
        }
        @JavascriptInterface public void shareImage(String dataUrl) {
            runOnUiThread(() -> {
                try {
                    String b64 = dataUrl.contains(",") ? dataUrl.substring(dataUrl.indexOf(",") + 1) : dataUrl;
                    byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Images.Media.DISPLAY_NAME, "hadis_" + System.currentTimeMillis() + ".png");
                    cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    if (Build.VERSION.SDK_INT >= 29) {
                        cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Hadisy");
                    }
                    Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                            if (os != null) os.write(bytes);
                        }
                        Intent i = new Intent(Intent.ACTION_SEND);
                        i.setType("image/png");
                        i.putExtra(Intent.EXTRA_STREAM, uri);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "Поделиться карточкой"));
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
        }
        @JavascriptInterface public void pushPurge(String repo, String token, String jsonPayload, String cbId) {
            new Thread(() -> {
                JSONObject res = new JSONObject();
                try {
                    String apiUrl = "https://api.github.com/repos/" + repo + "/contents/tools/purge_list.json";
                    String sha = null;
                    try {
                        URL u0 = new URL(apiUrl);
                        HttpURLConnection c0 = (HttpURLConnection) u0.openConnection();
                        c0.setConnectTimeout(10000);
                        c0.setReadTimeout(12000);
                        c0.setRequestProperty("Authorization", "Bearer " + token);
                        c0.setRequestProperty("Accept", "application/vnd.github+json");
                        c0.setRequestProperty("User-Agent", "HadisApp");
                        if (c0.getResponseCode() == 200) {
                            StringBuilder sb0 = new StringBuilder();
                            try (BufferedReader br0 = new BufferedReader(new InputStreamReader(c0.getInputStream(), StandardCharsets.UTF_8))) {
                                String ln;
                                while ((ln = br0.readLine()) != null) sb0.append(ln);
                            }
                            sha = new JSONObject(sb0.toString()).optString("sha", null);
                        }
                        c0.disconnect();
                    } catch (Exception ignored) {}

                    JSONObject body = new JSONObject();
                    body.put("message", "Purge list from app");
                    body.put("content", Base64.encodeToString(jsonPayload.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
                    if (sha != null && !sha.isEmpty()) body.put("sha", sha);

                    URL u = new URL(apiUrl);
                    HttpURLConnection c = (HttpURLConnection) u.openConnection();
                    c.setRequestMethod("PUT");
                    c.setDoOutput(true);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("Authorization", "Bearer " + token);
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    c.setRequestProperty("User-Agent", "HadisApp");
                    byte[] outBytes = body.toString().getBytes(StandardCharsets.UTF_8);
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(outBytes);
                    }
                    int code = c.getResponseCode();
                    if (code >= 200 && code < 300) {
                        res.put("ok", true);
                    } else {
                        String errTxt = "HTTP " + code;
                        try (InputStream es = c.getErrorStream()) {
                            if (es != null) {
                                StringBuilder esb = new StringBuilder();
                                try (BufferedReader ebr = new BufferedReader(new InputStreamReader(es, StandardCharsets.UTF_8))) {
                                    String ln;
                                    while ((ln = ebr.readLine()) != null) esb.append(ln);
                                }
                                String msg = new JSONObject(esb.toString()).optString("message", "");
                                if (!msg.isEmpty()) errTxt += ": " + msg;
                            }
                        } catch (Exception ignored) {}
                        res.put("ok", false);
                        res.put("err", errTxt);
                    }
                    c.disconnect();
                } catch (Exception e) {
                    try {
                        res.put("ok", false);
                        res.put("err", String.valueOf(e.getMessage()));
                    } catch (Exception ignored) {}
                }
                final String b64 = Base64.encodeToString(res.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                final String safeId = cbId.replaceAll("[^a-zA-Z0-9_]", "");
                runOnUiThread(() -> {
                    if (w != null) w.evaluateJavascript("window.__purgeRes&&window.__purgeRes('" + safeId + "','" + b64 + "')", null);
                });
            }).start();
        }
        @JavascriptInterface public void checkUpdate(String repo, String cbId) {
            new Thread(() -> {
                JSONObject res = new JSONObject();
                try {
                    String body;
                    try {
                        body = httpGet("https://api.github.com/repos/" + repo + "/releases/latest");
                    } catch (Exception e1) {
                        String arrStr = httpGet("https://api.github.com/repos/" + repo + "/releases?per_page=1");
                        JSONArray arr = new JSONArray(arrStr);
                        if (arr.length() == 0) throw new Exception("Релизы не найдены");
                        body = arr.getJSONObject(0).toString();
                    }
                    res.put("ok", true);
                    res.put("data", new JSONObject(body));
                } catch (Exception e) {
                    try {
                        res.put("ok", false);
                        res.put("err", String.valueOf(e.getMessage()));
                    } catch (Exception ignored) {}
                }
                final String b64 = Base64.encodeToString(res.toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                final String safeId = cbId.replaceAll("[^a-zA-Z0-9_]", "");
                runOnUiThread(() -> {
                    if (w != null) w.evaluateJavascript("window.__updRes&&window.__updRes('" + safeId + "','" + b64 + "')", null);
                });
            }).start();
        }
        @JavascriptInterface public void installUpdate(String apkUrl) {
            new Thread(() -> {
                try {
                    URL url = new URL(apkUrl);
                    HttpURLConnection c = (HttpURLConnection) url.openConnection();
                    c.setInstanceFollowRedirects(true);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    int code = c.getResponseCode();
                    int redir = 0;
                    while ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && redir++ < 5) {
                        String loc = c.getHeaderField("Location");
                        c.disconnect();
                        c = (HttpURLConnection) new URL(loc).openConnection();
                        c.setConnectTimeout(15000);
                        c.setReadTimeout(30000);
                        code = c.getResponseCode();
                    }
                    long total = c.getContentLengthLong();
                    File out = new File(getCacheDir(), "update.apk");
                    try (InputStream in = c.getInputStream(); FileOutputStream fos = new FileOutputStream(out)) {
                        byte[] buf = new byte[16384];
                        long got = 0;
                        int n, lastPct = -1;
                        while ((n = in.read(buf)) > 0) {
                            fos.write(buf, 0, n);
                            got += n;
                            if (total > 0) {
                                int pct = (int) (got * 100 / total);
                                if (pct != lastPct) {
                                    lastPct = pct;
                                    final int p = pct;
                                    runOnUiThread(() -> w.evaluateJavascript("window.__updProg&&window.__updProg(" + p + ")", null));
                                }
                            }
                        }
                    }
                    runOnUiThread(() -> {
                        w.evaluateJavascript("window.__updProg&&window.__updProg(100)", null);
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(Uri.parse("content://com.hadisy.book.apk/update.apk"), "application/vnd.android.package-archive");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    });
                } catch (Exception e) {
                    final String msg = String.valueOf(e.getMessage()).replace("'", "");
                    runOnUiThread(() -> w.evaluateJavascript("window.__updErr&&window.__updErr('" + msg + "')", null));
                }
            }).start();
        }
    }

    static String mime(String f) {
        if (f.endsWith(".html")) return "text/html";
        if (f.endsWith(".js")) return "text/javascript";
        if (f.endsWith(".wasm")) return "application/wasm";
        if (f.endsWith(".json")) return "application/json";
        return "application/octet-stream";
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        w.addJavascriptInterface(new Bridge(), "Android");
        w.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("text/*");
                i.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(Intent.createChooser(i, "Выберите текстовый файл"), REQ_FILE);
                    return true;
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
            }
        });
        w.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                String p = u.getPath();
                if (!HOST.equals(u.getHost()) || p == null || !p.startsWith("/assets/")) return null;
                String f = p.substring(8);
                try {
                    InputStream in = getAssets().open(f);
                    String m = mime(f);
                    Map<String, String> hdr = new HashMap<>();
                    hdr.put("Access-Control-Allow-Origin", "*");
                    return new WebResourceResponse(m, m.startsWith("text") ? "utf-8" : null, 200, "OK", hdr, in);
                } catch (Exception e) {
                    return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
                }
            }
        });
        setContentView(w);
        w.loadUrl("https://" + HOST + "/assets/index.html");
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_FILE && fileCb != null) {
            Uri[] out = (res == RESULT_OK && data != null && data.getData() != null) ? new Uri[]{data.getData()} : null;
            fileCb.onReceiveValue(out);
            fileCb = null;
        }
        super.onActivityResult(req, res, data);
    }

    @Override public void onBackPressed() {
        if (w == null) { finish(); return; }
        w.evaluateJavascript("window.__onBack ? window.__onBack() : history.back()", null);
    }
}