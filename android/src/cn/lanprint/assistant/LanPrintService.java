package cn.lanprint.assistant;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintJobInfo;
import android.print.PrinterCapabilitiesInfo;
import android.print.PrinterId;
import android.print.PrinterInfo;
import android.printservice.PrintJob;
import android.printservice.PrintService;
import android.printservice.PrinterDiscoverySession;
import android.util.Base64;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Receives the PDF laid out by an Office app through Android's print framework. */
public final class LanPrintService extends PrintService {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, AtomicBoolean> cancellations = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger active = new java.util.concurrent.atomic.AtomicInteger();
    static boolean hasActiveJob() { return active.get() != 0; }
    private SharedPreferences prefs;
    private boolean connected;
    private volatile boolean destroyed;
    private final SharedPreferences.OnSharedPreferenceChangeListener confirmationListener = (p, key) -> {
        if ("confirm_system_job".equals(key)) main.post(this::applyConfirmation);
    };

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("lan_print", MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(confirmationListener);
    }

    @Override protected void onConnected() {
        super.onConnected();
        connected = true;
        // A reconnect must never automatically repeat a possibly submitted document.
        for (PrintJob job : getActivePrintJobs()) {
            String id = jobId(job);
            if (cancellations.containsKey(id)) continue; // This instance still owns the worker.
            String state = prefs.getString("system_job_" + id, "");
            if ("preparing".equals(state)) {
                state = "failed_before_submission";
                record(id, job.getInfo().getLabel(), state, "文档接收时服务中断，尚未开始发送；没有自动重试");
            } else if ("submitting".equals(state)) {
                state = "result_unknown";
                record(id, job.getInfo().getLabel(), state, "服务中断，发送结果不明；请检查打印机，没有自动重试");
            }
            if (!state.isEmpty()) reconcile(job, state);
        }
        applyConfirmation();
    }

    @Override protected void onDisconnected() {
        connected = false;
        super.onDisconnected();
    }

