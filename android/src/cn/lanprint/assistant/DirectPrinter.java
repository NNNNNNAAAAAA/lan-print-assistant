package cn.lanprint.assistant;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.os.ParcelFileDescriptor;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Timer;
import java.util.TimerTask;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local image/PDF preparation and one-shot PostScript Level 2 printing. */
public final class DirectPrinter {
    private static final long MAX_IMAGE_PIXELS = 4_000_000L;
    private static final long MAX_SPOOL_BYTES = 512L * 1024 * 1024;
    private static final int DPI = 150;
    private static final int MAX_RASTER_EDGE = 2200;
    private static final byte[] HEX = "0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
    private static final String UEL = "\u001b%-12345X";

    private DirectPrinter() { }

    public interface Progress { void update(String message); }

    public static final class Result {
        public final String state;
        public final String message;
        public Result(String state, String message) {
            this.state = state;
            this.message = message;
        }
    }

    /** Images and PDFs use the same print path as converted Office previews. */
    public static File prepareDocument(Context context, File source, String filename) throws Exception {
        if (source == null || !source.isFile() || source.length() == 0) {
            throw new IOException("文件为空或无法读取。");
        }
        String name = (filename == null ? source.getName() : filename).toLowerCase(Locale.ROOT);
        if (name.endsWith(".pdf")) {
            pageCount(source);
            return source;
        }
        if (name.endsWith(".txt")) return TextDocument.prepare(context, source);
        if (!(name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".bmp")
                || name.endsWith(".heic") || name.endsWith(".heif")
                || name.endsWith(".png") || name.endsWith(".webp"))) {
            throw new IOException("无法识别该图片格式，请选择 PDF、JPG、PNG 或 WebP。");
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("手机无法解码此图片，请另存为 JPG 或 PNG 后重试。");
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while ((long) Math.ceil(bounds.outWidth / (double) options.inSampleSize)
                * (long) Math.ceil(bounds.outHeight / (double) options.inSampleSize) > MAX_IMAGE_PIXELS
                || Math.max(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 8192) {
            options.inSampleSize *= 2;
        }
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap = BitmapFactory.decodeFile(source.getAbsolutePath(), options);
        if (bitmap == null) throw new IOException("图片解码失败。");

        PdfDocument document = new PdfDocument();
        File output = null;
        boolean completed = false;
        try {
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try {
                orientation = new ExifInterface(source.getAbsolutePath()).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            } catch (IOException ignored) {
                // Some supported image formats have no EXIF metadata.
            }
            Matrix transform = orientationMatrix(orientation);
            if (!transform.isIdentity()) {
                Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(),
                        bitmap.getHeight(), transform, true);
                if (oriented != bitmap) bitmap.recycle();
                bitmap = oriented;
            }
            boolean landscape = bitmap.getWidth() > bitmap.getHeight();
            int width = landscape ? 842 : 595;
            int height = landscape ? 595 : 842;
            PdfDocument.Page page = document.startPage(
                    new PdfDocument.PageInfo.Builder(width, height, 1).create());
            try {
                Canvas canvas = page.getCanvas();
                canvas.drawColor(Color.WHITE);
                float scale = Math.min((width - 48f) / bitmap.getWidth(),
                        (height - 48f) / bitmap.getHeight());
                float w = bitmap.getWidth() * scale;
                float h = bitmap.getHeight() * scale;
                RectF destination = new RectF((width - w) / 2f, (height - h) / 2f,
                        (width + w) / 2f, (height + h) / 2f);
                canvas.drawBitmap(bitmap, null, destination, new Paint(Paint.FILTER_BITMAP_FLAG));
            } finally {
                document.finishPage(page);
            }
            output = File.createTempFile("lanprint-image-", ".pdf", context.getCacheDir());
            try (FileOutputStream stream = new FileOutputStream(output)) {
                document.writeTo(stream);
            }
            completed = true;
            return output;
        } finally {
            document.close();
            bitmap.recycle();
            if (!completed && output != null) output.delete();
        }
    }

