package cn.lanprint.assistant;

import android.app.Activity;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A private snapshot lets Android and vendor print services consume the reviewed pages. */
final class SystemPrint extends PrintDocumentAdapter {
    private static final java.util.concurrent.atomic.AtomicInteger ACTIVE = new java.util.concurrent.atomic.AtomicInteger();
    static boolean active() { return ACTIVE.get() > 0; }
    private final File snapshot;
    private final int count;
    private final String name;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    SystemPrint(File source, String title, int[] pages, int total) throws Exception {
        this.name = Printer.label(title,"文档") + (title.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf") ? "" : ".pdf");
        this.count = pages.length;
        if (count == total) {
            snapshot = File.createTempFile("lanprint-system-",".pdf",source.getParentFile());
            try { Files.copy(source.toPath(),snapshot.toPath(), StandardCopyOption.REPLACE_EXISTING); }
            catch (Exception e) { snapshot.delete(); throw e; }
        } else snapshot = PageOutput.selected(source,pages,true,false,msg -> { });
        ACTIVE.incrementAndGet();
    }

    void open(Activity activity, String paper) throws Exception {
        PrintManager manager = activity.getSystemService(PrintManager.class);
        PrintAttributes.MediaSize media;
        switch (paper) {
            case "A3": media = PrintAttributes.MediaSize.ISO_A3; break;
            case "A5": media = PrintAttributes.MediaSize.ISO_A5; break;
            case "Letter": media = PrintAttributes.MediaSize.NA_LETTER; break;
            case "Legal": media = PrintAttributes.MediaSize.NA_LEGAL; break;
            case "4x6": media = new PrintAttributes.MediaSize("na_index-4x6_4x6in","4 × 6",4000,6000); break;
            default: media = PrintAttributes.MediaSize.ISO_A4;
        }
        if (manager == null || manager.print(name,this,new PrintAttributes.Builder().setMediaSize(media).build()) == null)
            throw new IOException("请在安卓设置中启用打印服务。");
    }

    @Override public void onLayout(PrintAttributes old, PrintAttributes current, CancellationSignal signal,
            LayoutResultCallback result, Bundle extras) {
        if (signal.isCanceled()) { result.onLayoutCancelled(); return; }
        result.onLayoutFinished(new PrintDocumentInfo.Builder(name).setPageCount(count)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(),old == null);
    }

    @Override public void onWrite(PageRange[] ranges, ParcelFileDescriptor fd, CancellationSignal signal,
            WriteResultCallback result) {
        worker.execute(() -> {
            File partial = null;
            boolean ok = false;
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(fd)) {
                ArrayList<Integer> selected = new ArrayList<>();
                for (int i=0; i<count; i++) {
                    for (PageRange range : ranges) if (i>=range.getStart() && i<=range.getEnd()) { selected.add(i); break; }
                }
                if (selected.isEmpty()) throw new IOException("没有可打印的页面");
                signal.throwIfCanceled();
                if (selected.size() < count) {
                    int[] ids = new int[selected.size()];
                    for (int i=0; i<ids.length; i++) ids[i] = selected.get(i);
                    partial = PageOutput.selected(snapshot,ids,true,false,msg -> signal.throwIfCanceled());
                }
                try (FileInputStream in = new FileInputStream(partial == null ? snapshot : partial)) {
                    byte[] data = new byte[65536];
                    for (int n; (n=in.read(data)) != -1;) {
                        signal.throwIfCanceled();
                        out.write(data,0,n);
                    }
                }
                out.flush();
                ok = true;
            } catch (Exception e) { ok = false; }
            finally { if (partial != null) partial.delete(); }
            if (signal.isCanceled()) result.onWriteCancelled();
            else if (!ok) result.onWriteFailed("导出打印页面失败，请缩小页码范围后重试。");
            else result.onWriteFinished(ranges);
        });
    }

    @Override public void onFinish() {
        if (!worker.isShutdown()) {
            worker.execute(() -> { snapshot.delete(); ACTIVE.decrementAndGet(); });
            worker.shutdown();
        }
    }
}
