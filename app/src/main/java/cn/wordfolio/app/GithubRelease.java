package cn.wordfolio.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;

final class GithubRelease {
    private static final String REPO = "https://github.com/ForXd/word-mem/releases";
    private static final String API = "https://api.github.com/repos/ForXd/word-mem/releases/latest";
    private static final Pattern VERSION = Pattern.compile("(0|[1-9][0-9]{0,5})(\\.(0|[1-9][0-9]{0,5})){2}");
    private static final Set<String> HOSTS = new HashSet<>(Arrays.asList(
            "github.com", "api.github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"));

    final String version, name, digest, notes;
    final long bytes;

    GithubRelease(String version, String name, long bytes, String digest, String notes) throws IOException {
        if (!VERSION.matcher(version).matches()
                || !(name.equals("wordfolio-" + version + ".apk") || name.equals("wordfolio-" + version + "-release.apk")))
            throw new IOException("发布版本和 APK 文件名不匹配。");
        if (bytes <= 0 || bytes > 2147483648L || !digest.matches("[0-9a-f]{64}"))
            throw new IOException("发布记录缺少有效的 APK 大小或 SHA-256 校验值。");
        this.version = version;
        this.name = name;
        this.bytes = bytes;
        this.digest = digest;
        this.notes = notes.length() > 2000 ? notes.substring(0, 2000) : notes;
    }

    String url() { return REPO + "/download/v" + version + "/" + name; }
    String pageUrl() { return REPO + "/tag/v" + version; }

    String save() throws JSONException {
        return new JSONObject().put("version", version).put("name", name).put("digest", digest)
                .put("size", bytes).put("notes", notes).toString();
    }

    static GithubRelease restore(String text) throws JSONException, IOException {
        JSONObject item = new JSONObject(text);
        return new GithubRelease(item.getString("version"), item.getString("name"), item.getLong("size"),
                item.getString("digest"), item.optString("notes", ""));
    }

    static boolean newer(String candidate, String installed) {
        if (installed == null || !VERSION.matcher(installed).matches() || !VERSION.matcher(candidate).matches()) return false;
        String[] a = candidate.split("\\."), b = installed.split("\\.");
        for (int i = 0; i < a.length; i++) {
            int difference = Integer.parseInt(a[i]) - Integer.parseInt(b[i]);
            if (difference != 0) return difference > 0;
        }
        return false;
    }

