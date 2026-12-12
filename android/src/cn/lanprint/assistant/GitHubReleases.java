package cn.lanprint.assistant;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/** Fixed-repository release access. Anonymous HTTPS only, with an explicit redirect allowlist. */
public final class GitHubReleases {
    private static final String API = "https://api.github.com/repos/NNNNNNAAAAAA/lan-print-assistant/releases/";
    private static final int MAX_METADATA = 1024 * 1024;
    private static final long MAX_ASSET = 320L * 1024 * 1024;
    private static final Pattern VERSION = Pattern.compile("(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)");
    private static final Pattern DIGEST = Pattern.compile("sha256:[0-9a-fA-F]{64}");

    private GitHubReleases() { }

    /** A sanitized user-facing error; it never includes an upstream URL, body, or cause. */
    public static final class UpdateException extends Exception {
        public final String kind;
        private UpdateException(String kind, String message) {
            super(message);
            this.kind = kind;
        }
    }

    public static final class Release {
        public final String version;
        public final String sha256;
        public final long size;
        public final long assetId;

        private Release(String version, String sha256, long size, long assetId) {
            this.version = version;
            this.sha256 = sha256;
            this.size = size;
            this.assetId = assetId;
        }

        /** Only canonical X.Y.Z is accepted. Components do not overflow an int/long. */
        public boolean newerThan(String current) {
            if (current == null || !VERSION.matcher(current).matches()) {
                throw new IllegalArgumentException("当前版本号无效，请联系应用维护者。");
            }
            String[] wanted = version.split("\\.");
            String[] installed = current.split("\\.");
            for (int i = 0; i < 3; i++) {
                int order = Integer.compare(wanted[i].length(), installed[i].length());
                if (order == 0) order = wanted[i].compareTo(installed[i]);
                if (order != 0) return order > 0;
            }
            return false;
        }
    }

