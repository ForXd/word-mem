package cn.wordfolio.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

final class ApkDownload {
    interface Listener {
        boolean cancelled();
        void connected(HttpURLConnection connection);
        void progress(int percent);
        void retrying();
    }

    interface OpenConnection {
        HttpURLConnection open(URL url) throws IOException;
    }

    static void download(GithubRelease release, File target, Listener listener) throws IOException {
        download(release, target, listener, GithubRelease.SYSTEM_CONNECTION);
    }

    static void download(GithubRelease release, File target, Listener listener, OpenConnection connections) throws IOException {
        for (int attempt = 0; ; attempt++) {
            checkCancelled(listener);
            try (FileOutputStream out = new FileOutputStream(target)) {
                listener.progress(0);
                HttpURLConnection request = GithubRelease.open(release.url(), "application/octet-stream", listener, connections);
                try {
                    copy(request, out, release.bytes, listener);
                } finally {
                    request.disconnect();
                    listener.connected(null);
                }
                checkCancelled(listener);
                out.getFD().sync();
                return;
            } catch (GithubRelease.TransientFailure e) {
                checkCancelled(listener);
                if (attempt != 0) throw e;
                listener.retrying();
            }
        }
    }

    private static void copy(HttpURLConnection request, FileOutputStream out, long expected, Listener listener) throws IOException {
        String host = request.getURL().getHost();
        String type = request.getHeaderField("Content-Type");
        String mime = type == null ? "" : type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (mime.equals("text/html") || mime.equals("application/xhtml+xml"))
            throw new IOException(host + " 返回了网页，可能是拦截提示或网络登录页，请检查网络或过滤规则。");

        try (InputStream in = GithubRelease.body(request)) {
            byte[] buffer = new byte[32 * 1024];
            int header = 0;
            while (header < 4) {
                checkCancelled(listener);
                int n = in.read(buffer, header, 4 - header);
                if (n < 0) throw shortDownload(host);
                header += n;
            }
            // A filter can return a login or block page with the APK's original MIME type.
            if (buffer[0] != 'P' || buffer[1] != 'K' || buffer[2] != 3 || buffer[3] != 4)
                throw new IOException(host + " 返回的内容不是 APK，可能是拦截网页或网络登录页。");

            int count = header;
            long received = 0;
            int previous = 0;
            while (count != -1) {
                received += count;
                if (received > expected) throw new IOException(host + " 返回的安装包超过发布记录中的大小。");
                out.write(buffer, 0, count);
                int percent = (int) (100L * received / expected);
                if (percent != previous) {
                    listener.progress(percent);
                    previous = percent;
                }
                checkCancelled(listener);
                count = in.read(buffer, 0, buffer.length);
            }
            if (received != expected) throw shortDownload(host);
        }
    }

    private static GithubRelease.TransientFailure shortDownload(String host) {
        return new GithubRelease.TransientFailure("从 " + host + " 下载的安装包不完整，请检查网络后重试。");
    }

    static void checkCancelled(Listener listener) throws IOException {
        if (Thread.currentThread().isInterrupted() || (listener != null && listener.cancelled()))
            throw new IOException("下载已取消。");
    }
}
