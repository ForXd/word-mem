package cn.wordfolio.app;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;

/** Used on the recording worker. Completed files are reusable even without connectivity. */
final class RecordingStore {
    interface Source { InputStream open(RecordingIndex.Entry entry) throws IOException; }

    private static final int MAX_CLIP_BYTES = 2 * 1024 * 1024;
    private static final int MAX_CACHE_BYTES = 24 * 1024 * 1024;
    private final File directory;
    private final Source bundled;
    private final Source online;

    RecordingStore(File directory, Source bundled, Source online) {
        this.directory = directory;
        this.bundled = bundled;
        this.online = online;
    }

    File local(RecordingIndex.Entry entry) throws IOException {
        File ready = cached(entry);
        if (ready != null) return ready;
        InputStream audio;
        try { audio = bundled.open(entry); }
        catch (FileNotFoundException absent) { return null; }
        return save(entry, audio);
    }

    File fetch(RecordingIndex.Entry entry) throws IOException {
        File ready = cached(entry);
        return ready != null ? ready : save(entry, online.open(entry));
    }

    private File cached(RecordingIndex.Entry entry) {
        File ready = new File(directory, entry.fileId() + ".clip");
        if (!ready.isFile() || ready.length() == 0) return null;
        ready.setLastModified(System.currentTimeMillis());
        return ready;
    }

    private File save(RecordingIndex.Entry entry, InputStream source) throws IOException {
        File ready = new File(directory, entry.fileId() + ".clip");
        File temp = null;
        try (InputStream in = source) {
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) throw new IOException("语音缓存不可用");
            temp = File.createTempFile("audio-", ".tmp", directory);
            try (FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int count, size = 0;
                while ((count = in.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("已取消朗读");
                    size += count;
                    if (size > MAX_CLIP_BYTES) throw new IOException("录音过大");
                    out.write(buffer, 0, count);
                }
                if (size == 0) throw new IOException("录音为空");
            }
            Files.move(temp.toPath(), ready.toPath(), StandardCopyOption.ATOMIC_MOVE);
            trim(ready);
            return ready;
        } finally {
            if (temp != null) temp.delete();
        }
    }

    private void trim(File current) {
        File[] clips = directory.listFiles((dir, name) -> name.endsWith(".clip"));
        if (clips == null) return;
        long bytes = 0;
        for (File file : clips) bytes += file.length();
        if (bytes <= MAX_CACHE_BYTES) return;
        Arrays.sort(clips, Comparator.comparingLong(File::lastModified));
        for (File file : clips) {
            if (bytes <= MAX_CACHE_BYTES) break;
            if (!file.equals(current)) {
                long length = file.length();
                if (file.delete()) bytes -= length;
            }
        }
    }

    static InputStream fromCommons(RecordingIndex.Entry entry) throws IOException {
        HttpURLConnection request = (HttpURLConnection) entry.audioUri().toURL().openConnection();
        request.setInstanceFollowRedirects(false);
        request.setConnectTimeout(2400);
        request.setReadTimeout(2600);
        request.setRequestProperty("User-Agent", "Wordfolio/Android (https://github.com/ForXd/word-mem)");
        boolean opened = false;
        try {
            if (request.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("录音暂时不可用");
            long expected = request.getContentLengthLong();
            String type = request.getContentType();
            if (expected > MAX_CLIP_BYTES || (type != null && type.startsWith("text/"))) throw new IOException("无效的录音响应");
            InputStream audio = new FilterInputStream(request.getInputStream()) {
                private long received;
                @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                    int count = super.read(buffer, offset, length);
                    if (count >= 0) received += count;
                    else if (expected >= 0 && expected != received) throw new IOException("录音下载不完整");
                    return count;
                }
                @Override public void close() throws IOException {
                    try { super.close(); } finally { request.disconnect(); }
                }
            };
            opened = true;
            return audio;
        } finally {
            if (!opened) request.disconnect();
        }
    }
}