    public static Release latest(boolean preferArm64) throws Exception {
        HttpURLConnection connection = null;
        try {
            checkCanceled();
            long deadline = deadline(45);
            connection = connect(new URL(API + "latest"), false);
            int status = connection.getResponseCode();
            checkCanceled();
            if (status != 200) throw responseError(status, true);
            long declared = connection.getContentLengthLong();
            if (declared > MAX_METADATA) throw error("metadata", "更新信息过大，已停止读取。");
            final byte[] bytes;
            try (InputStream stream = connection.getInputStream()) {
                bytes = readMetadata(stream, deadline);
            }
            String text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
            JSONTokener parser = new JSONTokener(text);
            Object value = parser.nextValue();
            if (!(value instanceof JSONObject) || parser.nextClean() != 0) {
                throw error("metadata", "更新信息格式无效，请稍后重试。");
            }
            return parseRelease((JSONObject) value, preferArm64);
        } catch (UpdateException e) {
            throw e;
        } catch (CharacterCodingException e) {
            throw error("metadata", "更新信息格式无效，请稍后重试。");
        } catch (IOException e) {
            checkCanceled();
            throw error("network", "无法连接 GitHub，请检查网络后重试。");
        } catch (Exception e) {
            throw error("metadata", "更新信息格式无效，请稍后重试。");
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    // Kept separate so selection and validation can be exercised without any network.
    static Release parseRelease(JSONObject metadata) throws UpdateException {
        return parseRelease(metadata, false);
    }

    static Release parseRelease(JSONObject metadata, boolean preferArm64) throws UpdateException {
        if (!Boolean.FALSE.equals(metadata.opt("draft"))
                || !Boolean.FALSE.equals(metadata.opt("prerelease"))) {
            throw error("metadata", "没有可用的正式更新版本。");
        }
        Object tagValue = metadata.opt("tag_name");
        if (!(tagValue instanceof String)) throw error("metadata", "更新版本号无效。");
        String tag = (String) tagValue;
        if (tag.length() > 96 || !tag.startsWith("v") || !VERSION.matcher(tag.substring(1)).matches()) {
            throw error("metadata", "更新版本号无效。");
        }
        String version = tag.substring(1);
        String expected = "LAN-Print-Assistant-" + version + "-mobile.apk";
        Object assetsValue = metadata.opt("assets");
        if (!(assetsValue instanceof JSONArray)) throw error("metadata", "正式版本没有可用的手机安装包。");
        JSONArray assets = (JSONArray) assetsValue;
        if (preferArm64) {
            String compact = "LAN-Print-Assistant-" + version + "-arm64.apk";
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset != null && compact.equals(asset.opt("name"))) {
                    expected = compact;
                    break;
                }
            }
        }
        Release result = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null || !expected.equals(asset.opt("name"))) continue;
            if (result != null || !"uploaded".equals(asset.opt("state"))) {
                throw error("metadata", "手机安装包信息不完整或重复。");
            }
            long size = positiveInteger(asset.opt("size"));
            long id = positiveInteger(asset.opt("id"));
            if (size > MAX_ASSET) throw error("metadata", "手机安装包超过 320 MiB，已停止下载。");
            Object digest = asset.opt("digest");
            if (!(digest instanceof String) || !DIGEST.matcher((String) digest).matches()) {
                throw error("metadata", "安装包缺少 GitHub SHA-256 校验值，已停止更新。");
            }
            result = new Release(version, ((String) digest).substring(7).toLowerCase(Locale.ROOT), size, id);
        }
        if (result == null) throw error("metadata", "正式版本没有可用的手机安装包。");
        return result;
    }

    public static void download(Release release, File destination,
            IntConsumer progress) throws Exception {
        HttpURLConnection connection = null;
        boolean complete = false;
        try {
            checkCanceled();
            if (release == null || release.size < 1 || release.size > MAX_ASSET
                    || release.assetId < 1 || !release.sha256.matches("[0-9a-f]{64}")) {
                throw error("metadata", "安装包信息无效，请重新检查更新。");
            }
            if (destination == null || destination.isDirectory()) {
                throw error("storage", "无法创建更新临时文件。");
            }
            long deadline = deadline(10 * 60);
            URL next = new URL(API + "assets/" + release.assetId);
            boolean apiRequest = true;
            for (int redirects = 0; ; redirects++) {
                checkTime(deadline);
                connection = connect(next, true);
                int status = connection.getResponseCode();
                checkCanceled();
                if (status == 200) break;
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    if (redirects >= 3) throw error("network", "下载跳转次数过多，请重新检查更新。");
                    next = allowedDownloadUrl(connection.getHeaderField("Location"));
                    apiRequest = false;
                    connection.disconnect();
                    connection = null;
                    continue;
                }
                throw responseError(status, apiRequest);
            }
            long declared = connection.getContentLengthLong();
            if (declared >= 0 && declared != release.size) {
                throw error("integrity", "安装包大小与发布信息不符，已停止更新。");
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            FileOutputStream output;
            try { output = new FileOutputStream(destination, false); }
            catch (IOException | SecurityException e) { throw error("storage", "无法写入更新文件，请检查存储空间。"); }
            long received = 0;
            int lastProgress = 0;
            try (FileOutputStream stream = output; InputStream input = connection.getInputStream()) {
                notifyProgress(progress, 0);
                byte[] buffer = new byte[64 * 1024];
                while (true) {
                    checkTime(deadline);
                    int count = input.read(buffer);
                    checkTime(deadline);
                    if (count < 0) break;
                    if (count == 0) continue;
                    received += count;
                    if (received > release.size || received > MAX_ASSET) {
                        throw error("integrity", "安装包超过发布大小，已停止更新。");
                    }
                    digest.update(buffer, 0, count);
                    try { stream.write(buffer, 0, count); }
                    catch (IOException e) { throw error("storage", "更新文件写入失败，请检查存储空间。"); }
                    // Reserve 100% for a fully downloaded and verified file.
                    int percent = (int) Math.min(99, received * 100 / release.size);
                    if (percent != lastProgress) {
                        notifyProgress(progress, percent);
                        lastProgress = percent;
                    }
                }
                if (received != release.size || !hex(digest.digest()).equals(release.sha256)) {
                    throw error("integrity", "安装包大小或 SHA-256 校验失败，文件已丢弃。");
                }
                try { stream.flush(); stream.getFD().sync(); }
                catch (IOException e) { throw error("storage", "更新文件保存失败，请检查存储空间。"); }
            }
            checkTime(deadline);
            notifyProgress(progress, 100);
            complete = true;
        } catch (UpdateException e) {
            throw e;
        } catch (IOException e) {
            checkCanceled();
            throw error("network", "下载连接中断，请检查网络后重试。");
        } catch (Exception e) {
            checkCanceled();
            throw error("network", "更新下载未完成，请稍后重试。");
        } finally {
            if (connection != null) connection.disconnect();
            if (!complete && destination != null && destination.isFile()) destination.delete();
        }
    }

    private static HttpURLConnection connect(URL url, boolean binary) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(binary ? 30000 : 15000);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setRequestProperty("User-Agent", "LAN-Print-Assistant");
        connection.setRequestProperty("Accept-Encoding", "identity");
        connection.setRequestProperty("Accept", binary ? "application/octet-stream" : "application/vnd.github+json");

        return connection;
    }

    private static URL allowedDownloadUrl(String location) throws UpdateException {
        try {
            URI uri = new URI(location == null ? "" : location);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getRawUserInfo() != null
                    || uri.getRawFragment() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                    || !("release-assets.githubusercontent.com".equalsIgnoreCase(host)
                        || "objects.githubusercontent.com".equalsIgnoreCase(host))) {
                throw error("metadata", "GitHub 返回了不受信任的下载地址，已停止更新。");
            }
            return uri.toURL();
        } catch (UpdateException e) {
            throw e;
        } catch (Exception e) {
            throw error("metadata", "GitHub 返回了无效的下载地址，已停止更新。");
        }
    }

    private static byte[] readMetadata(InputStream stream, long deadline) throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        while (true) {
            checkTime(deadline);
            int count = stream.read(buffer);
            checkTime(deadline);
            if (count < 0) return data.toByteArray();
            if (data.size() + count > MAX_METADATA) throw error("metadata", "更新信息过大，已停止读取。");
            data.write(buffer, 0, count);
        }
    }

    private static long positiveInteger(Object value) throws UpdateException {
        try {
            if (!(value instanceof Number) || !value.toString().matches("[1-9][0-9]*")) throw new NumberFormatException();
            long number = Long.parseLong(value.toString());
            if (number <= 0) throw new NumberFormatException();
            return number;
        } catch (Exception e) {
            throw error("metadata", "安装包编号或大小无效。");
        }
    }

    private static UpdateException responseError(int status, boolean api) {
        if (api && (status == 401 || status == 404)) {
            return error("access", "尚未找到公开正式版本，请稍后重试。");
        }
        if (status == 429 || status == 403) return error("network", "GitHub 暂时限制访问，请稍后重试。");
        return error("network", "GitHub 暂时无法提供更新，请稍后重试。");
    }

    private static String hex(byte[] bytes) {
        char[] result = new char[bytes.length * 2];
        final char[] alphabet = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            result[i * 2] = alphabet[(bytes[i] & 255) >>> 4];
            result[i * 2 + 1] = alphabet[bytes[i] & 15];
        }
        return new String(result);
    }

    private static long deadline(int seconds) { return System.nanoTime() + seconds * 1_000_000_000L; }
    private static void checkTime(long deadline) throws UpdateException {
        checkCanceled();
        if (System.nanoTime() - deadline >= 0) throw error("network", "更新请求超时，请稍后重试。");
    }
    private static void checkCanceled() throws UpdateException {
        if (Thread.interrupted()) {
            Thread.currentThread().interrupt();
            throw error("canceled", "更新下载已取消。");
        }
    }
    private static void notifyProgress(IntConsumer progress, int value) throws UpdateException {
        if (progress != null) {
            try { progress.accept(value); }
            catch (RuntimeException e) { throw error("canceled", "更新下载已取消。"); }
        }
    }
    private static UpdateException error(String kind, String message) { return new UpdateException(kind, message); }
}
