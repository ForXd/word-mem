package cn.wordfolio.app;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import javax.net.ssl.SSLHandshakeException;

import static org.junit.Assert.*;

public class ApkDownloadTest {
    private static final String BINARY = "application/octet-stream";
    private static final String SIGNED_URL = "https://release-assets.githubusercontent.com/asset?sig=test-only-secret";

    // This fixture exercises transport only. Android package and signature verification runs after download.
    private static final byte[] PAYLOAD = new byte[65536];
    static {
        Arrays.fill(PAYLOAD, (byte) 42);
        System.arraycopy(new byte[]{'P', 'K', 3, 4}, 0, PAYLOAD, 0, 4);
    }

    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private final Queue<ApkDownload.OpenConnection> replies = new ArrayDeque<>();
    private final List<URL> requests = new ArrayList<>();
    private final List<Integer> progress = new ArrayList<>();
    private final List<Integer> retryOffsets = new ArrayList<>();
    private final ApkDownload.Listener listener = new ApkDownload.Listener() {
        public boolean cancelled() { return cancelled; }
        public void connected(HttpURLConnection connection) {}
        public void progress(int percent) {
            progress.add(percent);
            if (cancelOnProgress && percent > 0) cancelled = true;
        }
        public void retrying() { retryOffsets.add(progress.size()); }
    };
    private boolean cancelled, cancelOnProgress;
    private GithubRelease release;
    private File target;

    @Before public void setup() throws IOException {
        release = new GithubRelease("1.3.1", "wordfolio-1.3.1.apk", PAYLOAD.length,
                "1143081a3bee679b021f999bc1be6ffcc6ebe1ce9070e21ddc91e64f6ea40a40", "");
        target = folder.newFile("transfer.apk");
    }

    private void download() throws IOException {
        ApkDownload.download(release, target, listener, url -> {
            requests.add(url);
            assertFalse("Unexpected request to " + url.getHost(), replies.isEmpty());
            return replies.remove().open(url);
        });
    }

    private static ApkDownload.OpenConnection response(int status, String type, InputStream body) {
        return url -> new HttpURLConnection(url) {
            @Override public int getResponseCode() { return status; }
            @Override public String getContentType() { return type; }
            @Override public String getHeaderField(String name) {
                if ("Location".equalsIgnoreCase(name) && status == 302) return SIGNED_URL;
                if ("Content-Type".equalsIgnoreCase(name)) return type;
                return null;
            }
            @Override public InputStream getInputStream() { return body; }
            @Override public void connect() {}
            @Override public void disconnect() {}
            @Override public boolean usingProxy() { return false; }
        };
    }

    private static ApkDownload.OpenConnection binary(byte[] body) {
        return response(200, BINARY, new ByteArrayInputStream(body));
    }

    private static InputStream interruptedTransfer() {
        // A first read succeeds, then the socket closes before the rest arrives.
        return new InputStream() {
            final ByteArrayInputStream prefix = new ByteArrayInputStream(PAYLOAD, 0, 16384);
            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (prefix.available() == 0) throw new SocketException("Connection reset");
                return prefix.read(b, off, len);
            }
            @Override public int read() throws IOException {
                if (prefix.available() == 0) throw new SocketException("Connection reset");
                return prefix.read();
            }
        };
    }

    @Test public void prematureEofRetriesFromFreshFile() throws IOException {
        replies.add(binary(Arrays.copyOf(PAYLOAD, 16384)));
        replies.add(binary(PAYLOAD));
        download();
        assertEquals(2, requests.size());
        assertEquals(1, retryOffsets.size());
        int restart = retryOffsets.get(0);
        assertTrue(progress.subList(0, restart).stream().anyMatch(percent -> percent > 0));
        assertEquals(0, (int) progress.get(restart));
        assertArrayEquals(PAYLOAD, Files.readAllBytes(target.toPath()));
        assertEquals(100, (int) progress.get(progress.size() - 1));
    }

    @Test public void connectionResetFetchesFreshRedirectFromStableReleaseUrl() throws IOException {
        replies.add(response(302, null, null));
        replies.add(response(200, BINARY, interruptedTransfer()));
        replies.add(binary(PAYLOAD));
        download();
        assertEquals(3, requests.size());
        assertEquals(SIGNED_URL, requests.get(1).toString());
        URL retry = requests.get(2);
        URL original = new URL(release.url());
        assertEquals(original.getHost(), retry.getHost());
        assertEquals(original.getPath(), retry.getPath());
        assertFalse(retry.toString().contains("test-only-secret"));
        assertEquals(1, retryOffsets.size());
        assertArrayEquals(PAYLOAD, Files.readAllBytes(target.toPath()));
    }

    @Test public void repeatedTruncationStopsAfterSecondAttempt() {
        replies.add(binary(Arrays.copyOf(PAYLOAD, 8)));
        replies.add(binary(Arrays.copyOf(PAYLOAD, 8)));
        assertThrows(IOException.class, this::download);
        assertEquals(2, requests.size());
        assertEquals(1, retryOffsets.size());
    }

    @Test public void recognizesDeclaredHtml() {
        replies.add(response(200, "text/html; charset=UTF-8", new ByteArrayInputStream(PAYLOAD)));
        assertTerminalFailure();
    }

    @Test public void recognizesBlockPageEvenWithBinaryMimeType() {
        byte[] body = "<!doctype html><html>Unavailable</html>".getBytes(StandardCharsets.UTF_8);
        replies.add(binary(body));
        assertTerminalFailure();
    }

    @Test public void forbiddenDoesNotRetry() {
        replies.add(response(403, "text/html", null));
        assertTrue(assertTerminalFailure().getMessage().contains("403"));
    }

    @Test public void legalRestrictionDoesNotRetry() {
        replies.add(response(451, "text/html", null));
        assertTrue(assertTerminalFailure().getMessage().contains("451"));
    }

    @Test public void temporaryServiceFailureCanRecover() throws IOException {
        replies.add(response(503, "text/html", null));
        replies.add(binary(PAYLOAD));
        download();
        assertEquals(2, requests.size());
        assertEquals(1, retryOffsets.size());
        assertArrayEquals(PAYLOAD, Files.readAllBytes(target.toPath()));
    }

    @Test public void certificateFailureDoesNotRetryOrRevealSignedUrl() {
        replies.add(response(302, null, null));
        replies.add(url -> { throw new SSLHandshakeException("Handshake failed at " + url); });
        IOException error = assertThrows(IOException.class, this::download);
        assertEquals(2, requests.size());
        assertTrue(retryOffsets.isEmpty());
        assertTrue(error.getMessage().contains("release-assets.githubusercontent.com"));
        assertFalse(error.getMessage().contains("test-only-secret"));
    }

    @Test public void cancelledBeforeStartingMakesNoRequest() {
        cancelled = true;
        assertThrows(IOException.class, this::download);
        assertTrue(requests.isEmpty());
        assertTrue(retryOffsets.isEmpty());
    }

    @Test public void cancellationDuringReadDoesNotRetry() {
        cancelOnProgress = true;
        replies.add(response(200, BINARY, interruptedTransfer()));
        assertTerminalFailure();
        assertTrue(cancelled);
    }

    private IOException assertTerminalFailure() {
        IOException error = assertThrows(IOException.class, this::download);
        assertEquals(1, requests.size());
        assertTrue(retryOffsets.isEmpty());
        return error;
    }
}
