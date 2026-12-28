package com.yejun.onembps;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Locale;

/**
 * 1Mbps 브라우저 — a slim Android WebView browser with a one-tap
 * "1M ON / 1M OFF" low-quality mode for 1 Mbps QoS connections.
 *
 * Pure framework Java (no AndroidX) so the GitHub Actions build stays
 * dependency-free and reliable.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "onembps_prefs";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PRESET = "preset";
    private static final String HOME_URL = "file:///android_asset/home.html";
    private static final int REQ_FILE_CHOOSER = 1001;

    private static final String[] PRESET_NAMES = {"144p", "240p", "360p", "480p"};
    private static final String[] PRESET_NOTES = {"~300k", "~500k", "~850k", "~1.2M"};
    private static final int[] PRESET_HEIGHT = {144, 240, 360, 480};
    private static final int[] PRESET_BPS = {300000, 500000, 850000, 1200000};

    private SharedPreferences prefs;
    private boolean enabled = true;
    private int presetIndex = 2;

    private WebView webView;
    private EditText urlBar;
    private TextView btnToggle;
    private TextView btnQuality;
    private TextView txtBadge;
    private ProgressBar progressBar;
    private View mainContent;
    private FrameLayout fullscreenContainer;

    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private ValueCallback<Uri[]> filePathCallback;

    private String filterScript = "";
    private boolean pageIsError = false;
    private String lastFailedUrl = null;
    private String currentUrl = HOME_URL;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean badgePolling = false;

    private final Runnable badgePoller = new Runnable() {
        @Override
        public void run() {
            if (!badgePolling || webView == null) return;
            pollFilterCount();
            handler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        enabled = prefs.getBoolean(KEY_ENABLED, true);
        presetIndex = prefs.getInt(KEY_PRESET, 2);
        if (presetIndex < 0 || presetIndex >= PRESET_NAMES.length) presetIndex = 2;

        mainContent = findViewById(R.id.mainContent);
        fullscreenContainer = findViewById(R.id.fullscreenContainer);
        webView = findViewById(R.id.webView);
        urlBar = findViewById(R.id.urlBar);
        btnToggle = findViewById(R.id.btnToggle);
        btnQuality = findViewById(R.id.btnQuality);
        txtBadge = findViewById(R.id.txtBadge);
        progressBar = findViewById(R.id.progressBar);

        filterScript = loadAsset("filter.js");
        if (TextUtils.isEmpty(filterScript)) filterScript = "";

        setupWebView();
        setupListeners();
        updateUi();

        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(HOME_URL);
        }
    }

    private void setupWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(true);
        s.setUserAgentString(s.getUserAgentString() + " OneMbBrowser/1.0");

        webView.setBackgroundColor(0xFF0B1220);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(true);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (url != null) currentUrl = url;
                if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                    pageIsError = false;
                }
                updateUrlBar(url);
                progressBar.setVisibility(View.VISIBLE);
                progressBar.setProgress(0);
                injectFilter(view);
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                super.onPageCommitVisible(view, url);
                injectFilter(view);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (!pageIsError) {
                    injectFilter(view);
                }
                progressBar.setVisibility(View.GONE);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return false;
                return handleUrlLoading(request.getUrl().toString());
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame() && request.getUrl() != null) {
                    int code = 0;
                    String desc = "네트워크 오류";
                    try {
                        code = error.getErrorCode();
                        desc = String.valueOf(error.getDescription());
                    } catch (Exception ignored) {}
                    showErrorPage(request.getUrl().toString(), code, desc);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    try { callback.onCustomViewHidden(); } catch (Exception ignored) {}
                    return;
                }
                customView = view;
                customViewCallback = callback;
                if (view.getParent() instanceof ViewGroup) {
                    ((ViewGroup) view.getParent()).removeView(view);
                }
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                fullscreenContainer.addView(view, lp);
                fullscreenContainer.setVisibility(View.VISIBLE);
                mainContent.setVisibility(View.GONE);
                try {
                    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                } catch (Exception ignored) {}
                enterImmersive();
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }

            @Override
            public void onHideCustomView() {
                exitFullscreen();
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams fileChooserParams) {
                if (filePathCallback != null) {
                    try { filePathCallback.onReceiveValue(null); } catch (Exception ignored) {}
                }
                filePathCallback = callback;
                try {
                    Intent intent = fileChooserParams.createIntent();
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
            }
        });
    }

    private void setupListeners() {
        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                }
            }
        });

        findViewById(R.id.btnHome).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideKeyboard();
                urlBar.clearFocus();
                if (webView != null) {
                    pageIsError = false;
                    webView.loadUrl(HOME_URL);
                }
            }
        });

        findViewById(R.id.btnRefresh).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                reloadPage();
            }
        });

        urlBar.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_GO
                        || actionId == EditorInfo.IME_ACTION_DONE
                        || actionId == EditorInfo.IME_ACTION_SEND
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    navigateFromInput();
                    return true;
                }
                return false;
            }
        });

        urlBar.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int keyCode, KeyEvent event) {
                if (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                        && (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                    navigateFromInput();
                    return true;
                }
                return false;
            }
        });

        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMode();
            }
        });

        btnQuality.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleQuality();
            }
        });
    }

    // ---------- 1M mode controls ----------

    private void updateUi() {
        if (enabled) {
            btnToggle.setText("1M ON");
            btnToggle.setBackgroundResource(R.drawable.bg_toggle_on);
            btnToggle.setTextColor(0xFFFFFFFF);
        } else {
            btnToggle.setText("1M OFF");
            btnToggle.setBackgroundResource(R.drawable.bg_toggle_off);
            btnToggle.setTextColor(0xFFE2E8F0);
        }
        String name = PRESET_NAMES[presetIndex];
        btnQuality.setText(name + " · " + PRESET_NOTES[presetIndex]);
        btnQuality.setAlpha(enabled ? 1f : 0.55f);
        btnQuality.setContentDescription("화질 프리셋 " + name + " (" + PRESET_NOTES[presetIndex] + "), 탭하여 변경");
        txtBadge.setTextColor(enabled ? getColor(R.color.accent_mint) : getColor(R.color.text_muted));
    }

    private void persist() {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).putInt(KEY_PRESET, presetIndex).apply();
    }

    private void toggleMode() {
        enabled = !enabled;
        persist();
        updateUi();
        pushSettings();
        if (enabled) {
            toast("1Mbps 모드 켜짐 (" + PRESET_NAMES[presetIndex] + ") — 적용을 위해 새로고침합니다");
        } else {
            toast("1Mbps 모드 꺼짐 — 원본 화질로 새로고침합니다");
        }
        reloadPage();
    }

    private void cycleQuality() {
        presetIndex = (presetIndex + 1) % PRESET_NAMES.length;
        persist();
        updateUi();
        pushSettings();
        String msg = "화질 프리셋: " + PRESET_NAMES[presetIndex] + " (" + PRESET_NOTES[presetIndex] + ")";
        if (enabled) {
            toast(msg + " — 새로고침합니다");
            reloadPage();
        } else {
            toast(msg + " 저장됨 (1M OFF 상태)");
        }
    }

    private void reloadPage() {
        if (webView == null) return;
        if (pageIsError && lastFailedUrl != null) {
            pageIsError = false;
            webView.loadUrl(lastFailedUrl);
            return;
        }
        String u = webView.getUrl();
        if (u == null || u.equals("about:blank")) {
            webView.loadUrl(currentUrl != null ? currentUrl : HOME_URL);
        } else {
            webView.reload();
        }
    }

    /** Calls window.__ONEMBPS_SET__(enabled, height, maxBps) right away. */
    private void pushSettings() {
        if (webView == null) return;
        String args = (enabled ? "true" : "false") + ", " + PRESET_HEIGHT[presetIndex] + ", " + PRESET_BPS[presetIndex];
        String js = "(function(){try{\n"
                + "if (typeof window.__ONEMBPS_SET__ !== 'function') {\n"
                + filterScript
                + "\n}\n"
                + "if (typeof window.__ONEMBPS_SET__ === 'function') { window.__ONEMBPS_SET__(" + args + "); }\n"
                + "}catch(e){}})();";
        webView.evaluateJavascript(js, null);
    }

    /** Injects filter.js into the page (fail-safe wrapped) and applies the current settings. */
    private void injectFilter(WebView view) {
        if (view == null) return;
        String args = (enabled ? "true" : "false") + ", " + PRESET_HEIGHT[presetIndex] + ", " + PRESET_BPS[presetIndex];
        String js = "(function(){try{\n"
                + "if (typeof window.__ONEMBPS_SET__ !== 'function') {\n"
                + filterScript
                + "\n}\n"
                + "if (typeof window.__ONEMBPS_SET__ === 'function') { window.__ONEMBPS_SET__(" + args + "); }\n"
                + "}catch(e){}})();";
        view.evaluateJavascript(js, null);
    }

    private void pollFilterCount() {
        if (webView == null) return;
        webView.evaluateJavascript(
                "(function(){try{return String(window.__ONEMBPS_COUNT__||0);}catch(e){return '0';}})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (txtBadge == null) return;
                        String v = value == null ? "0" : value.trim();
                        if (v.startsWith("\"") && v.endsWith("\"") && v.length() >= 2) {
                            v = v.substring(1, v.length() - 1);
                        }
                        int n = 0;
                        try { n = Integer.parseInt(v); } catch (Exception ignored) {}
                        txtBadge.setText("필터 " + n + "회");
                        txtBadge.setTextColor(getColor(n > 0 ? R.color.accent_mint : R.color.text_muted));
                    }
                });
    }

    // ---------- navigation ----------

    private void navigateFromInput() {
        String input = urlBar.getText() == null ? "" : urlBar.getText().toString().trim();
        if (input.isEmpty()) return;
        String url = normalizeInput(input);
        hideKeyboard();
        urlBar.clearFocus();
        if (webView != null) {
            pageIsError = false;
            webView.loadUrl(url);
        }
    }

    private String normalizeInput(String input) {
        String s = input == null ? "" : input.trim();
        if (s.isEmpty()) return HOME_URL;
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("file://") || lower.startsWith("about:")) {
            return s;
        }
        if (looksLikeDomain(s)) {
            return "https://" + s;
        }
        try {
            return "https://www.google.com/search?q=" + URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return "https://www.google.com/search?q=" + s;
        }
    }

    private boolean looksLikeDomain(String s) {
        if (s == null || s.isEmpty()) return false;
        if (s.indexOf(' ') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\t') >= 0) return false;
        String host = s;
        int slash = host.indexOf('/');
        if (slash >= 0) host = host.substring(0, slash);
        int q = host.indexOf('?');
        if (q >= 0) host = host.substring(0, q);
        int h = host.indexOf('#');
        if (h >= 0) host = host.substring(0, h);
        int c = host.indexOf(':');
        if (c >= 0) host = host.substring(0, c);
        if (host.equalsIgnoreCase("localhost")) return true;
        if (host.startsWith(".") || host.endsWith(".") || host.startsWith("-") || host.endsWith("-")) return false;
        int lastDot = host.lastIndexOf('.');
        if (lastDot <= 0 || lastDot >= host.length() - 2) return false;
        for (int i = 0; i < host.length(); i++) {
            char ch = host.charAt(i);
            if (!(Character.isLetterOrDigit(ch) || ch == '.' || ch == '-' || ch == '_')) return false;
        }
        String tld = host.substring(lastDot + 1);
        for (int i = 0; i < tld.length(); i++) {
            if (!Character.isLetter(tld.charAt(i))) return false;
        }
        return true;
    }

    private void updateUrlBar(String url) {
        if (url == null || urlBar == null) return;
        if (url.startsWith("http://") || url.startsWith("https://")) {
            if (!urlBar.hasFocus()) urlBar.setText(url);
        } else if (url.startsWith("file:///android_asset/")) {
            if (url.equals(HOME_URL) && !urlBar.hasFocus()) {
                urlBar.setText("");
                urlBar.setHint("URL 또는 검색어");
            }
        }
    }

    /** @return true if the URL was handled outside of this WebView. */
    private boolean handleUrlLoading(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("file:///android_asset/")
                || lower.startsWith("about:") || lower.startsWith("javascript:")
                || lower.startsWith("data:") || lower.startsWith("blob:")) {
            return false; // load inside the WebView
        }
        if (lower.startsWith("intent:")) {
            try {
                Intent intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
                intent.setComponent(null);
                startActivity(intent);
            } catch (Exception e) {
                toast("이 링크를 열 수 있는 앱이 없어요");
            }
            return true;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast("이 링크를 열 수 있는 앱이 없어요");
        } catch (Exception e) {
            toast("이 링크를 열 수 없어요");
        }
        return true;
    }

    // ---------- error page ----------

    private void showErrorPage(String url, int code, String description) {
        if (url == null) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        if (pageIsError && url.equals(lastFailedUrl)) return;
        pageIsError = true;
        lastFailedUrl = url;

        String safeUrl = escapeHtml(url);
        String safeDesc = escapeHtml(description == null ? "" : description);

        String html = "<!doctype html><html lang=\"ko\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<style>"
                + "*{box-sizing:border-box}html,body{margin:0;padding:0}"
                + "body{min-height:100vh;display:flex;align-items:center;justify-content:center;"
                + "background:radial-gradient(700px 420px at 15% 0%,rgba(99,102,241,.28),transparent 60%),"
                + "radial-gradient(600px 420px at 100% 30%,rgba(16,185,129,.18),transparent 60%),#0b1220;"
                + "color:#f1f5f9;font-family:-apple-system,BlinkMacSystemFont,'Noto Sans KR',Roboto,sans-serif;padding:22px}"
                + ".card{width:100%;max-width:440px;padding:26px 22px;border-radius:22px;"
                + "background:rgba(255,255,255,.05);border:1px solid rgba(255,255,255,.09);text-align:center}"
                + ".ic{width:58px;height:58px;margin:0 auto 14px;border-radius:18px;display:flex;align-items:center;"
                + "justify-content:center;font-size:28px;background:linear-gradient(135deg,#6366f1,#10b981)}"
                + "h1{font-size:19px;margin:0 0 8px;letter-spacing:-.01em}"
                + ".desc{font-size:13.5px;color:#94a3b8;margin:0 0 4px}"
                + ".url{font-size:12px;color:#64748b;word-break:break-all;margin:0 0 18px}"
                + ".btn{display:inline-block;padding:12px 26px;border-radius:14px;text-decoration:none;"
                + "font-weight:800;font-size:14.5px;color:#fff;background:linear-gradient(135deg,#10b981,#059669);"
                + "box-shadow:0 8px 20px rgba(16,185,129,.32)}"
                + ".tip{margin:18px 0 0;font-size:12.5px;color:#94a3b8;line-height:1.6}"
                + ".tip b{color:#6ee7b7}"
                + "</style></head><body>"
                + "<div class=\"card\"><div class=\"ic\">⚡</div>"
                + "<h1>페이지를 불러오지 못했어요</h1>"
                + "<p class=\"desc\">" + safeDesc + " (" + code + ")</p>"
                + "<p class=\"url\">" + safeUrl + "</p>"
                + "<a class=\"btn\" href=\"" + safeUrl + "\">다시 시도</a>"
                + "<p class=\"tip\">네트워크가 느리거나 끊겼을 수 있어요.<br>"
                + "1Mbps 모드는 상단 <b>1M ON</b> 버튼으로 켜고 끌 수 있어요.</p>"
                + "</div></body></html>";
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    // ---------- fullscreen / immersive ----------

    private void exitFullscreen() {
        if (customView == null) return;
        try {
            fullscreenContainer.removeView(customView);
        } catch (Exception ignored) {}
        customView = null;
        fullscreenContainer.setVisibility(View.GONE);
        mainContent.setVisibility(View.VISIBLE);
        try {
            if (customViewCallback != null) customViewCallback.onCustomViewHidden();
        } catch (Exception ignored) {}
        customViewCallback = null;
        try {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        } catch (Exception ignored) {}
        exitImmersive();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void enterImmersive() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            View decor = window.getDecorView();
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private void exitImmersive() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(true);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            }
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    // ---------- helpers ----------

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && urlBar != null) {
                imm.hideSoftInputFromWindow(urlBar.getWindowToken(), 0);
            }
        } catch (Exception ignored) {}
    }

    private void toast(String msg) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {}
    }

    private String loadAsset(String name) {
        InputStream in = null;
        try {
            in = getAssets().open(name);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
            }
            return bo.toString("UTF-8");
        } catch (IOException e) {
            return "";
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) {}
            }
        }
    }

    // ---------- lifecycle ----------

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        badgePolling = true;
        handler.removeCallbacks(badgePoller);
        handler.postDelayed(badgePoller, 800);
    }

    @Override
    protected void onPause() {
        badgePolling = false;
        handler.removeCallbacks(badgePoller);
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            exitFullscreen();
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && customView != null) {
            enterImmersive();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE_CHOOSER) {
            if (filePathCallback == null) return;
            Uri[] result = null;
            try {
                if (resultCode == RESULT_OK && data != null) {
                    if (data.getData() != null) {
                        result = new Uri[]{data.getData()};
                    } else if (data.getClipData() != null) {
                        int n = data.getClipData().getItemCount();
                        result = new Uri[n];
                        for (int i = 0; i < n; i++) {
                            result[i] = data.getClipData().getItemAt(i).getUri();
                        }
                    }
                }
            } catch (Exception ignored) {}
            try {
                filePathCallback.onReceiveValue(result);
            } catch (Exception ignored) {}
            filePathCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onDestroy() {
        badgePolling = false;
        handler.removeCallbacksAndMessages(null);
        if (webView != null) {
            try {
                ViewGroup parent = (ViewGroup) webView.getParent();
                if (parent != null) parent.removeView(webView);
                webView.stopLoading();
                webView.setWebChromeClient(null);
                webView.setWebViewClient(null);
                webView.destroy();
            } catch (Exception ignored) {}
            webView = null;
        }
        super.onDestroy();
    }
}