    private static Matrix orientationMatrix(int orientation) {
        float[] values;
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                values = new float[] {-1, 0, 0, 0, 1, 0, 0, 0, 1}; break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                values = new float[] {-1, 0, 0, 0, -1, 0, 0, 0, 1}; break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                values = new float[] {1, 0, 0, 0, -1, 0, 0, 0, 1}; break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                values = new float[] {0, 1, 0, 1, 0, 0, 0, 0, 1}; break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                values = new float[] {0, -1, 0, 1, 0, 0, 0, 0, 1}; break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                values = new float[] {0, -1, 0, -1, 0, 0, 0, 0, 1}; break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                values = new float[] {0, 1, 0, -1, 0, 0, 0, 0, 1}; break;
            default: return new Matrix();
        }
        Matrix matrix = new Matrix();
        matrix.setValues(values);
        return matrix;
    }

    public static int pageCount(File pdf) throws Exception {
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(pdf,
                ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(descriptor)) {
            int count = renderer.getPageCount();
            if (count < 1) throw new IOException("PDF 没有可打印页面。");
            return count;
        }
    }

    /** No automatic retries: a flushed TCP job still has no physical completion receipt. */
    public static synchronized Result print(File pdf, String host, int port, String pages, int copies,
            String paper, String duplex, Progress callback) throws Exception {
        String address = host == null ? "" : host.trim();
        if (address.isEmpty() || address.matches(".*[\\s/@?#].*") || address.contains("://")) {
            throw new IllegalArgumentException("请输入打印机或打印服务器的主机名/IP，不要填写网址。");
        }
        if (port < 1 || port > 65535) throw new IllegalArgumentException("端口必须是 1 至 65535。");
        File spool = createPostScript(pdf, pages, copies, paper, duplex, callback);
        return sendSpool(spool, address, port, 5000, 120, callback);
    }

    static Result sendSpool(File spool, String address, int port, int connectMs, int sendSeconds,
            Progress callback) throws Exception {
        Socket socket = new Socket();
        Timer timer = null;
        AtomicBoolean expired = new AtomicBoolean(false);
        boolean sending = false;
        try {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("任务已中断。");
            progress(callback, "正在连接 " + address + ":" + port + "…");
            socket.connect(new InetSocketAddress(address, port), connectMs);
            final Socket activeSocket = socket;
            timer = new Timer("lanprint-send-timeout", true);
            timer.schedule(new TimerTask() {
                @Override public void run() {
                    expired.set(true);
                    try { activeSocket.close(); } catch (IOException ignored) { }
                }
            }, sendSeconds * 1000L);
            progress(callback, "正在发送；请勿重复提交…");
            try (FileInputStream input = new FileInputStream(spool)) {
                OutputStream output = socket.getOutputStream();
                byte[] buffer = new byte[32768];
                int count;
                long sent = 0;
                while ((count = input.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedIOException("任务已中断。");
                    }
                    sending = true; // A write may transmit some bytes and then throw.
                    output.write(buffer, 0, count);
                    sent += count;
                    if ((sent & ((256 * 1024) - 1)) == 0) {
                        progress(callback, "正在发送 " + (sent * 100 / spool.length()) + "%；请勿重复提交…");
                    }
                }
                output.flush();
                socket.shutdownOutput();
            }
            return new Result("submitted_unconfirmed", "数据已发送，尚未确认实际出纸。请检查打印机，勿重复提交。");
        } catch (Exception error) {
            if (!sending) throw error;
            String reason = expired.get() ? "发送超过 " + sendSeconds + " 秒" : "连接或发送中断";
            return new Result("result_unknown", reason + "，可能已经打印部分或全部页面。请先检查打印机，勿直接重试。");
        } finally {
            if (timer != null) timer.cancel();
            try { socket.close(); } catch (IOException ignored) { }
            spool.delete();
        }
    }

    /** Offline preparation hook. The caller owns and must delete the returned private spool. */
    public static File createPostScript(File pdf, String pages, int copies, String paper,
            String duplex, Progress callback) throws Exception {
        return createPostScript(pdf,pages,copies,paper,duplex,callback,true);
    }

    static File createPostScript(File pdf, String pages, int copies, String paper,
            String duplex, Progress callback, boolean raw) throws Exception {
        if (copies < 1 || copies > 99) throw new IllegalArgumentException("份数必须是 1 至 99。");
        int[] size = paperSize(paper);
        int duplexMode = duplexMode(duplex);
        int[] selected = parsePages(pages, pageCount(pdf));
        File spool = File.createTempFile("lanprint-direct-", ".ps", pdf.getAbsoluteFile().getParentFile());
        boolean completed = false;
        try {
            progress(callback, "正在本机生成灰度打印数据…");
            writePostScript(pdf, spool, selected, copies, size, duplexMode, callback, raw);
            completed = true;
            return spool;
        } finally {
            if (!completed) spool.delete();
        }
    }

    static int[] paperSize(String paper) {
        String value = paper == null ? "A4" : paper.trim().toUpperCase(Locale.ROOT);
        if ("A4".equals(value)) return new int[] {595, 842};
        if ("A5".equals(value)) return new int[] {420, 595};
        if ("A3".equals(value)) return new int[] {842, 1191};
        if ("LEGAL".equals(value)) return new int[] {612, 1008};
        if ("4X6".equals(value)) return new int[] {288, 432};
        if ("LETTER".equals(value)) return new int[] {612, 792};
        throw new IllegalArgumentException("纸张尺寸不受支持。");
    }

    static int duplexMode(String duplex) {
        String value = duplex == null ? "none" : duplex.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || "none".equals(value) || "off".equals(value)
                || "simplex".equals(value)) return 0;
        if ("long".equals(value) || "long-edge".equals(value)) return 1;
        if ("short".equals(value) || "short-edge".equals(value)) return 2;
        throw new IllegalArgumentException("双面模式无效。");
    }

    static int[] parsePages(String pages, int total) {
        String value = pages == null ? "" : pages.trim().toLowerCase(Locale.ROOT);
        TreeSet<Integer> selected = new TreeSet<>();
        if (value.isEmpty() || "all".equals(value)) {
            for (int page = 1; page <= total; page++) selected.add(page);
        } else {
            for (String part : value.split(",", -1)) {
                String range = part.trim();
                if (!range.matches("[0-9]+(?:\\s*-\\s*[0-9]+)?")) {
                    throw new IllegalArgumentException("页码格式示例：1,3-5。");
                }
                String[] ends = range.split("\\s*-\\s*");
                int first;
                int last;
                try {
                    first = Integer.parseInt(ends[0]);
                    last = ends.length == 1 ? first : Integer.parseInt(ends[1]);
                } catch (NumberFormatException error) {
                    throw new IllegalArgumentException("页码超出范围。");
                }
                if (first < 1 || last < first || last > total) {
                    throw new IllegalArgumentException("页码必须位于 1 至 " + total + "，且范围不能倒序。");
                }
                for (int page = first; page <= last; page++) selected.add(page);
            }
        }
        int[] result = new int[selected.size()];
        int index = 0;
        for (int page : selected) result[index++] = page - 1;
        return result;
    }

    private static void writePostScript(File pdf, File spool, int[] selected, int copies,
            int[] size, int duplex, Progress callback, boolean raw) throws Exception {
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(pdf,
                ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(descriptor);
             OutputStream output = new BufferedOutputStream(new FileOutputStream(spool), 32768)) {
            boolean separateCopies = duplex != 0 && selected.length % 2 != 0;
            int outputPages = selected.length * copies + (separateCopies ? copies - 1 : 0);
            if (raw) ascii(output, UEL + "@PJL JOB NAME=\"LanPrintDirect\"\r\n"
                    + "@PJL ENTER LANGUAGE = POSTSCRIPT\r\n");
            ascii(output, "%!PS-Adobe-3.0\n%%Creator: LAN Print Assistant\n%%LanguageLevel: 2\n"
                    + "%%Pages: " + outputPages + "\n%%EndComments\n"
                    + "<< /PageSize [" + size[0] + " " + size[1] + "] /Duplex "
                    + (duplex != 0) + " /Tumble " + (duplex == 2)
                    // Expand complete copies explicitly; per-page NumCopies can mispair duplex sides.
                    + " /NumCopies 1 >> setpagedevice\n");
            double density = Math.min(DPI / 72.0,
                    MAX_RASTER_EDGE / (double) Math.max(size[0], size[1]));
            int width = (int) Math.round(size[0] * density);
            int height = (int) Math.round(size[1] * density);
            int[] row = new int[width];
            byte[] encoded = new byte[width * 2 + 1];
            encoded[encoded.length - 1] = '\n';
            int ordinal = 0;
            for (int index = 0; index < selected.length * copies; index++) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("任务已中断。");
                int sourcePage = selected[index % selected.length];
                int copy = index / selected.length + 1;
                progress(callback, "正在处理第 " + (sourcePage + 1) + " 页，第 " + copy
                        + "/" + copies + " 份…");
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                try {
                    bitmap.eraseColor(Color.WHITE);
                    try (PdfRenderer.Page page = renderer.openPage(sourcePage)) {
                        float normal = Math.min(1f, Math.min((size[0] - 36f) / page.getWidth(),
                                (size[1] - 36f) / page.getHeight()));
                        float rotated = Math.min(1f, Math.min((size[0] - 36f) / page.getHeight(),
                                (size[1] - 36f) / page.getWidth()));
                        Matrix matrix = new Matrix();
                        if (rotated > normal + 0.0001f) {
                            float scale = (float) density * rotated;
                            float dx = (width - page.getHeight() * scale) / 2f;
                            float dy = (height - page.getWidth() * scale) / 2f;
                            matrix.setValues(new float[] {0, -scale, dx + page.getHeight() * scale,
                                    scale, 0, dy, 0, 0, 1});
                        } else {
                            float scale = (float) density * normal;
                            matrix.setValues(new float[] {scale, 0, (width - page.getWidth() * scale) / 2f,
                                    0, scale, (height - page.getHeight() * scale) / 2f, 0, 0, 1});
                        }
                        page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                    }
                    ordinal++;
                    ascii(output, "%%Page: " + ordinal + " " + ordinal
                            + "\ngsave\n/DeviceGray setcolorspace\n" + size[0] + " " + size[1]
                            + " scale\n<< /ImageType 1 /Width " + width + " /Height " + height
                            + " /BitsPerComponent 8 /Decode [0 1] /ImageMatrix [" + width
                            + " 0 0 -" + height + " 0 " + height + "]"
                            + " /DataSource currentfile /ASCIIHexDecode filter >> image\n");
                    for (int y = 0; y < height; y++) {
                        bitmap.getPixels(row, 0, width, 0, y, width, 1);
                        for (int x = 0; x < width; x++) {
                            int color = row[x];
                            int gray = (77 * ((color >> 16) & 255) + 150 * ((color >> 8) & 255)
                                    + 29 * (color & 255) + 128) >> 8;
                            // Composite any renderer transparency against white paper.
                            int alpha = color >>> 24;
                            gray = (gray * alpha + 255 * (255 - alpha) + 127) / 255;
                            encoded[x * 2] = HEX[gray >> 4];
                            encoded[x * 2 + 1] = HEX[gray & 15];
                        }
                        output.write(encoded);
                    }
                    ascii(output, ">\ngrestore\nshowpage\n");
                } finally {
                    bitmap.recycle();
                }
                if (separateCopies && (index + 1) % selected.length == 0 && copy < copies) {
                    ordinal++;
                    ascii(output, "%%Page: blank " + ordinal + "\nshowpage\n");
                }
                if (spool.length() > MAX_SPOOL_BYTES) {
                    throw new IOException("直连打印数据超过 512 MB，请缩小页码范围后分批提交。");
                }
            }
            ascii(output, "%%Trailer\n%%EOF\n");
            if (raw) ascii(output, "\u0004" + UEL
                    + "@PJL EOJ NAME=\"LanPrintDirect\"\r\n" + UEL);
        }
    }

    private static void ascii(OutputStream output, String value) throws IOException {
        output.write(value.getBytes(StandardCharsets.US_ASCII));
    }

    private static void progress(Progress callback, String message) {
        if (callback == null) return;
        callback.update(message);
    }
}
