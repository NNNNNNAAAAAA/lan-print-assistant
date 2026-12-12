package cn.lanprint.assistant;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Checks on foreground entry. Only the user can launch Android's installer. */
final class AppUpdates {
    private static final long INTERVAL = 12 * 60 * 60 * 1000L;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private final MainActivity app;
    private final SharedPreferences prefs;
    private final File apk, part;
    final String version;
    private Future<?> task;
    private TextView status;
    private Button action;
    private CheckBox auto;
    private boolean running, stopped;
    private volatile boolean closed;
    private String detail = "";
    private GitHubReleases.Release available;
    private boolean ready;

    AppUpdates(MainActivity app) {
        this.app = app;
        try { version = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName; }
        catch (Exception e) { throw new IllegalStateException(e); }
        prefs = app.getSharedPreferences("github_releases", Context.MODE_PRIVATE);
        // Upgrade from the private build without reading, decrypting or transmitting its token.
        if (prefs.contains("sealed") || prefs.contains("iv"))
            prefs.edit().remove("sealed").remove("iv").remove("checked").apply();
        WORKER.execute(() -> {
            try {
                java.security.KeyStore keys=java.security.KeyStore.getInstance("AndroidKeyStore");
                keys.load(null);
                if (keys.containsAlias("lanprint.github.read")) keys.deleteEntry("lanprint.github.read");
            } catch (Exception ignored) { }
        });
        apk = new File(app.getCacheDir(), UpdateInstaller.FILENAME);
        part = new File(app.getCacheDir(), "github-update.part");
        boolean upgraded = !version.equals(prefs.getString("base", ""));
        if (upgraded) prefs.edit().remove("checked").remove("pending").putString("base", version).apply();
        WORKER.execute(() -> { part.delete(); if (upgraded) apk.delete(); });
    }

    void bind(LinearLayout card) {
        status = app.text("", 14, MainActivity.INK, false);
        card.addView(status);
        auto = new CheckBox(app);
        auto.setText("自动检查并在非计费 Wi-Fi 下下载");
        auto.setChecked(prefs.getBoolean("auto", true));
        auto.setOnCheckedChangeListener((v, checked) -> {
            prefs.edit().putBoolean("auto", checked).apply();
            if (checked) resume();
        });
        card.addView(auto);
        action = app.button("", true, v -> {
            if (running) { cancel(); return; }
            if (ready) { install(); return; }
            if (available == null) { check(false); return; }
            if (wifi()) check(true);
            else new AlertDialog.Builder(app).setTitle("使用当前网络下载？")
                .setMessage("安装包约 " + mib(available) + " MiB，可能消耗移动流量。")
                .setPositiveButton("下载", (d,w) -> check(true))
                .setNegativeButton("稍后", null).show();
        });
        app.gap(card, 6);
        card.addView(action);
        render();
    }

    private void render() {
        if (closed || status == null) return;
        status.setText(detail.isEmpty() ? "当前版本 " + version + " · GitHub 公开发布，无需登录" : detail);
        auto.setEnabled(!running);
        action.setEnabled(!stopped);
        action.setText(running ? (stopped ? "请稍候…" : "取消检查或下载")
            : ready ? "安装 " + available.version : available != null ? "下载更新" : "立即检查更新");
    }

    void resume() {
        if (closed || running || ready || !prefs.getBoolean("auto", true)) return;
        long elapsed = System.currentTimeMillis() - prefs.getLong("checked", 0);
        if (elapsed < 0 || elapsed >= INTERVAL || (prefs.getBoolean("pending", false) && wifi()))
            check(false);
    }

    void close() {
        closed = true;
        if (task != null) task.cancel(true);
    }

    private boolean wifi() {
        ConnectivityManager manager = app.getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = manager.getNetworkCapabilities(manager.getActiveNetwork());
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    private void cancel() {
        stopped = true;
        render();
        task.cancel(true);
        WORKER.execute(() -> finish("已取消本次更新", null, false));
    }

    private void check(boolean manualDownload) {
        if (closed || running) return;
        running = true;
        detail = "正在检查 GitHub 正式版本…";
        render();
        task = WORKER.submit(() -> {
            try {
                String[] abis = android.os.Build.SUPPORTED_ABIS;
                GitHubReleases.Release release = GitHubReleases.latest(
                        abis.length > 0 && "arm64-v8a".equals(abis[0]));
                boolean newer = release.newerThan(version);
                prefs.edit().putLong("checked", System.currentTimeMillis()).putBoolean("pending", newer).apply();
                if (!newer) {
                    apk.delete();
                    finish("当前已是最新版本 " + version, null, false);
                    return;
                }
                if (!matches(apk, release)) {
                    apk.delete();
                    if (!manualDownload && (!wifi() || !prefs.getBoolean("auto", true))) {
                        finish("发现 " + release.version + " · " + mib(release) + " MiB，可手动下载。", release, false);
                        return;
                    }
                    if (apk.getParentFile().getUsableSpace() < release.size + 16 * 1024 * 1024)
                        throw new IOException("空间不足，请清理后重试。");
                    GitHubReleases.download(release, part, p -> {
                        if (closed || (!manualDownload && !wifi())) throw new IllegalStateException();
                        app.runOnUiThread(() -> {
                            if (!stopped && !closed) {
                                detail = "正在下载 " + release.version + " · " + p + "%";
                                render();
                            }
                        });
                    });
                    if (!part.renameTo(apk)) throw new IOException("无法保存安装包，请重试。");
                }
                try { UpdateInstaller.verify(app, apk, release.version); }
                catch (Exception e) { apk.delete(); throw e; }
                finish("版本 " + release.version + " 已下载并通过校验。安装时应用会关闭。", release, true);
            } catch (GitHubReleases.UpdateException e) {
                finish(e.getMessage(), null, false);
            } catch (IOException e) {
                finish(e.getMessage(), null, false);
            } catch (Exception e) {
                finish("更新失败，请重新检查。", null, false);
            } finally { part.delete(); }
        });
    }

    private void finish(String message, GitHubReleases.Release release, boolean verified) {
        app.runOnUiThread(() -> {
            if (closed) return;
            running = stopped = false;
            detail = message;
            available = release;
            ready = verified;
            render();
            app.updateHint(available != null);
        });
    }

    private void install() {
        if (!app.canInstallUpdate()) return;
        try { UpdateInstaller.install(app); }
        catch (Exception e) {
            ready = false;
            available = null;
            detail = e.getMessage();
            render();
        }
    }

    private static long mib(GitHubReleases.Release r) { return (r.size + 1048575) / 1048576; }

    private static boolean matches(File file, GitHubReleases.Release release) throws Exception {
        if (!file.isFile() || file.length() != release.size) return false;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buf = new byte[65536];
            for (int n; (n = input.read(buf)) != -1;) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                digest.update(buf, 0, n);
            }
        }
        StringBuilder actual = new StringBuilder();
        for (byte b : digest.digest()) actual.append(String.format(Locale.ROOT, "%02x", b & 255));
        return release.sha256.equals(actual.toString());
    }
}
