package cn.wordfolio.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private static final String PAGE = "https://appassets.androidplatform.net/assets/word-memory.html";
    private static final Uri PAGE_URI = Uri.parse(PAGE);
    private static final String WEB_STATE = "webHistory";
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WebView web;
    private ReleaseUpdater updater;
    private TextToSpeech speech;
    private boolean speechReady;
    private String pendingWord;
    private OnBackInvokedCallback backCallback;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        updater = new ReleaseUpdater(this);
        configureWindow();
        configureWeb();
        Bundle webState = state != null ? state.getBundle(WEB_STATE) : null;
        if (webState == null || web.restoreState(webState) == null) web.loadUrl(PAGE);
        if (state == null) updater.check(false);
    }

    private void configureWindow() {
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int surface = Color.parseColor(dark ? "#141218" : "#fdf8fd");
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(surface);
        web.setBackgroundColor(surface);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        WindowInsetsControllerCompat systemBars = WindowCompat.getInsetsController(getWindow(), root);
        systemBars.setAppearanceLightStatusBars(!dark);
        systemBars.setAppearanceLightNavigationBars(!dark);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        root.addView(web);
        setContentView(root);
        ViewCompat.requestApplyInsets(root);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWeb() {
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setGeolocationEnabled(false);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        web.setWebViewClient(new LocalPageClient());
        web.addJavascriptInterface(new AppActions(), "WordfolioAndroid");
    }

    private static boolean isLocalPage(Uri uri) {
        return uri != null && PAGE_URI.equals(uri.buildUpon().fragment(null).build());
    }

    private final class LocalPageClient extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            return !req.isForMainFrame() || !isLocalPage(req.getUrl());
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            if (req.isForMainFrame() && "GET".equals(req.getMethod()) && isLocalPage(req.getUrl())) {
                Map<String, String> headers = new HashMap<>();
                headers.put("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; "
                        + "style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
                headers.put("Cache-Control", "no-store");
                headers.put("X-Content-Type-Options", "nosniff");
                try {
                    return new WebResourceResponse("text/html", "UTF-8", 200, "OK", headers,
                            getAssets().open("word-memory.html"));
                } catch (IOException missingAsset) {
                    throw new IllegalStateException("Missing packaged learning page", missingAsset);
                }
            }
            // No WebView request falls through to the network, including subframes.
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                    null, new ByteArrayInputStream(new byte[0]));
        }

        @Override public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            super.doUpdateVisitedHistory(view, url, isReload);
            view.post(MainActivity.this::syncSystemBack);
        }

        @Override public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            syncSystemBack();
        }
    }

    private void syncSystemBack() {
        if (Build.VERSION.SDK_INT < 33 || isDestroyed()) return;
        if (web.canGoBack() && backCallback == null) {
            backCallback = web::goBack;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        } else if (!web.canGoBack() && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backCallback = null;
        }
    }

    // Before API 33, back is delivered here. Newer versions register with OnBackInvokedDispatcher above.
    @SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    public final class AppActions {
        @JavascriptInterface public String sentenceCredits() {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    getAssets().open("licenses/sentence-credits.tsv"), StandardCharsets.UTF_8))) {
                StringBuilder text = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) text.append(line).append('\n');
                return text.toString();
            } catch (IOException missingCredits) {
                return "未能读取本地例句署名。";
            }
        }

        @JavascriptInterface public void checkForUpdates() {
            postLocalAction(() -> updater.check(true));
        }
        @JavascriptInterface public void speak(String word) {
            if (word == null || word.trim().isEmpty() || word.length() > 120) return;
            postLocalAction(() -> speakEnglish(word.trim()));
        }

        private void postLocalAction(Runnable action) {
            mainHandler.post(() -> {
                if (!isDestroyed() && !isFinishing() && web.getUrl() != null
                        && isLocalPage(Uri.parse(web.getUrl()))) action.run();
            });
        }
    }

    private void speakEnglish(String word) {
        pendingWord = word;
        if (speech == null) {
            speech = new TextToSpeech(getApplicationContext(), result ->
                    mainHandler.post(() -> prepareSpeech(result)));
        } else if (speechReady) {
            playPendingWord();
        }
    }

    private void prepareSpeech(int result) {
        if (isDestroyed() || speech == null) return;
        if (result == TextToSpeech.SUCCESS) {
            speechReady = speech.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE;
            // Prefer an installed English voice so the same word can be heard offline.
            Set<Voice> voices = speech.getVoices();
            if (voices != null) {
                Voice choice = null;
                for (Voice voice : voices) {
                    if (!"en".equals(voice.getLocale().getLanguage()) || voice.isNetworkConnectionRequired()) continue;
                    Set<String> features = voice.getFeatures();
                    if (features != null && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                    if (choice == null) choice = voice;
                    if (Locale.US.equals(voice.getLocale())) {choice = voice; break;}
                }
                if (choice != null && speech.setVoice(choice) == TextToSpeech.SUCCESS) speechReady = true;
            }
        }
        if (speechReady) {
            playPendingWord();
        } else {
            releaseSpeech();
            showSpeechUnavailable();
        }
    }

    private void playPendingWord() {
        if (pendingWord == null) return;
        String word = pendingWord;
        pendingWord = null;
        if (speech.speak(word, TextToSpeech.QUEUE_FLUSH, null, "word:" + word) == TextToSpeech.ERROR)
            showSpeechUnavailable();
    }

    private void showSpeechUnavailable() {
        if (!isFinishing() && !isDestroyed()) Toast.makeText(this,
                "当前设备暂时无法朗读英文，可查看词卡上的音标。", Toast.LENGTH_SHORT).show();
    }

    private void releaseSpeech() {
        speechReady = false;
        pendingWord = null;
        if (speech != null) {speech.shutdown(); speech = null;}
    }

    @Override protected void onResume() {
        super.onResume();
        web.onResume();
        updater.onResume();
    }

    @Override protected void onPause() {
        pendingWord = null;
        if (speechReady) speech.stop();
        web.onPause();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        Bundle webHistory = new Bundle();
        web.saveState(webHistory);
        state.putBundle(WEB_STATE, webHistory);
    }

    @Override protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null)
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        updater.close();
        releaseSpeech();
        mainHandler.removeCallbacksAndMessages(null);
        web.removeJavascriptInterface("WordfolioAndroid");
        ((FrameLayout) web.getParent()).removeView(web);
        web.destroy();
        super.onDestroy();
    }
}
