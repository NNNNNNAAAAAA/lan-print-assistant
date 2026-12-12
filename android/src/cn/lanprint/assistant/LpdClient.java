package cn.lanprint.assistant;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.atomic.AtomicInteger;

/** LPD receive-job with literal, pre-rendered print data and separate acknowledgments. */
final class LpdClient {
    private static final AtomicInteger ID = new AtomicInteger();

    static DirectPrinter.Result submit(Printer printer, PrintOptions settings, File spool,
            DirectPrinter.Progress progress) throws Exception {
        String suffix = String.format(Locale.ROOT,"A%03dandroid",Math.floorMod(ID.incrementAndGet(),1000));
        String control = "Handroid\nPandroid\nJLAN Print\nldf" + suffix + "\nUdf" + suffix + "\nNdocument\n";
        Timer timer = new Timer("print-lpd-timeout",true);
        boolean sending = false;
        try (Socket socket = new Socket()) {
            timer.schedule(new TimerTask() {
                @Override public void run() { try { socket.close(); } catch (IOException ignored) { } }
            }, settings.connectMs + settings.sendSeconds*1000L);
            socket.connect(new InetSocketAddress(printer.host,printer.port),settings.connectMs);
            socket.setSoTimeout(settings.queryMs);
            InputStream in = socket.getInputStream();
            OutputStream out = new BufferedOutputStream(socket.getOutputStream());
            progress.update("正在确认 LPD 队列…");
            command(out,in,"\002" + printer.path + "\n");
            command(out,in,"\002" + control.length() + " cf" + suffix + "\n");
            command(out,in,control + "\0");
            command(out,in,"\003" + spool.length() + " df" + suffix + "\n");
            try (FileInputStream file = new FileInputStream(spool)) {
                byte[] buffer = new byte[65536];
                long total = 0;
                for (int n; (n=file.read(buffer)) != -1;) {
                    if (total % (512*1024) == 0) progress.update("正在发送 LPD " + total*100/spool.length() + "%…");
                    sending = true;
                    out.write(buffer,0,n);
                    total += n;
                }
            }
            command(out,in,"\0");
            return new DirectPrinter.Result("submitted_unconfirmed","LPD 队列已接收数据，请检查实际出纸。");
        } catch (Exception e) {
            if (!sending) throw e;
            return new DirectPrinter.Result("result_unknown","未收到可靠的 LPD 回执，可能已经出纸，请检查打印机。");
        } finally { timer.cancel(); }
    }

    private static void command(OutputStream out, InputStream in, String data) throws IOException {
        out.write(data.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        if (in.read() != 0) throw new IOException("LPD 未确认请求，请检查打印队列名和设备权限。");
    }
}
