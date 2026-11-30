package cn.wordfolio.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns the check/download flow for one Activity. Verified files survive permission settings and process death. */
public final class ReleaseUpdater {
    private final Activity activity;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final File directory;
    private AlertDialog dialog;
    private boolean busy, checking, showCheckResult;
    private volatile boolean closed;
    private AtomicBoolean downloading;
    private volatile HttpURLConnection connection;

    public ReleaseUpdater(Activity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("app-updates", Activity.MODE_PRIVATE);
        directory = new File(activity.getCacheDir(), "wordfolio-updates");
    }

    public void check(boolean manual) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post(() -> check(manual)); return; }
        if (closed || activity.isFinishing()) return;
        if (busy || (dialog != null && dialog.isShowing())) {
            if (manual && checking) { showCheckResult = true; toast("正在检查更新…"); }
            return;
        }
        long now = System.currentTimeMillis();
        long elapsed = now - prefs.getLong("checked", 0);
        if (!manual && (prefs.getBoolean("permissionReturn", false) || (elapsed >= 0 && elapsed < 24 * 60 * 60 * 1000L))) return;
        busy = checking = true;
        showCheckResult = manual;
        if (manual) toast("正在检查更新…");
        worker.execute(() -> {
            try {
                String current = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
                GithubRelease cached = cachedRelease(current);
                GithubRelease release = checkRemote(current, cached);
                boolean ready = cached != null && release != null && cached.digest.equals(release.digest);
                post(() -> {
                    busy = checking = false;
                    prefs.edit().putLong("checked", now)
                            .putString("availableVersion", release == null ? "" : release.version).apply();
                    // A background check must not interrupt a learner's first card.
                    if (showCheckResult) {
                        if (release != null) offer(release, ready);
                        else message("检查更新", "当前版本 " + current + "，暂无更高的正式版本。");
                    }
                });
            } catch (Exception e) {
                post(() -> {busy = checking = false; if (showCheckResult) message("检查更新失败", reason(e));});
            }
        });
    }

    String availableVersion(String installed) {
        String candidate = prefs.getString("availableVersion", "");
        return GithubRelease.newer(candidate, installed) ? candidate : "";
    }

    private GithubRelease checkRemote(String installed, GithubRelease cached) throws Exception {
        try { return GithubRelease.latest(installed); }
        catch (IOException unavailable) {
            if (cached != null) return cached;
            throw unavailable;
        }
    }

    private void offer(GithubRelease release, boolean ready) {
        String size = String.format(Locale.CHINA, "%.1f MB", release.bytes / 1000000.0);
        String text = (ready ? "安装包已校验" : "安装包大小") + " · " + size;
        if (!release.notes.trim().isEmpty()) text += "\n\n" + release.notes.trim();
        dialog = new AlertDialog.Builder(activity).setTitle("词序 " + release.version + " 可更新")
                .setMessage(text).setNegativeButton("稍后", null)
                .setPositiveButton(ready ? "安装更新" : "下载更新", (d, which) -> {
                    if (ready) requestInstall(release); else download(release);
                }).show();
    }

    private void download(GithubRelease release) {
        if (busy || closed) return;
        busy = true;
        AtomicBoolean cancelled = new AtomicBoolean();
        downloading = cancelled;
        ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        int margin = (int) (24 * activity.getResources().getDisplayMetrics().density);
        progress.setPadding(margin, 12, margin, 12);
        dialog = new AlertDialog.Builder(activity).setTitle("正在下载 " + release.version)
                .setView(progress).setNegativeButton("取消下载", (d, which) -> cancelDownload()).create();
        dialog.setOnCancelListener(d -> cancelDownload());
        dialog.show();
        worker.execute(() -> {
            File temporary = null;
            String failureTitle = "更新下载失败";
            try {
                File ready = readyFile(release);
                File folder = ready.getParentFile();
                if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法创建更新缓存。");
                if (directory.getUsableSpace() < release.bytes + 1024 * 1024) throw new IOException("可用空间不足，请清理空间后重试。");
                // PackageManager must be able to parse the temporary file as an APK.
                // Only the verified subdirectory is exposed to FileProvider.
                temporary = File.createTempFile("transfer-", ".apk", directory);
                ApkDownload.download(release, temporary, new ApkDownload.Listener() {
                    public boolean cancelled() { return cancelled.get() || closed; }
                    public void connected(HttpURLConnection request) {
                        connection = request;
                        if (request != null && cancelled()) request.disconnect();
                    }
                    public void progress(int percent) { post(() -> progress.setProgress(percent)); }
                    public void retrying() {
                        post(() -> {
                            if (!cancelled.get()) {
                                dialog.setTitle("正在重新下载 " + release.version);
                                progress.setProgress(0);
                            }
                        });
                    }
                });
                failureTitle = "安装包校验失败";
                post(() -> { if (dialog != null && !cancelled.get()) dialog.setTitle("正在校验安装包…"); });
                verify(temporary, release);
                if (cancelled.get() || closed) throw new IOException("下载已取消。");
                failureTitle = "安装包保存失败";
                if (!temporary.renameTo(ready)) throw new IOException("无法保存已校验的安装包。");
                prefs.edit().putString("ready", release.save()).apply();
                File[] older = folder.listFiles();
                if (older != null) for (File file : older) if (!ready.equals(file)) file.delete();
                post(() -> {
                    busy = false; downloading = null; dismiss();
                    if (!cancelled.get()) offer(release, true);
                });
            } catch (Exception e) {
                String title = failureTitle;
                post(() -> {
                    busy = false; downloading = null; dismiss();
                    if (!cancelled.get()) downloadFailed(release, title, reason(e));
                });
            } finally { if (temporary != null) temporary.delete(); }
        });
    }

    private void downloadFailed(GithubRelease release, String title, String detail) {
        dialog = new AlertDialog.Builder(activity).setTitle(title).setMessage(detail)
                .setPositiveButton("重新下载", (d, which) -> download(release))
                .setNegativeButton("关闭", null)
                .setNeutralButton("发布页", (d, which) -> {
                    try {
                        activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.pageUrl())));
                    } catch (android.content.ActivityNotFoundException e) {
                        message("无法打开发布页", release.pageUrl());
                    }
                }).show();
    }

    private void cancelDownload() {
        if (downloading != null) downloading.set(true);
        HttpURLConnection request = connection;
        if (request != null) request.disconnect();
    }

    private void requestInstall(GithubRelease release) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            try {
                prefs.edit().putBoolean("permissionReturn", true).apply();
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (RuntimeException e) {
                prefs.edit().remove("permissionReturn").apply();
                message("安装权限", "请在系统设置中允许词序安装应用，再回到「检查更新」继续。");
            }
            return;
        }
        install(release);
    }

    public void onResume() {
        if (closed || !prefs.getBoolean("permissionReturn", false)) return;
        prefs.edit().remove("permissionReturn").apply();
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            message("安装权限", "尚未允许安装。已保留安装包，可从「检查更新」继续。");
            return;
        }
        try {
            install(GithubRelease.restore(prefs.getString("ready", "")));
        } catch (Exception e) {
            prefs.edit().remove("ready").apply();
            message("安装更新", "安装包已失效，请重新检查更新。");
        }
    }

    private void install(GithubRelease release) {
        if (busy || closed) return;
        busy = true;
        worker.execute(() -> {
            File file = readyFile(release);
            try {
                verify(file, release);
                Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", file);
                Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.setClipData(ClipData.newRawUri("Wordfolio APK", uri));
                post(() -> {
                    busy = false;
                    try { activity.startActivity(intent); }
                    catch (RuntimeException e) { message("无法启动安装", "请检查系统安装程序和安装权限后重试。"); }
                });
            } catch (Exception e) {
                file.delete(); prefs.edit().remove("ready").apply();
                post(() -> {busy = false; message("安装包校验失败", reason(e));});
            }
        });
    }

    private File readyFile(GithubRelease release) {
        return new File(new File(directory, "verified"), "wordfolio-" + release.version + "-" + release.digest + ".apk");
    }

    private GithubRelease cachedRelease(String installed) {
        String json = prefs.getString("ready", null);
        if (json == null) return null;
        GithubRelease release = null;
        try {
            release = GithubRelease.restore(json);
            if (GithubRelease.newer(release.version, installed)) {
                verify(readyFile(release), release);
                return release;
            }
        } catch (Exception ignored) { /* Invalid cache entries are replaced from the official release. */ }
        if (release != null) readyFile(release).delete();
        prefs.edit().remove("ready").apply();
        return null;
    }

    @SuppressWarnings("deprecation")
    private void verify(File file, GithubRelease release) throws Exception {
        if (!file.isFile() || file.length() != release.bytes) throw new IOException("安装包不完整，请重新下载。");
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] chunk = new byte[32768];
            int read;
            while ((read = input.read(chunk)) != -1) sha.update(chunk, 0, read);
        }
        StringBuilder checksum = new StringBuilder(64);
        for (byte b : sha.digest()) checksum.append(String.format(Locale.ROOT, "%02x", b & 255));
        if (!release.digest.contentEquals(checksum)) throw new IOException("SHA-256 校验失败，请重新下载。");

        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageManager pm = activity.getPackageManager();
        PackageInfo installed = pm.getPackageInfo(activity.getPackageName(), flags);
        PackageInfo apk = pm.getPackageArchiveInfo(file.getAbsolutePath(), flags);
        if (apk == null || !installed.packageName.equals(apk.packageName) || !release.version.equals(apk.versionName)
                || !GithubRelease.newer(release.version, installed.versionName) || code(apk) <= code(installed))
            throw new IOException("安装包的应用或版本与发布记录不符。");
        Set<Signature> signers = signers(apk);
        if (signers.isEmpty() || !signers.equals(signers(installed))) throw new IOException("安装包签名与当前应用不一致。");
    }

    @SuppressWarnings("deprecation")
    private static Set<Signature> signers(PackageInfo info) {
        Signature[] signatures = info.signatures;
        if (Build.VERSION.SDK_INT >= 28) signatures = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        return signatures == null ? new HashSet<>() : new HashSet<>(Arrays.asList(signatures));
    }

    @SuppressWarnings("deprecation")
    private static long code(PackageInfo info) { return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode; }

    private String reason(Exception e) {
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException)
            return "未能连接 GitHub，请检查网络后重试。";
        if (e instanceof javax.net.ssl.SSLException) return "安全连接失败，请检查设备时间与网络。";
        return e instanceof IOException && e.getMessage() != null ? e.getMessage() : "无法读取更新，请稍后重试。";
    }

    private void post(Runnable ui) { main.post(() -> { if (!closed && !activity.isFinishing() && !activity.isDestroyed()) ui.run(); }); }
    private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
    private void message(String title, String text) {
        dialog = new AlertDialog.Builder(activity).setTitle(title).setMessage(text).setPositiveButton("好", null).show();
    }
    private void dismiss() { if (dialog != null) {dialog.dismiss(); dialog = null;} }

    public void close() {
        closed = true;
        cancelDownload();
        worker.shutdownNow();
        dismiss();
    }
}
