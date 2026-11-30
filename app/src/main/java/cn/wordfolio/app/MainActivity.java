package cn.wordfolio.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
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

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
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
    private DictionaryAudio recordings;
    private boolean resumed;
    private TextToSpeech speech;
    private boolean speechReady;
    private String pendingWord;
    private Locale pendingLocale = Locale.US;
    private Locale activeVoiceLocale;
    private final Set<Locale> reportedAccents = new HashSet<>();
    private OnBackInvokedCallback backCallback;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        updater = new ReleaseUpdater(this);
        recordings = new DictionaryAudio(this, mainHandler);
        configureWindow();
        configureWeb();
        Bundle webState = state != null ? state.getBundle(WEB_STATE) : null;
        if (webState == null || web.restoreState(webState) == null) web.loadUrl(PAGE);
        if (state == null) updater.check(false);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_MAIN.equals(intent.getAction()) && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                && web.getUrl() != null && isLocalPage(Uri.parse(web.getUrl()))) {
            web.evaluateJavascript("if (typeof begin === 'function') begin()", null);
        }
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

        @JavascriptInterface public String availableVersion(String installed) {
            return updater.availableVersion(installed);
        }

        @JavascriptInterface public void checkForUpdates() {
            postLocalAction(() -> updater.check(true));
        }
        @JavascriptInterface public void speak(String word, String languageTag) {
            if (word == null || word.trim().isEmpty() || word.length() > 120) return;
            Locale locale = speechLocale(languageTag);
            if (locale == null) return;
            postLocalAction(() -> {
                if (!resumed) return;
                stopSystemSpeech();
                recordings.play(word.trim(), locale.toLanguageTag(), () -> requestSpeech(word.trim(), locale));
            });
        }

        @JavascriptInterface public void stopSpeech() {
            postLocalAction(() -> { recordings.stop(); stopSystemSpeech(); });
        }

        @JavascriptInterface public String recordingCredits(String word, String tag) {
            RecordingIndex.Entry entry = creditEntry(word, tag);
            if (entry == null) return "";
            try {
                return new JSONObject().put("word", entry.word).put("languageTag", entry.languageTag)
                        .put("filename", entry.filename).put("author", entry.author).put("license", entry.license)
                        .put("licenseUrl", entry.licenseUrl).put("sourceUrl", entry.sourceUri().toASCIIString()).toString();
            } catch (JSONException invalidCredit) { return ""; }
        }

        @JavascriptInterface public void openRecordingCredit(String word, String tag, String kind) {
            RecordingIndex.Entry entry = creditEntry(word, tag);
            if (entry == null) return;
            Uri uri;
            if ("source".equals(kind)) uri = Uri.parse(entry.sourceUri().toASCIIString());
            else if ("license".equals(kind)) uri = Uri.parse(entry.licenseUrl);
            else return;
            if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null || uri.getPort() != -1
                    || !("creativecommons.org".equals(uri.getHost()) || "commons.wikimedia.org".equals(uri.getHost()))) return;
            postLocalAction(() -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
                catch (android.content.ActivityNotFoundException unavailable) {
                    Toast.makeText(MainActivity.this, "未找到可打开来源链接的浏览器。", Toast.LENGTH_SHORT).show();
                }
            });
        }

        private RecordingIndex.Entry creditEntry(String word, String tag) {
            if (word == null || word.trim().isEmpty() || word.length() > 120) return null;
            if (speechLocale(tag) == null && !("es".equals(tag) || "ja".equals(tag) || "fr".equals(tag))) return null;
            try { return recordings.find(word, tag); }
            catch (IOException unavailable) { return null; }
        }

        private void postLocalAction(Runnable action) {
            mainHandler.post(() -> {
                if (!isDestroyed() && !isFinishing() && web.getUrl() != null
                        && isLocalPage(Uri.parse(web.getUrl()))) action.run();
            });
        }
    }

    private static Locale speechLocale(String tag) {
        if ("en-US".equals(tag)) return Locale.US;
        if ("en-GB".equals(tag)) return Locale.UK;
        if ("ja-JP".equals(tag)) return Locale.JAPAN;
        if ("fr-FR".equals(tag)) return Locale.FRANCE;
        if ("es-ES".equals(tag)) return Locale.forLanguageTag("es-ES");
        return null;
    }

    private void stopSystemSpeech() {
        pendingWord = null;
        if (speechReady) speech.stop();
    }

    private void requestSpeech(String word, Locale locale) {
        pendingWord = word;
        pendingLocale = locale;
        if (speech == null) {
            speech = new TextToSpeech(getApplicationContext(), result ->
                    mainHandler.post(() -> prepareSpeech(result)));
        } else if (speechReady) {
            playPendingWord();
        }
    }

    private void prepareSpeech(int result) {
        if (isDestroyed() || speech == null) return;
        speechReady = result == TextToSpeech.SUCCESS;
        if (speechReady) {
            playPendingWord();
        } else {
            boolean requested = pendingWord != null;
            releaseSpeech();
            if (requested) showSpeechUnavailable();
        }
    }

    private void playPendingWord() {
        if (pendingWord == null) return;
        String word = pendingWord;
        pendingWord = null;
        if (!pendingLocale.equals(activeVoiceLocale)) {
            boolean available = speech.setLanguage(pendingLocale) >= TextToSpeech.LANG_AVAILABLE;
            Set<Voice> voices = speech.getVoices();
            Voice choice = null;
            boolean english = "en".equals(pendingLocale.getLanguage());
            if (voices != null) for (Voice voice : voices) {
                if (!pendingLocale.getLanguage().equals(voice.getLocale().getLanguage()) || voice.isNetworkConnectionRequired()) continue;
                if (voice.getFeatures() != null && voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                boolean region = pendingLocale.getCountry().equals(voice.getLocale().getCountry());
                if (choice == null) { choice = voice; continue; }
                boolean previousRegion = pendingLocale.getCountry().equals(choice.getLocale().getCountry());
                if (region != previousRegion ? region : voice.getQuality() > choice.getQuality()) choice = voice;
            }
            if (choice != null && speech.setVoice(choice) == TextToSpeech.SUCCESS) available = true;
            if (!available && english) available = speech.setLanguage(Locale.ENGLISH) >= TextToSpeech.LANG_AVAILABLE;
            Voice selected = speech.getVoice();
            if (!available || (selected != null && !pendingLocale.getLanguage().equals(selected.getLocale().getLanguage()))) {
                activeVoiceLocale = null;
                showSpeechUnavailable();
                return;
            }
            if (english && selected != null && !pendingLocale.getCountry().equals(selected.getLocale().getCountry())
                    && reportedAccents.add(pendingLocale)) {
                String requested = Locale.UK.equals(pendingLocale) ? "英式" : "美式";
                Toast.makeText(this, "系统当前未使用" + requested + "语音，已使用设备可用的英语朗读。", Toast.LENGTH_SHORT).show();
            }
            activeVoiceLocale = pendingLocale;
        }
        if (speech.speak(word, TextToSpeech.QUEUE_FLUSH, null, "word:" + word) == TextToSpeech.ERROR)
            showSpeechUnavailable();
    }

    private void showSpeechUnavailable() {
        if (!isFinishing() && !isDestroyed()) Toast.makeText(this,
                "当前设备无法朗读该语言，可在系统语音设置中安装对应语音。", Toast.LENGTH_SHORT).show();
    }

    private void releaseSpeech() {
        speechReady = false;
        activeVoiceLocale = null;
        pendingWord = null;
        if (speech != null) {speech.shutdown(); speech = null;}
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        web.onResume();
        updater.onResume();
    }

    @Override protected void onPause() {
        resumed = false;
        recordings.stop();
        stopSystemSpeech();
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
        recordings.close();
        releaseSpeech();
        mainHandler.removeCallbacksAndMessages(null);
        web.removeJavascriptInterface("WordfolioAndroid");
        ((FrameLayout) web.getParent()).removeView(web);
        web.destroy();
        super.onDestroy();
    }
}