    @Override protected PrinterDiscoverySession onCreatePrinterDiscoverySession() {
        return new PrinterDiscoverySession() {
            private void publish() {
                PrinterId id = generatePrinterId("hp1320n");
                PrinterCapabilitiesInfo caps = new PrinterCapabilitiesInfo.Builder(id)
                    .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
                    .addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
                    .addMediaSize(PrintAttributes.MediaSize.NA_LETTER, false)
                    .addResolution(new PrintAttributes.Resolution("r150", "150 dpi", 150, 150), true)
                    .setMinMargins(new PrintAttributes.Margins(250, 250, 250, 250))
                    .setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME, PrintAttributes.COLOR_MODE_MONOCHROME)
                    .setDuplexModes(PrintAttributes.DUPLEX_MODE_NONE | PrintAttributes.DUPLEX_MODE_LONG_EDGE | PrintAttributes.DUPLEX_MODE_SHORT_EDGE,
                        PrintAttributes.DUPLEX_MODE_NONE).build();
                String host = prefs.getString("direct_host", "");
                if (host.isEmpty()) { removePrinters(Collections.singletonList(id)); return; }
                addPrinters(Collections.singletonList(new PrinterInfo.Builder(id,
                    "HP 1320N（局域网助手）", PrinterInfo.STATUS_IDLE)
                    .setDescription(host + " · 手机直连 · 黑白")
                    .setCapabilities(caps).build()));
            }
            @Override public void onStartPrinterDiscovery(List<PrinterId> ids) { publish(); }
            @Override public void onStopPrinterDiscovery() { }
            @Override public void onValidatePrinters(List<PrinterId> ids) { publish(); }
            @Override public void onStartPrinterStateTracking(PrinterId id) { publish(); }
            @Override public void onStopPrinterStateTracking(PrinterId id) { }
            @Override public void onDestroy() { }
        };
    }

    @Override protected void onPrintJobQueued(final PrintJob job) {
        final String id = jobId(job);
        String previous = prefs.getString("system_job_" + id, "");
        if (!previous.isEmpty()) { reconcile(job, previous); return; }
        final PrintJobInfo info = job.getInfo();
        final String name = info.getLabel();
        final String host = prefs.getString("direct_host", "");
        if (host.isEmpty()) { job.fail("请先在助手中配置 HP 1320N 专用连接"); return; }
        final int port = prefs.getInt("direct_port", 9100);
        final int copies = info.getCopies();
        final String pages = pageSelection(info.getPages());
        final PrintAttributes attributes = info.getAttributes();
        final PrintAttributes.MediaSize media = attributes.getMediaSize();
        final String paper = media != null && "ISO_A5".equals(media.getId()) ? "A5"
            : media != null && "NA_LETTER".equals(media.getId()) ? "Letter" : "A4";
        final int duplexMode = attributes.getDuplexMode();
        final String duplex = duplexMode == PrintAttributes.DUPLEX_MODE_LONG_EDGE ? "long-edge"
            : duplexMode == PrintAttributes.DUPLEX_MODE_SHORT_EDGE ? "short-edge" : "simplex";
        final ParcelFileDescriptor data;
        try {
            data = job.getDocument().getData(); // PrintDocument methods must run on the main thread.
            if (data == null) throw new IllegalStateException("没有收到可打印的 PDF");
        } catch (Exception e) { job.fail("读取文档失败：" + e.getMessage()); return; }
        if (!record(id, name, "preparing", "正在接收手机应用生成的 PDF")) {
            try { data.close(); } catch (Exception ignored) { }
            job.fail("无法保存任务记录，尚未发送"); return;
        }
        if (!job.start()) {
            try { data.close(); } catch (Exception ignored) { }
            record(id, name, "failed_before_submission", "系统任务没有启动，尚未发送");
            return;
        }
        final AtomicBoolean canceled = new AtomicBoolean(false);
        cancellations.put(id, canceled);
        active.incrementAndGet();
        worker.execute(() -> {
            File pdf = new File(getCacheDir(), "system-" + UUID.randomUUID() + ".pdf");
            try {
                try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(data);
                     FileOutputStream out = new FileOutputStream(pdf)) {
                    byte[] buffer = new byte[65536]; long total = 0; int n;
                    while ((n = in.read(buffer)) != -1) {
                        if (canceled.get()) throw new CancellationException();
                        total += n;
                        if (total > 100L * 1024 * 1024) throw new IllegalArgumentException("文档超过 100 MB");
                        out.write(buffer, 0, n);
                    }
                }
                if (canceled.get()) throw new CancellationException();
                if (!record(id, name, "submitting", "正在转换并发送；不会自动重试"))
                    throw new IllegalStateException("无法保存提交记录，尚未发送");
                DirectPrinter.Result result = DirectPrinter.print(pdf, host, port, pages, copies, paper, duplex, message -> {
                    if (canceled.get()) throw new CancellationException();
                    updateSystemJob(() -> { if (job.isStarted()) job.setStatus(message); });
                });
                final String state = result.state;
                final String message = result.message;
                record(id, name, state, message);
                updateSystemJob(() -> {
                    if (canceled.get()) {
                        record(id, name, "result_unknown", "已停止后续提交；已经发送的数据仍可能打印，请检查出纸");
                        job.cancel();
                    } else {
                        job.block(message + "。请在助手的任务页确认出纸；不要重复提交。");
                    }
                });
            } catch (CancellationException e) {
                record(id, name, "canceled", "提交已取消；没有自动重试");
                updateSystemJob(job::cancel);
            } catch (Exception e) {
                final String message = "任务未完成：" + e.getMessage();
                // DirectPrinter returns result_unknown for every error after a possible write.
                // An exception therefore means that no print bytes were submitted.
                record(id, name, "failed_before_submission", message);
                updateSystemJob(() -> job.fail(message + "。请检查打印机后再决定是否新建任务。"));
            } finally {
                cancellations.remove(id);
                active.decrementAndGet();
                if (pdf.exists()) pdf.delete();
            }
        });
    }

    @Override protected void onRequestCancelPrintJob(PrintJob job) {
        AtomicBoolean canceled = cancellations.get(jobId(job));
        if (canceled != null) {
            canceled.set(true);
            job.setStatus("正在停止提交；已经发送的数据可能仍会打印");
        } else {
            record(jobId(job), job.getInfo().getLabel(), "result_unknown",
                "已结束系统队列记录；实际出纸未确认，未向打印机发送取消命令");
            job.cancel();
        }
    }

    private void reconcile(PrintJob job, String state) {
        if ("canceled".equals(state)) { job.cancel(); return; }
        if ("failed_before_submission".equals(state)) {
            job.fail("上次提交尚未开始发送就中断；没有自动重试，请核对后手动新建任务。");
            return;
        }
        if (job.isQueued() || job.isBlocked()) job.start();
        if ("confirmed_by_user".equals(state)) { job.complete(); return; }
        if (job.isStarted()) job.block("此任务已经处理过，不会自动重打。请在助手中核对出纸记录。");
    }

    private void applyConfirmation() {
        String request = prefs.getString("confirm_system_job", "");
        int separator = request.lastIndexOf(':');
        if (separator <= 0) return;
        String id = request.substring(0, separator);
        if (prefs.getString("system_job_" + id, "").isEmpty()) return;
        if (!record(id, null, "confirmed_by_user", "用户已确认实际出纸")) return;
        prefs.edit().remove("confirm_system_job").apply();
        if (!connected || destroyed) return; // Complete the system job on the next connection.
        for (PrintJob job : getActivePrintJobs()) {
            if (id.equals(jobId(job))) reconcile(job, "confirmed_by_user");
        }
    }

    private void updateSystemJob(Runnable update) {
        main.post(() -> {
            if (!connected || destroyed) return; // Durable local record is reconciled on reconnect.
            try { update.run(); }
            catch (RuntimeException e) { Log.w("LanPrintService", "System print job update unavailable", e); }
        });
    }

    private boolean record(String id, String name, String state, String message) {
        synchronized (LanPrintService.class) {
            try {
                JSONArray old = new JSONArray(prefs.getString("service_jobs", "[]"));
                JSONArray updated = new JSONArray(); JSONObject item = null;
                for (int i = 0; i < old.length(); i++) {
                    JSONObject entry = old.getJSONObject(i);
                    if (id.equals(entry.optString("id"))) item = entry;
                }
                if (item == null) item = new JSONObject().put("id", id).put("created_at", System.currentTimeMillis());
                if (name != null) item.put("name", name);
                item.put("state", state).put("message", message);
                updated.put(item);
                for (int i = 0; i < old.length() && updated.length() < 30; i++) {
                    JSONObject entry = old.getJSONObject(i);
                    if (!id.equals(entry.optString("id"))) updated.put(entry);
                }
                return prefs.edit().putString("system_job_" + id, state)
                    .putString("service_jobs", updated.toString()).commit();
            } catch (Exception e) { return false; }
        }
    }

    private static String jobId(PrintJob job) {
        Parcel parcel = Parcel.obtain();
        try {
            job.getId().writeToParcel(parcel, 0);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(parcel.marshall());
            return Base64.encodeToString(digest, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } finally { parcel.recycle(); }
    }

    private static String pageSelection(PageRange[] ranges) {
        if (ranges == null || ranges.length == 0) return "all";
        StringBuilder value = new StringBuilder();
        for (PageRange range : ranges) {
            if (PageRange.ALL_PAGES.equals(range)) return "all";
            if (value.length() > 0) value.append(',');
            value.append(range.getStart() + 1);
            if (range.getEnd() != range.getStart()) value.append('-').append(range.getEnd() + 1);
        }
        return value.toString();
    }

    @Override public void onDestroy() {
        destroyed = true;
        connected = false;
        prefs.unregisterOnSharedPreferenceChangeListener(confirmationListener);
        for (AtomicBoolean canceled : cancellations.values()) canceled.set(true);
        worker.shutdownNow();
        super.onDestroy();
    }
}
