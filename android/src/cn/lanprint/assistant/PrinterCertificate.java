package cn.lanprint.assistant;

import java.io.IOException;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.Locale;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Optional local trust for one explicitly approved IPPS endpoint and one exact leaf certificate. */
final class PrinterCertificate implements X509TrustManager {
    private final String expected;
    private X509Certificate offered;

    private PrinterCertificate(Printer printer) {
        expected = printer.certificate;
    }

    static final class Review extends IOException {
        final String fingerprint, validity;
        Review(X509Certificate certificate, boolean changed) throws CertificateException {
            super(changed ? "打印机证书已更换。请在管理打印机中重新核对证书，未发送文档。"
                    : "无法验证打印机证书，请核对指纹后再连接。");
            fingerprint = sha256(certificate);
            SimpleDateFormat date = new SimpleDateFormat("yyyy-MM-dd",Locale.ROOT);
            String span = date.format(certificate.getNotBefore()) + " 至 " + date.format(certificate.getNotAfter());
            String warning = "";
            try { certificate.checkValidity(); }
            catch (java.security.cert.CertificateExpiredException e) { warning = "（已过期）"; }
            catch (java.security.cert.CertificateNotYetValidException e) { warning = "（尚未生效）"; }
            validity = span + warning;
        }
    }

    static String readable(String fingerprint) {
        StringBuilder text = new StringBuilder();
        for (int i=0; i<fingerprint.length(); i+=4) {
            if (i!=0) text.append(i%16==0 ? '\n' : ' ');
            text.append(fingerprint,i,i+4);
        }
        return text.toString();
    }

    private static String sha256(X509Certificate cert) throws CertificateException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
            StringBuilder result = new StringBuilder();
            for (byte b : digest) result.append(String.format(Locale.ROOT,"%02X",b & 255));
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new CertificateException(e); }
    }

    @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }

    @Override public void checkClientTrusted(X509Certificate[] chain,String auth) throws CertificateException {
        throw new CertificateException("不支持客户端证书");
    }

    @Override public void checkServerTrusted(X509Certificate[] chain,String auth) throws CertificateException {
        if (chain == null || chain.length == 0 || chain[0] == null || auth == null || auth.isEmpty())
            throw new CertificateException("缺少服务器证书");
        offered = chain[0];
        // An empty pin is a certificate inspection only. Always abort before any IPP data.
        if (expected.isEmpty() || !expected.equals(sha256(offered)))
            throw new CertificateException("请核对设备证书");
    }

    static SSLSocket connect(Socket tcp, Printer printer) throws Exception {
        if (!Printer.IPPS.equals(printer.protocol)) throw new IOException("仅适用于 IPPS 打印机");
        if (!PrinterSearch.local(tcp.getInetAddress()) && !tcp.getInetAddress().isLoopbackAddress())
            throw new IOException("仅可为局域网 IPPS 打印机单独核对证书");
        PrinterCertificate check = new PrinterCertificate(printer);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null,new TrustManager[]{check},null);
        SSLSocket socket = (SSLSocket)context.getSocketFactory().createSocket(tcp,printer.host,printer.port,true);
        boolean accepted = false;
        try {
            try { socket.startHandshake(); }
            catch (SSLException error) {
                if (check.offered != null && !check.expected.equals(sha256(check.offered)))
                    throw new Review(check.offered,!check.expected.isEmpty());
                throw error;
            }
            if (check.expected.isEmpty() || check.offered == null ||
                    !check.expected.equals(sha256((X509Certificate)socket.getSession().getPeerCertificates()[0])))
                throw new IOException("未能核对打印机证书，已停止连接");
            accepted = true;
            return socket;
        } finally {
            if (!accepted) try { socket.close(); } catch (IOException ignored) { }
        }
    }
}
