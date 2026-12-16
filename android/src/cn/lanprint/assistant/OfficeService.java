package cn.lanprint.assistant;

import android.app.Service;
import android.content.Intent;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import org.libreoffice.kit.Document;
import org.libreoffice.kit.LibreOfficeKit;
import org.libreoffice.kit.Office;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Only this process loads the native Office engine. Its output never goes directly to a printer. */
public final class OfficeService extends Service {
    private static final String TAG = "LanPrintOffice";
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
        job -> new Thread(null, job, "OfficeLayout", 8L * 1024 * 1024));
    private final Messenger endpoint = new Messenger(new Handler(Looper.getMainLooper(), msg -> {
        if (msg.what != OfficeConverter.RUN || msg.replyTo == null) return false;
        final Messenger client = msg.replyTo;
        final String input = msg.getData().getString("source", "");
        final String output = msg.getData().getString("output", "");
        worker.execute(() -> convert(client, input, output));
        return true;
    }));
    private Office office;

    @Override public IBinder onBind(Intent intent) { return endpoint.getBinder(); }
    @Override public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
        // A hung document or native crash cannot strand the next import in the same process.
        if (android.os.Build.VERSION.SDK_INT < 28 ||
                (getPackageName() + ":office").equals(android.app.Application.getProcessName()))
            android.os.Process.killProcess(android.os.Process.myPid());
    }

    private static void send(Messenger reply, int what, String text) {
        Message msg = Message.obtain(null, what);
        msg.getData().putString("message", text);
        try { reply.send(msg); } catch (RemoteException ignored) { }
    }

    private void convert(Messenger reply, String input, String output) {
        File src = new File(getCacheDir(), input), dst = new File(getCacheDir(), output);
        try {
            if (!input.matches("import-[0-9A-Za-z_-]+\\.[a-zA-Z]+") || !OfficeConverter.supports(input)
                    || !output.matches("office-[0-9A-Za-z_-]+\\.pdf") || !src.isFile() || !dst.isFile()
                    || !src.getCanonicalFile().getParentFile().equals(getCacheDir().getCanonicalFile())
                    || !dst.getCanonicalFile().getParentFile().equals(getCacheDir().getCanonicalFile()))
                throw new IOException("本地文件不可用，请重新导入");
            if (!Formats.checkExtra(src)) checkOfficeFile(src);
            send(reply, OfficeConverter.PROGRESS, "正在启动手机排版引擎…");
            initialize();
            send(reply, OfficeConverter.PROGRESS, "正在排版文档，生成打印预览…");
            Document doc = office.documentLoad(src.getAbsolutePath());
            if (doc == null) throw new IOException("无法打开文档。请检查是否已加密、损坏或不受支持。");
            if (Formats.markdown(Formats.ext(input))) exportMarkdown(doc,dst);
            else {
                try { doc.saveAs(dst.getAbsolutePath(), "pdf", ""); }
                finally { doc.destroy(); }
            }
            try (InputStream stream = new FileInputStream(dst)) {
                byte[] magic = new byte[5];
                if (stream.read(magic) != 5 || !"%PDF-".equals(new String(magic, StandardCharsets.US_ASCII)))
                    throw new IOException("未能生成 PDF。请检查文件格式、内容和可用空间。");
            }
            Log.i(TAG, "Offline PDF ready (" + dst.length() + " bytes)");
            send(reply, OfficeConverter.DONE, "");
        } catch (IOException e) {
            send(reply, OfficeConverter.FAILED, e.getMessage());
        } catch (LinkageError | RuntimeException | OutOfMemoryError e) {
            Log.e(TAG, "Local conversion failed", e);
            send(reply, OfficeConverter.FAILED, "本机排版失败，请检查手机可用空间、文档格式和大小。");
        }
    }

    // Writer's mobile Markdown importer creates US Letter pages even on A4 devices.
    // Reflow its own generated ODT with an A4 page style. Never rewrite a supplied Office file.
    private void exportMarkdown(Document original,File dst) throws IOException {
        File draft=null, adjusted=null;
        try {
            try {
                draft=File.createTempFile("office-", ".odt",getCacheDir());
                original.saveAs(draft.getAbsolutePath(),"odt","");
            } finally { original.destroy(); }
            adjusted=File.createTempFile("office-", ".odt",getCacheDir());
            try(ZipFile zip=new ZipFile(draft);
                java.util.zip.ZipOutputStream out=new java.util.zip.ZipOutputStream(new FileOutputStream(adjusted))) {
                for(Enumeration<? extends ZipEntry> it=zip.entries();it.hasMoreElements();) {
                    ZipEntry entry=it.nextElement();
                    String name=entry.getName();
                    out.putNextEntry(entry.getMethod()==ZipEntry.STORED?new ZipEntry(entry):new ZipEntry(name));
                    try(InputStream in=zip.getInputStream(entry)) {
                        if(name.equals("styles.xml")) {
                            if(entry.getSize()<0 || entry.getSize()>8*1024*1024)throw new IOException("Markdown 样式过大。");
                            byte[] data=new byte[(int)entry.getSize()];
                            new DataInputStream(in).readFully(data);
                            String xml=new String(data,StandardCharsets.UTF_8)
                                    .replaceAll("fo:page-width=\"[^\"]*\"","fo:page-width=\"21cm\"")
                                    .replaceAll("fo:page-height=\"[^\"]*\"","fo:page-height=\"29.7cm\"");
                            out.write(xml.getBytes(StandardCharsets.UTF_8));
                        } else {
                            byte[] block=new byte[16384];
                            for(int n;(n=in.read(block))!=-1;)out.write(block,0,n);
                        }
                    }
                    out.closeEntry();
                }
            }
            Document formatted=office.documentLoad(adjusted.getAbsolutePath());
            if(formatted==null) throw new IOException("Markdown 排版失败，请检查文档。");
            try { formatted.saveAs(dst.getAbsolutePath(),"pdf",""); }
            finally { formatted.destroy(); }
        } finally {
            if(draft!=null)draft.delete();
            if(adjusted!=null)adjusted.delete();
        }
    }

    private static void checkOfficeFile(File src) throws IOException {
        String ext = src.getName().substring(src.getName().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        byte[] header = new byte[8];
        try (DataInputStream input = new DataInputStream(new FileInputStream(src))) {
            input.readFully(header);
        } catch (EOFException e) { throw new IOException("文件内容不完整"); }
        boolean ole = header[0] == (byte)0xd0 && header[1] == (byte)0xcf && header[2] == 0x11 && header[3] == (byte)0xe0;
        if (ext.length() == 3) {
            if (!ole) throw new IOException("旧版 Office 文件格式不匹配，请检查扩展名。");
            return;
        }
        if (ole) throw new IOException("无法预览加密文件，请先移除打开密码。");
        try (ZipFile zip = new ZipFile(src)) {
            String mainPart = ext.equals("docx") ? "word/document.xml" : ext.equals("xlsx") ? "xl/workbook.xml" : "ppt/presentation.xml";
            if (zip.getEntry(mainPart) == null || zip.getEntry("[Content_Types].xml") == null)
                throw new IOException("文件内容与所选 Office 格式不符。");
            long total = 0;
            for (Enumeration<? extends ZipEntry> it = zip.entries(); it.hasMoreElements();) {
                ZipEntry entry = it.nextElement();
                if (entry.getSize() < 0 || entry.getSize() > 512L*1024*1024 - total || zip.size() > 30000)
                    throw new IOException("文档解压后过大，请拆分后再打开。");
                total += entry.getSize();
            }
        } catch (java.util.zip.ZipException e) { throw new IOException("文件损坏，无法读取 Office 内容。"); }
    }

    private void initialize() throws IOException {
        if (office != null) return;
        File root = getDataDir();
        File complete = new File(root, ".office-26.8-3");
        if (!complete.isFile() || !new File(root,"program/offapi.rdb").isFile()) {
            unpack("unpack", root);
            File fonts = new File(root, "etc/fonts/fonts.conf");
            String config = new String(Files.readAllBytes(fonts.toPath()), StandardCharsets.UTF_8);
            config = config.replace("/data/data/org.example.libreoffice/fontconfig", new File(getCacheDir(),"fontconfig").getAbsolutePath());
            Files.write(fonts.toPath(), config.getBytes(StandardCharsets.UTF_8));
            File profile = new File(root, "user/registrymodifications.xcu");
            Files.write(profile.toPath(), ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<oor:items xmlns:oor=\"http://openoffice.org/2001/registry\">"
                + "<item oor:path=\"/org.openoffice.Office.Common/Security/Scripting\">"
                + "<prop oor:name=\"DisableMacrosExecution\" oor:op=\"fuse\"><value>true</value></prop>"
                + "<prop oor:name=\"BlockUntrustedRefererLinks\" oor:op=\"fuse\"><value>true</value></prop>"
                + "</item></oor:items>").getBytes(StandardCharsets.UTF_8));
            complete.createNewFile();
        }
        LibreOfficeKit.init(this);
        ByteBuffer handle = LibreOfficeKit.getLibreOfficeKitHandle();
        if (handle == null) throw new IOException("本机 Office 引擎启动失败");
        office = new Office(handle);
    }

    private void unpack(String path, File dest) throws IOException {
        AssetManager assets = getAssets();
        String[] children = assets.list(path);
        if (children == null) throw new IOException("缺少本机排版资源");
        if (children.length == 0) {
            try (InputStream stream = assets.open(path)) {
                Files.copy(stream, dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } else {
            if (!dest.isDirectory() && !dest.mkdirs()) throw new IOException("无法准备排版目录，请检查存储空间。");
            for (String name : children) unpack(path + "/" + name, new File(dest, name));
        }
    }
}
