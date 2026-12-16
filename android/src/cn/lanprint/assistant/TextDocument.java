package cn.lanprint.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.file.Files;

/** Lay out plain text once. The preview and every printer consume this same PDF. */
final class TextDocument {
    static final int LIMIT = 2 * 1024 * 1024;
    private static final int WIDTH = 595, HEIGHT = 842, MARGIN = 40, MAX_PAGES = 500;

    static String decode(byte[] bytes) throws IOException {
        return decodeRaw(bytes).replace("\t", "    ");
    }

    static String decodeRaw(byte[] bytes) throws IOException {
        int skip = 0;
        String encoding = "UTF-8";
        if (bytes.length >= 2 && bytes[0] == -1 && bytes[1] == -2) {
            skip = 2; encoding = "UTF-16LE";
        } else if (bytes.length >= 2 && bytes[0] == -2 && bytes[1] == -1) {
            skip = 2; encoding = "UTF-16BE";
        } else if (bytes.length >= 3 && bytes[0] == -17 && bytes[1] == -69 && bytes[2] == -65) {
            skip = 3;
        }
        String text;
        try {
            text = Charset.forName(encoding).newDecoder()
                    .decode(ByteBuffer.wrap(bytes, skip, bytes.length - skip)).toString();
        } catch (CharacterCodingException e) {
            if (skip > 0) throw new IOException("文本编码与文件头不一致，请另存为 UTF-8。");
            try {
                text = Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            } catch (CharacterCodingException invalid) {
                throw new IOException("无法识别文本编码。请另存为 UTF-8、UTF-16（带 BOM）或 GB18030。");
            }
        }
        if (text.indexOf('\0') >= 0) throw new IOException("文件含有二进制内容，请检查文本编码。");
        if (text.trim().isEmpty()) throw new IOException("文本没有可打印的文字。");
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    static File prepare(Context context, File source) throws Exception {
        if (source.length() > LIMIT) throw new IOException("文本超过 2 MiB，请分段打印。");
        String text = decode(Files.readAllBytes(source.toPath()));
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        if (!Formats.ext(source.getName()).equals("txt")) {
            paint.setTypeface(android.graphics.Typeface.MONOSPACE);
            paint.setTextSize(10f);
        } else paint.setTextSize(12f);
        paint.setColor(Color.BLACK);
        File file = File.createTempFile("lanprint-text-", ".pdf", context.getCacheDir());
        boolean success = false;
        PdfDocument pdf = new PdfDocument();
        try {
            int number = 0, start = 0;
            while (start < text.length()) {
                int end = text.indexOf('\f', start);
                if (end < 0) end = text.length();
                StaticLayout layout = StaticLayout.Builder.obtain(text, start, end, paint, WIDTH - 2 * MARGIN)
                        .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                        .setLineSpacing(3, 1).setIncludePad(true).build();
                int line = 0;
                while (line < layout.getLineCount()) {
                    if (++number > MAX_PAGES) throw new IOException("文本超过 500 页，请分段打印。");
                    int top = layout.getLineTop(line);
                    int next = line + 1;
                    while (next < layout.getLineCount() &&
                            layout.getLineBottom(next) <= top + HEIGHT - 2 * MARGIN) next++;
                    int bottom = layout.getLineBottom(next - 1);
                    PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, number).create());
                    try {
                        Canvas canvas = page.getCanvas();
                        canvas.drawColor(Color.WHITE);
                        canvas.translate(MARGIN, MARGIN - top);
                        canvas.clipRect(0, top, layout.getWidth(), bottom);
                        layout.draw(canvas);
                    } finally {
                        pdf.finishPage(page);
                    }
                    line = next;
                }
                start = end + 1;
            }
            try (FileOutputStream stream = new FileOutputStream(file)) { pdf.writeTo(stream); }
            success = true;
            return file;
        } finally {
            pdf.close();
            if (!success) file.delete();
        }
    }
}
