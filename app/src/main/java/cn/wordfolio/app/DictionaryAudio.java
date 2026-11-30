package cn.wordfolio.app;

import android.content.Context;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

final class DictionaryAudio {
    private final AssetManager assets;
    private final RecordingStore files;
    private final Handler main;
    // A slow CDN connection must not hold up another word's local recording or system fallback.
    private final ExecutorService local = Executors.newSingleThreadExecutor();
    private final ExecutorService network = Executors.newFixedThreadPool(2);
    private RecordingIndex index;
    private MediaPlayer player;
    private Future<?> lookup;
    private Runnable timeout;
    private int generation;

    DictionaryAudio(Context context, Handler main) {
        assets = context.getAssets();
        files = new RecordingStore(new File(context.getCacheDir(), "dictionary-voices"),
                entry -> assets.open("pronunciation/audio/" + entry.filename), RecordingStore::fromCommons);
        this.main = main;
    }

    synchronized RecordingIndex.Entry find(String word, String tag) throws IOException {
        if (index == null) {
            index = new RecordingIndex(new InputStreamReader(assets.open("pronunciation/recordings.tsv"), StandardCharsets.UTF_8));
        }
        return index.find(word, tag);
    }

    // Playback state and callbacks live on the main thread; the worker only looks up or loads files.
    void play(String word, String tag, Runnable fallback) {
        stop();
        int request = generation;
        timeout = () -> fallback(request, fallback);
        main.postDelayed(timeout, 4200);
        lookup = local.submit(() -> {
            try {
                RecordingIndex.Entry entry = find(word, tag);
                File clip = entry == null ? null : files.local(entry);
                main.post(() -> {
                    if (request != generation) return;
                    if (clip != null || entry == null) prepare(request, clip, fallback);
                    else download(request, entry, fallback);
                });
            } catch (IOException | RuntimeException unavailable) {
                main.post(() -> fallback(request, fallback));
            }
        });
    }

    private void download(int request, RecordingIndex.Entry entry, Runnable fallback) {
        lookup = network.submit(() -> {
            try {
                File clip = files.fetch(entry);
                main.post(() -> prepare(request, clip, fallback));
            } catch (IOException | RuntimeException unavailable) {
                main.post(() -> fallback(request, fallback));
            }
        });
    }

    private void prepare(int request, File file, Runnable fallback) {
        if (request != generation) return;
        if (file == null) {
            fallback(request, fallback);
            return;
        }
        try (FileInputStream input = new FileInputStream(file)) {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            player.setOnPreparedListener(ready -> {
                if (request != generation) return;
                try {
                    ready.start();
                    clearTimeout();
                } catch (RuntimeException unavailable) {
                    fallback(request, fallback);
                }
            });
            player.setOnErrorListener((failed, what, extra) -> {
                if (request == generation) {
                    file.delete();
                    fallback(request, fallback);
                }
                return true;
            });
            player.setOnCompletionListener(done -> { if (request == generation) stop(); });
            player.setDataSource(input.getFD());
            player.prepareAsync();
        } catch (IOException | RuntimeException unavailable) {
            file.delete();
            fallback(request, fallback);
        }
    }

    private void fallback(int request, Runnable speech) {
        if (request != generation) return;
        stop();
        speech.run();
    }

    private void clearTimeout() {
        if (timeout != null) { main.removeCallbacks(timeout); timeout = null; }
    }

    void stop() {
        generation++;
        clearTimeout();
        if (lookup != null) { lookup.cancel(true); lookup = null; }
        if (player != null) { player.release(); player = null; }
    }

    void close() {
        stop();
        local.shutdownNow();
        network.shutdownNow();
    }
}
