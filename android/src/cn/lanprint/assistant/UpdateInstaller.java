package cn.lanprint.assistant;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.Settings;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Validates one private update APK, then asks Android to confirm its installation. */
public final class UpdateInstaller {
    static final String AUTHORITY = "cn.lanprint.assistant.update";
    static final String FILENAME = "github-update.apk";
    static final String MIME = "application/vnd.android.package-archive";
    static final Uri URI = Uri.parse("content://" + AUTHORITY + "/" + FILENAME);
    private static volatile Verified verified;

    private UpdateInstaller() { }

    /** Run after the downloader's checksum check, on its background worker. */
    @SuppressWarnings("deprecation")
    public static synchronized void verify(Context context, File apk, String expectedVersion) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper())
            throw new IllegalStateException("请在后台校验更新安装包");
        verified = null;
        File fixed = fixedFile(context);
        if (apk == null || !fixed.equals(apk.getCanonicalFile()))
            throw new IOException("更新文件位置不正确，请重新下载");
        Verified before = snapshot(fixed);
        if (before.size < 1024) throw new IOException("更新安装包不完整，请重新下载");
        String version = normalizedVersion(expectedVersion);
        PackageManager manager = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo candidate = manager.getPackageArchiveInfo(fixed.getPath(), flags);
        if (candidate == null) throw new IOException("无法识别更新安装包，请重新下载");
        PackageInfo current = manager.getPackageInfo(context.getPackageName(), flags);
        if (!context.getPackageName().equals(candidate.packageName))
            throw new IOException("更新安装包不属于本应用，已停止安装");
        if (!version.equals(candidate.versionName))
            throw new IOException("安装包版本与本次更新不一致，请重新检查更新");
        if (versionCode(candidate) <= versionCode(current))
            throw new IOException("安装包不是更新版本，无需安装或降级");
        Set<String> installedSigners = signers(current), downloadedSigners = signers(candidate);
        if (installedSigners.isEmpty() || !installedSigners.equals(downloadedSigners))
            throw new IOException("更新安装包签名与已安装应用不一致，已停止安装");
        if (candidate.applicationInfo == null || candidate.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT)
            throw new IOException("此更新不支持当前 Android 版本");
        verifyAbi(fixed);
        Verified after = snapshot(fixed);
        if (!before.sameFile(after)) throw new IOException("校验期间更新文件发生变化，请重新下载");
        verified = after;
    }

    /** Main-thread UI handoff only: no APK parsing, hashing, or large-file reads here. */
    public static void install(Activity activity) throws Exception {
        if (Looper.myLooper() != Looper.getMainLooper())
            throw new IllegalStateException("请在主线程打开安装确认");
        if (activity.isFinishing() || activity.isDestroyed())
            throw new IOException("页面已关闭，请返回应用后重试");
        checkedFile(activity);
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            Intent permission = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + activity.getPackageName()));
            try { activity.startActivity(permission); }
            catch (RuntimeException e) { throw new IOException("无法打开安装权限设置，请在系统设置中允许本应用安装未知应用", e); }
            Toast.makeText(activity, "请允许本应用安装更新，然后返回并再次点安装", Toast.LENGTH_LONG).show();
            return;
        }
        Intent install = new Intent(Intent.ACTION_VIEW).setDataAndType(URI, MIME);
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        install.setClipData(ClipData.newRawUri("应用更新", URI));
        try { activity.startActivity(install); }
        catch (RuntimeException e) { throw new IOException("无法打开系统安装页面，请稍后重试", e); }
    }

    static File checkedFile(Context context) throws IOException {
        File fixed = fixedFile(context);
        Verified expected = verified;
        if (expected == null || !fixed.getPath().equals(expected.path))
            throw new IOException("更新安装包尚未校验，或应用已重新启动，请重新检查更新");
        if (!expected.sameFile(snapshot(fixed))) {
            verified = null;
            throw new IOException("更新文件已变化，请重新下载并校验");
        }
        return fixed;
    }

    static void checkUri(Uri uri) {
        if (!URI.equals(uri)) throw new SecurityException("仅允许读取已校验的更新安装包");
    }

    static void checkOpened(ParcelFileDescriptor file) throws IOException {
        Verified expected = verified;
        if (expected == null) throw new IOException("请重新检查更新并校验安装包");
        try {
            StructStat info = Os.fstat(file.getFileDescriptor());
            if (!OsConstants.S_ISREG(info.st_mode) || info.st_dev != expected.device
                    || info.st_ino != expected.inode || info.st_size != expected.size
                    || info.st_mtime != expected.seconds)
                throw new IOException("更新文件已变化，请重新下载并校验");
        } catch (android.system.ErrnoException e) {
            throw new IOException("无法读取已校验的更新安装包", e);
        }
    }

    private static File fixedFile(Context context) throws IOException {
        File parent = context.getCacheDir().getCanonicalFile();
        File fixed = new File(parent, FILENAME);
        if (!fixed.equals(fixed.getCanonicalFile())) throw new IOException("更新文件位置无效，请重新下载");
        return fixed;
    }

    private static Verified snapshot(File file) throws IOException {
        try {
            StructStat info = Os.lstat(file.getPath());
            if (!OsConstants.S_ISREG(info.st_mode) || info.st_size <= 0)
                throw new IOException("更新安装包不存在或不可读取，请重新下载");
            return new Verified(file.getPath(), info.st_dev, info.st_ino, info.st_size,
                info.st_mtime, file.lastModified());
        } catch (android.system.ErrnoException e) {
            throw new IOException("更新安装包不存在或不可读取，请重新下载", e);
        }
    }

    private static String normalizedVersion(String expected) throws IOException {
        String value = expected == null ? "" : expected.trim();
        if (value.length() > 1 && (value.charAt(0) == 'v' || value.charAt(0) == 'V')
                && Character.isDigit(value.charAt(1))) value = value.substring(1);
        if (value.length() > 80 || !value.matches("[0-9][0-9A-Za-z.+_-]*"))
            throw new IOException("更新版本信息无效，请重新检查更新");
        return value;
    }

    @SuppressWarnings("deprecation")
    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : ((long)info.versionCode & 0xffffffffL);
    }

    @SuppressWarnings("deprecation")
    private static Set<String> signers(PackageInfo info) throws Exception {
        Signature[] values = Build.VERSION.SDK_INT >= 28
            ? (info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners()) : info.signatures;
        Set<String> result = new HashSet<>();
        if (values != null) for (Signature value : values) {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray());
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            result.add(hex.toString());
        }
        return result;
    }

    private static void verifyAbi(File apk) throws IOException {
        Set<String> packageAbis = new HashSet<>();
        try (ZipFile zip = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.startsWith("lib/") || !name.endsWith(".so")) continue;
                String[] parts = name.split("/", 3);
                if (parts.length == 3 && !parts[2].contains("/")) packageAbis.add(parts[1]);
            }
        }
        String[] devices = Build.SUPPORTED_ABIS;
        String first = devices.length == 0 ? "" : devices[0];
        if (first.equals("x86_64")) {
            if (packageAbis.contains("x86_64")) return; // Local QA emulator only.
            throw new IOException("此安装包不适用于当前测试设备，请使用 x86_64 测试版");
        }
        if (!first.equals("arm64-v8a") && !first.equals("armeabi-v7a"))
            throw new IOException("当前设备架构暂不支持此更新");
        for (String abi : devices) {
            if ((abi.equals("arm64-v8a") || abi.equals("armeabi-v7a")) && packageAbis.contains(abi)) return;
        }
        throw new IOException("更新安装包不适用于这台手机，请下载 ARM 手机版本");
    }

    private static final class Verified {
        final String path;
        final long device, inode, size, seconds, modified;
        Verified(String path, long device, long inode, long size, long seconds, long modified) {
            this.path = path; this.device = device; this.inode = inode;
            this.size = size; this.seconds = seconds; this.modified = modified;
        }
        boolean sameFile(Verified other) {
            return path.equals(other.path) && device == other.device && inode == other.inode
                && size == other.size && seconds == other.seconds && modified == other.modified;
        }
    }
}
