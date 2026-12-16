package cn.lanprint.assistant;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Worker-thread client for a single local Office conversion. */
final class OfficeConverter {
    static final int RUN = 1, PROGRESS = 2, DONE = 3, FAILED = 4;
    static boolean supports(String filename) {
        return filename != null && filename.toLowerCase(Locale.ROOT).matches("(?s).*\\.(docx?|xlsx?|pptx?|md|markdown|rtf|dxf|tiff?)");
    }

    static File convert(Context context, File source, String filename, DirectPrinter.Progress progress) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("请在后台处理文档");
        Context app = context.getApplicationContext();
        if (!supports(filename) || !source.isFile() || !source.getCanonicalFile().getParentFile().equals(app.getCacheDir().getCanonicalFile()))
            throw new IOException("请重新选择要打开的文件");
        File output = File.createTempFile("office-", ".pdf", app.getCacheDir());
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<String> result = new AtomicReference<>();
        final String disconnected = "文档排版意外中断。请检查文件是否损坏或过大。";
        Messenger reply = new Messenger(new Handler(Looper.getMainLooper(), msg -> {
            if (finished.getCount() == 0) return true;
            String text = msg.getData().getString("message", "");
            if (msg.what == PROGRESS) { progress.update(text); return true; }
            if (result.compareAndSet(null, msg.what == DONE ? "" : text.isEmpty() ? disconnected : text)) finished.countDown();
            return true;
        }));
        ServiceConnection link = new ServiceConnection() {
            private void fail() { if (result.compareAndSet(null, disconnected)) finished.countDown(); }
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                if (finished.getCount() == 0) return;
                Message msg = Message.obtain(null, RUN);
                msg.getData().putString("source", source.getName());
                msg.getData().putString("output", output.getName());
                msg.replyTo = reply;
                try { new Messenger(binder).send(msg); } catch (RemoteException e) { fail(); }
            }
            @Override public void onServiceDisconnected(ComponentName name) { fail(); }
            @Override public void onBindingDied(ComponentName name) { fail(); }
            @Override public void onNullBinding(ComponentName name) { fail(); }
        };
        boolean bound = false, ok = false;
        try {
            bound = app.bindService(new Intent(app, OfficeService.class), link, Context.BIND_AUTO_CREATE);
            if (!bound) throw new IOException("无法启动本机排版服务");
            if (!finished.await(150, TimeUnit.SECONDS)) throw new IOException("排版超时，请尝试较小的文件");
            if (!"".equals(result.get())) throw new IOException(result.get());
            if (!output.isFile() || output.length() < 5) throw new IOException("无法生成预览，请检查文档");
            ok = true;
            return output;
        } finally {
            finished.countDown();
            if (bound) app.unbindService(link);
            if (!ok) output.delete();
        }
    }
}
