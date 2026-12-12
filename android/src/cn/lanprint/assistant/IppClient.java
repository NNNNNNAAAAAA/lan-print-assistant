package cn.lanprint.assistant;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Timer;
import java.util.TimerTask;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** One socket per request. Never follow redirects, forward credentials, or retry a job. */
final class IppClient {
    private static final int CAP = 1024 * 1024;

    static Printer identify(Printer target, PrintOptions settings) throws Exception {
        IppCodec.Reply answer = request(target, settings, IppCodec.query(target,0x0101),null,null,null);
        if (answer.status == 0x0503)
            answer = request(target, settings, IppCodec.query(target,0x0200),null,null,null);
        return answer.identify(target);
    }

    /** Only an explicit manual check may request a certificate for review. */
    static Printer verifyForSetup(Printer target, PrintOptions settings) throws Exception {
        try { return identify(target, settings); }
        catch (IOException error) {
            if (!Printer.IPPS.equals(target.protocol) || !target.certificate.isEmpty()
                    || !(error.getCause() instanceof javax.net.ssl.SSLException)) throw error;
            // The first handshake used the platform trust store and hostname check.
            // A second socket reads only the server certificate and cannot send IPP.
            try (Socket tcp = new Socket()) {
                tcp.connect(new InetSocketAddress(target.host,target.port),settings.connectMs);
                tcp.setSoTimeout(settings.queryMs);
                PrinterCertificate.connect(tcp,target).close();
            } catch (PrinterCertificate.Review review) { throw review; }
            catch (Exception failed) { throw error; }
            throw error;
        }
    }

    static DirectPrinter.Result submit(Printer printer, PrintOptions settings, File file, int copies,
            int paper, int side, boolean color, DirectPrinter.Progress progress) throws Exception {
        boolean[] started = {false};
        try {
            IppCodec.Reply answer = request(printer,settings,IppCodec.job(printer,copies,paper,side,color),
                    file,progress,started);
            if (answer.status >= 0x400 && answer.status < 0x600)
                return new DirectPrinter.Result("rejected",IppCodec.error(answer.status) + "请核对打印机队列。");
            if (answer.status > 0xff) throw new IOException("未知 IPP 状态");
            String id = answer.first("job-id");
            String info = id.matches("[0-9]+") ? "（任务 " + id + "）" : "";
            return new DirectPrinter.Result("submitted_unconfirmed", "打印机已接收任务" + info +
                    (answer.status == 0 ? "。" : "，部分设置可能已调整。") + "请核对实际出纸。");
        } catch (Exception e) {
            if (!started[0]) throw e;
            return new DirectPrinter.Result("result_unknown","提交后未收到可靠的 IPP 回执，请检查打印队列和出纸，勿直接重试。");
        }
    }

    private static IppCodec.Reply request(Printer p, PrintOptions settings, IppCodec data,
            File file, DirectPrinter.Progress progress, boolean[] started) throws Exception {
        boolean query = file == null;
        int timeout = query ? settings.queryMs : settings.sendSeconds * 1000;
        Timer timer = new Timer("print-ipp-timeout",true);
        try (Socket tcp = new Socket()) {
            timer.schedule(new TimerTask() {
                @Override public void run() { try { tcp.close(); } catch (IOException ignored) { } }
            }, (long) settings.connectMs + timeout);
            tcp.connect(new InetSocketAddress(p.host,p.port), settings.connectMs);
            tcp.setSoTimeout(timeout);
            try (Socket socket = Printer.IPPS.equals(p.protocol) ? tls(tcp,p) : tcp) {
                String path = java.net.URI.create(p.uri()).toASCIIString();
                path = path.substring(path.indexOf('/', path.indexOf("://") + 3));
                long length = data.body.size() + (query ? 0 : file.length());
                String header = "POST " + path + " HTTP/1.1\r\nHost: " + p.authority()
                        + "\r\nContent-Type: application/ipp\r\nAccept: application/ipp\r\nConnection: close"
                        + "\r\nContent-Length: " + length + "\r\n\r\n";
                OutputStream out = new BufferedOutputStream(socket.getOutputStream(),32768);
                if (!query) {
                    progress.update("正在提交 IPP 打印任务…");
                    started[0] = true;
                }
                out.write(header.getBytes(StandardCharsets.US_ASCII));
                data.body.writeTo(out);
                if (!query) {
                    try (FileInputStream in = new FileInputStream(file)) {
                        byte[] buffer = new byte[65536];
                        long total = 0;
                        int n, last = -1;
                        while ((n = in.read(buffer)) != -1) {
                            int percent = (int) (total * 100 / Math.max(1,file.length()));
                            if (last != percent) { progress.update("正在发送 " + percent + "%…"); last = percent; }
                            out.write(buffer,0,n);
                            total += n;
                        }
                    }
                }
                out.flush();
                if (!query) progress.update("正在等候打印机回执…");
                return data.parse(response(new BufferedInputStream(socket.getInputStream())),query);
            }
        } catch (SocketTimeoutException e) {
            throw new IOException("IPP 连接超时，请检查网络和端口。",e);
        } catch (javax.net.ssl.SSLException e) {
            throw new IOException("IPPS 安全连接失败，请核对证书和主机名，或使用系统打印。",e);
        } finally { timer.cancel(); }
    }