    static GithubRelease parse(String json, String installed) throws JSONException, IOException {
        JSONObject release = new JSONObject(json);
        if (release.getBoolean("draft") || release.getBoolean("prerelease")) return null;
        String tag = release.getString("tag_name");
        if (!tag.startsWith("v") || !newer(tag.substring(1), installed)) return null;
        String version = tag.substring(1);
        if (!(REPO + "/tag/" + tag).equals(release.getString("html_url")))
            throw new IOException("更新记录来自其他项目。");
        JSONArray assets = release.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            String name = asset.optString("name");
            if (!(name.equals("wordfolio-" + version + ".apk") || name.equals("wordfolio-" + version + "-release.apk"))
                    || !"uploaded".equals(asset.optString("state"))) continue;
            String checksum = asset.optString("digest");
            if (!checksum.startsWith("sha256:")) throw new IOException("发布记录缺少 SHA-256 校验值。");
            GithubRelease result = new GithubRelease(version, name, asset.getLong("size"), checksum.substring(7),
                    release.isNull("body") ? "" : release.optString("body"));
            if (!result.url().equals(asset.getString("browser_download_url")))
                throw new IOException("安装包下载地址与发布记录不一致。");
            return result;
        }
        throw new IOException("新版 APK 尚未上传，请稍后重试。");
    }

    static GithubRelease latest(String installed) throws IOException, JSONException {
        String json;
        try {
            json = metadata(API);
        } catch (IOException apiFailure) {
            if (Thread.currentThread().isInterrupted()) throw apiFailure;
            try { json = metadata(REPO + "/latest/download/update.json"); }
            catch (FileNotFoundException missing) {
                if (apiFailure instanceof FileNotFoundException) return null;
                throw apiFailure;
            }
        }
        return parse(json, installed);
    }

    private static String metadata(String url) throws IOException {
        HttpURLConnection request = open(url, "application/json", null, SYSTEM_CONNECTION);
        try (InputStream in = body(request); ByteArrayOutputStream result = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("已取消检查。");
                if (result.size() + read > 1024 * 1024) throw new IOException("更新清单过大。");
                result.write(chunk, 0, read);
            }
            return result.toString("UTF-8");
        } finally { request.disconnect(); }
    }

    // Keep network errors separate from local file errors. A transport exception can contain a signed URL.
    static InputStream body(HttpURLConnection request) throws IOException {
        String host = request.getURL().getHost();
        try {
            return new FilterInputStream(request.getInputStream()) {
                @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                    try { return super.read(bytes, offset, length); }
                    catch (IOException e) { throw networkFailure(host, e); }
                }
                @Override public void close() throws IOException {
                    try { super.close(); }
                    catch (IOException e) { throw networkFailure(host, e); }
                }
            };
        } catch (IOException e) { throw networkFailure(host, e); }
    }

    static final ApkDownload.OpenConnection SYSTEM_CONNECTION = url -> (HttpURLConnection) url.openConnection();

    private static boolean official(URL url) {
        return "https".equals(url.getProtocol()) && HOSTS.contains(url.getHost()) && url.getUserInfo() == null
                && (url.getPort() == -1 || url.getPort() == 443);
    }

    static HttpURLConnection open(String address, String accept, ApkDownload.Listener listener,
                                  ApkDownload.OpenConnection connections) throws IOException {
        URL url = new URL(address);
        if (!official(url)) throw new IOException("更新地址未通过验证。");
        for (int hops = 0; hops <= 5; hops++) {
            ApkDownload.checkCancelled(listener);
            String host = url.getHost();
            HttpURLConnection request;
            try { request = connections.open(url); }
            catch (IOException e) { throw networkFailure(host, e); }
            boolean handOff = false;
            try {
                request.setInstanceFollowRedirects(false);
                request.setUseCaches(false);
                request.setConnectTimeout(15000);
                request.setReadTimeout(25000);
                request.setRequestProperty("User-Agent", "Wordfolio-Android");
                request.setRequestProperty("Accept", accept);
                if (listener != null) listener.connected(request);
                ApkDownload.checkCancelled(listener);
                int status;
                try { status = request.getResponseCode(); }
                catch (IOException e) { throw networkFailure(host, e); }
                ApkDownload.checkCancelled(listener);
                if (status == 200) {
                    handOff = true;
                    return request;
                }
                String next = request.getHeaderField("Location");
                if ((status == 301 || status == 302 || status == 303 || status == 307 || status == 308) && next != null) {
                    try { url = new URL(url, next); }
                    catch (MalformedURLException e) { throw new IOException(host + " 返回了无效的跳转地址。"); }
                    if (!official(url)) throw new IOException(host + " 跳转到了非官方更新地址，请检查网络或过滤规则。");
                } else {
                    if (status == 404) throw new FileNotFoundException(host + " 尚无此发布文件（HTTP 404）。");
                    String message = host + " 返回 HTTP " + status;
                    if (status == 403 || status == 451)
                        throw new IOException(message + "，访问被拒绝，请检查网络或过滤规则。");
                    if ((status == 502 || status == 503 || status == 504) && request.getHeaderField("Retry-After") == null)
                        throw new TransientFailure(message + "，服务暂时不可用，请稍后重试。");
                    throw new IOException(message + "，请稍后重试。");
                }
            } finally {
                if (!handOff) {
                    request.disconnect();
                    if (listener != null) listener.connected(null);
                }
            }
        }
        throw new IOException("下载地址重定向过多。");
    }

    static final class TransientFailure extends IOException {
        TransientFailure(String message) { super(message); }
    }

    private static IOException networkFailure(String host, IOException failure) {
        if (failure instanceof UnknownHostException)
            return new IOException("无法解析 " + host + "，请检查系统 DNS 或过滤规则。");
        if (failure instanceof SSLException)
            return new IOException("与 " + host + " 的 TLS 安全连接失败，请检查设备时间或网络证书。");
        if (failure instanceof SocketTimeoutException)
            return new TransientFailure("连接 " + host + " 超时，请稍后重试。");
        String detail = String.valueOf(failure.getMessage()).toLowerCase(Locale.ROOT);
        if (failure instanceof InterruptedIOException && detail.contains("timeout"))
            return new TransientFailure("连接 " + host + " 超时，请稍后重试。");
        if (failure instanceof SocketException || failure instanceof EOFException || failure.getCause() instanceof EOFException
                || detail.startsWith("unexpected end of stream") || detail.startsWith("unexpected eof"))
            return new TransientFailure("与 " + host + " 的连接中断，请检查网络后重试。");
        return new IOException("无法从 " + host + " 读取更新，请检查网络或代理。");
    }
}
