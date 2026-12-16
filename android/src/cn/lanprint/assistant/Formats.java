package cn.lanprint.assistant;

import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;

/** Only explicitly supported extensions reach a decoder. */
final class Formats {
    private static Set<String> types(String list) {
        return new HashSet<>(Arrays.asList(list.split(" ")));
    }
    private static final Set<String> TEXT = types("txt text log ini cfg conf properties json jsonl xml yaml yml "
            + "java kt kts js jsx ts tsx css html htm sql py sh c cpp cc h hpp cs go rs rb php lua swift "
            + "bat ps1 toml srt vtt rst tex gradle diff patch");
    private static final Set<String> IMAGES = types("jpg jpeg jpe jfif png webp bmp heic heif avif gif");
    static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot+1).toLowerCase(Locale.ROOT);
    }
    static boolean text(String e) { return TEXT.contains(e); }
    static boolean photo(String e) { return IMAGES.contains(e); }
    static boolean table(String e) { return e.equals("csv") || e.equals("tsv"); }
    static boolean markdown(String e) { return e.equals("md") || e.equals("markdown"); }
    static boolean supported(String name) {
        String e = ext(name);
        return e.equals("pdf") || text(e) || table(e) || photo(e) || OfficeConverter.supports(name);
    }
    static long limit(String e) {
        if (markdown(e) || text(e) || table(e)) return TextDocument.LIMIT;
        if (e.equals("dxf")) return 20L << 20;
        return 100L << 20;
    }
    static String hint(String e, boolean office) {
        if (e.equals("dxf")) return "DXF 试验预览 · 仅供看图，不能按比例出图。细线、图层和标注可能缺失，请核对后再打印。";
        if (markdown(e)) return "Markdown 本机排版 · 请检查宽表格和代码换行。外部图片不会自动加载。";
        if (table(e)) return "首行作为表头，跨页重复。宽表会按列拆页，请核对列数与分页。";
        if (e.equals("tif") || e.equals("tiff")) return "多页 TIFF · 请核对页数和方向。";
        if (e.equals("gif") || e.equals("webp") || e.equals("avif")) return "动态图仅打印首帧。请核对裁剪范围和方向。";
        return office ? "本机排版可能有差异。请核对中文、分页和表格打印区域。" : "文件在手机本地处理。请检查内容、分页和方向。";
    }

    // Work on a private copy only. Text-only Markdown never needs image or HTML imports.
    private static final Pattern IMAGE = Pattern.compile("!\\[");
    private static final Pattern HTML_MEDIA = Pattern.compile("(?i)<\\s*/?\\s*(?:img|object|embed|iframe|video|audio|source|link|script|svg|style)\\b");
    static File markdownCopy(File source) throws IOException {
        if (source.length() > TextDocument.LIMIT) throw new IOException("Markdown 过大，请拆分为 2 MiB 以内的文件。");
        String body = TextDocument.decodeRaw(Files.readAllBytes(source.toPath()));
        StringBuilder safe = new StringBuilder();
        char fence = 0;
        int width = 0;
        BufferedReader reader = new BufferedReader(new StringReader(body));
        for (String line; (line=reader.readLine())!=null;) {
            String trimmed = line.trim();
            char c = trimmed.isEmpty() ? ' ' : trimmed.charAt(0);
            int i = 0;
            if (c == '~' || c == 96) while (i < trimmed.length() && trimmed.charAt(i) == c) i++;
            if (i >= 3 && fence == 0) { fence = c; width = i; }
            else if (fence != 0 && c == fence && i >= width && i == trimmed.length()) fence = 0;
            // Keep code literal. In prose neutralize image syntax and raw media elements.
            if (fence == 0) {
                line = IMAGE.matcher(line).replaceAll("［图片］[");
                if (HTML_MEDIA.matcher(line).find()) line = line.replace("<","&lt;");
            }
            safe.append(line).append('\n');
        }
        File copy = File.createTempFile("import-", ".md", source.getParentFile());
        try {
            Files.write(copy.toPath(),safe.toString().getBytes(StandardCharsets.UTF_8));
            return copy;
        } catch (IOException e) { copy.delete(); throw e; }
    }

    static boolean checkExtra(File file) throws IOException {
        String e = ext(file.getName());
        if (markdown(e)) {
            if (file.length() > 12L*1024*1024) throw new IOException("排版内容过大。");
            return true;
        }
        if (!e.equals("rtf") && !e.equals("dxf") && !e.equals("tif") && !e.equals("tiff")) return false;
        if (file.length() > limit(e)) throw new IOException("文档过大，请拆分后重试。");
        byte[] bytes = new byte[(int)Math.min(4096, file.length())];
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) { in.readFully(bytes); }
        String header = new String(bytes, StandardCharsets.ISO_8859_1);
        boolean valid;
        if (e.equals("rtf")) valid = header.startsWith("{\\rtf");
        else if (e.equals("dxf")) {
            valid = header.startsWith("AutoCAD Binary DXF\r\n") ||
                    Pattern.compile("(?m)^\\s*0\\s*\\r?\\n\\s*SECTION\\s*$").matcher(header).find();
        } else valid = header.startsWith("II*\0") || header.startsWith("MM\0*");
        if (!valid) throw new IOException("文件头与扩展名不符，或格式版本不支持。");
        return true;
    }
}