    private static SSLSocket tls(Socket tcp, Printer p) throws Exception {
        if (!p.certificate.isEmpty()) return PrinterCertificate.connect(tcp,p);
        SSLSocketFactory factory = (SSLSocketFactory)SSLSocketFactory.getDefault();
        SSLSocket socket = (SSLSocket)factory.createSocket(tcp,p.host,p.port,true);
        SSLParameters params = socket.getSSLParameters();
        params.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(params);
        socket.startHandshake();
        return socket;
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        while (text.length() <= 8192) {
            int c = in.read();
            if (c == -1) throw new EOFException("打印机提前断开连接");
            if (c == '\n') return text.toString().trim();
            text.append((char)c);
        }
        throw new IOException("打印机响应头过长");
    }

    static byte[] response(InputStream in) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try {
            for (int attempt = 0; attempt < 4; attempt++) {
                String status = line(in);
                if (!status.matches("HTTP/1\\.[01] [0-9]{3}( .*)?")) throw new IOException("该端口未返回 HTTP 响应");
                int code = Integer.parseInt(status.substring(9,12));
                int len = -1;
                boolean chunked = false, ipp = false;
                for (int i=0; ; i++) {
                    if (i == 100) throw new IOException("HTTP 响应头过多");
                    String h = line(in).toLowerCase(Locale.ROOT);
                    if (h.isEmpty()) break;
                    int sep = h.indexOf(':');
                    if (sep < 1) throw new IOException("HTTP 响应头格式不正确");
                    String value = h.substring(sep + 1).trim();
                    switch (h.substring(0,sep)) {
                        case "content-length":
                            if (len >= 0 || !value.matches("[0-9]+")) throw new IOException("无效的响应长度");
                            len = Integer.parseInt(value); break;
                        case "transfer-encoding":
                            if (!"chunked".equals(value)) throw new IOException("不支持的响应编码");
                            chunked = true; break;
                        case "content-type": ipp = "application/ipp".equals(value.split(";",2)[0].trim()); break;
                    }
                }
                if (code == 100) continue;
                if (code == 401 || code == 403) throw new IOException("需要打印机授权，请使用系统打印或厂商服务。");
                if (code != 200 || !ipp) throw new IOException("未识别到 IPP 服务，请检查队列地址（HTTP " + code + "）。");
                byte[] buffer = new byte[8192];
                if (chunked) {
                    if (len >= 0) throw new IOException("冲突的响应长度");
                    for (;;) {
                        String field = line(in).split(";",2)[0].trim();
                        if (!field.matches("[a-fA-F0-9]{1,8}")) throw new IOException("分块响应格式无效");
                        int n = Integer.parseInt(field,16);
                        if (n == 0) break;
                        readBytes(in,body,buffer,n);
                        if (!line(in).isEmpty()) throw new IOException("分块响应未结束");
                    }
                } else readBytes(in,body,buffer,len);
                return body.toByteArray();
            }
        } catch (NumberFormatException e) { throw new IOException("打印机响应长度无效"); }
        throw new IOException("未收到打印机最终响应");
    }

    private static void readBytes(InputStream in, ByteArrayOutputStream body, byte[] buf, int n) throws IOException {
        if (n > CAP - body.size()) throw new IOException("打印机响应超过 1 MiB");
        while (n != 0) {
            int read = in.read(buf,0,n < 0 ? buf.length : Math.min(buf.length,n));
            if (read < 0) {
                if (n > 0) throw new EOFException("打印机响应不完整");
                break;
            }
            if (read > CAP - body.size()) throw new IOException("打印机响应超过 1 MiB");
            body.write(buf,0,read);
            if (n > 0) n -= read;
        }
    }
}
