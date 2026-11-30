package cn.wordfolio.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

final class GithubRelease {
    private static final String REPO = "https://github.com/ForXd/word-mem/releases";
    private static final String API = "https://api.github.com/repos/ForXd/word-mem/releases/latest";
    private static final Pattern VERSION = Pattern.compile("(0|[1-9][0-9]{0,5})(\\.(0|[1-9][0-9]{0,5})){2}");
    private static final Set<String> HOSTS = new HashSet<>(Arrays.asList(
            "github.com", "api.github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"));

    final String version, name, digest, notes;
    final long bytes;

    private GithubRelease(String version, String name, long bytes, String digest, String notes) throws IOException {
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
        HttpURLConnection request = open(url, "application/json");
        try (InputStream in = request.getInputStream(); ByteArrayOutputStream result = new ByteArrayOutputStream()) {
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

    static HttpURLConnection open(String address, String accept) throws IOException {
        URL url = new URL(address);
        for (int hops = 0; hops <= 5; hops++) {
            if (!"https".equals(url.getProtocol()) || !HOSTS.contains(url.getHost()) || url.getUserInfo() != null
                    || (url.getPort() != -1 && url.getPort() != 443))
                throw new IOException("更新地址未通过验证。");
            HttpURLConnection request = (HttpURLConnection) url.openConnection();
            request.setInstanceFollowRedirects(false);
            request.setConnectTimeout(12000);
            request.setReadTimeout(25000);
            request.setRequestProperty("User-Agent", "Wordfolio-Android");
            request.setRequestProperty("Accept", accept);
            boolean handOff = false;
            try {
                int status = request.getResponseCode();
                if (status == 200) {
                    handOff = true;
                    return request;
                }
                if (status == 404) throw new FileNotFoundException("GitHub 尚无此发布文件。");
                String next = request.getHeaderField("Location");
                if ((status == 301 || status == 302 || status == 303 || status == 307 || status == 308) && next != null)
                    url = new URL(url, next);
                else throw new IOException("GitHub 返回 HTTP " + status + "，请稍后重试。");
            } finally {
                if (!handOff) request.disconnect();
            }
        }
        throw new IOException("下载地址重定向过多。");
    }
}
