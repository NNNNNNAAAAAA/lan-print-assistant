package cn.lanprint.assistant;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** RFC 8010 binary attributes for Get-Printer-Attributes and a single Print-Job. */
final class IppCodec {
    private static final String[] FIELDS = {
        "printer-make-and-model","printer-name","printer-uuid","printer-state","printer-is-accepting-jobs",
        "operations-supported","ipp-versions-supported","document-format-supported","media-supported",
        "media-default","sides-supported","sides-default","copies-supported","print-color-mode-supported",
        "color-supported","pwg-raster-document-type-supported","pwg-raster-document-resolution-supported",
        "pwg-raster-document-sheet-back","urf-supported","printer-resolution-supported"
    };
    private static final AtomicInteger NEXT = new AtomicInteger(100);
    final int id = NEXT.incrementAndGet();
    final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private final DataOutputStream out = new DataOutputStream(body);

    private IppCodec(Printer p, int operation, int version) throws Exception {
        out.writeShort(version);
        out.writeShort(operation);
        out.writeInt(id);
        out.writeByte(1);
        string(0x47, "attributes-charset", "utf-8");
        string(0x48, "attributes-natural-language", "en");
        string(0x45, "printer-uri", java.net.URI.create(p.uri()).toASCIIString());
    }

    private void attr(int type, String key, byte[] raw) throws IOException {
        out.writeByte(type);
        out.writeShort(key.length());
        out.writeBytes(key);
        out.writeShort(raw.length);
        out.write(raw);
    }

    private void string(int type, String key, String value) throws IOException {
        attr(type,key,value.getBytes(StandardCharsets.UTF_8));
    }

    static IppCodec query(Printer p, int version) throws Exception {
        IppCodec data = new IppCodec(p, 0x000b, version);
        for (int i = 0; i < FIELDS.length; i++) data.string(0x44, i == 0 ? "requested-attributes" : "", FIELDS[i]);
        data.out.writeByte(3);
        return data;
    }

    static IppCodec job(Printer p, int copies, int paperIndex, int side, boolean color) throws Exception {
        int version = p.has("ipp-versions-supported", "2.0") ? 0x0200 : 0x0101;
        IppCodec data = new IppCodec(p, 2, version);
        data.string(0x42, "requesting-user-name", "android");
        data.string(0x42, "job-name", "LAN Print");
        data.string(0x49, "document-format", p.format);
        boolean sendMedia = !p.values("media-supported").isEmpty();
        boolean sendSides = !p.values("sides-supported").isEmpty();
        String mode = color ? "color" : "monochrome";
        if (!color && !p.has("print-color-mode-supported", mode) && p.has("print-color-mode-supported", "auto-monochrome"))
            mode = "auto-monochrome";
        boolean sendColor = p.has("print-color-mode-supported",mode);
        if (copies > 1 || sendMedia || sendSides || sendColor) {
            data.out.writeByte(2);
            if (copies > 1) data.attr(0x21,"copies",ByteBuffer.allocate(4).putInt(copies).array());
            if (sendMedia) data.string(0x44,"media",Printer.MEDIA[paperIndex]);
            if (sendSides) data.string(0x44,"sides",Printer.SIDES[side]);
            if (sendColor) data.string(0x44,"print-color-mode",mode);
        }
        data.out.writeByte(3);
        return data;
    }

    static final class Reply {
        final int status;
        final Map<String,List<String>> attrs = new LinkedHashMap<>();
        Reply(int status) { this.status = status; }
        String first(String key) {
            List<String> values = attrs.get(key);
            return values == null || values.isEmpty() ? "" : values.get(0);
        }

        Printer identify(Printer target) throws IOException {
            if (status > 0xff) throw new IOException(error(status));
            List<String> formats = attrs.get("document-format-supported");
            String format = formats == null ? "" : Printer.choose(formats, true);
            String model = first("printer-make-and-model");
            if (model.isEmpty()) model = first("printer-name");
            String note = "";
            if (model.isEmpty()) model = target.model;
            if (format.isEmpty() || (attrs.containsKey("operations-supported")
                    && !attrs.get("operations-supported").contains("2"))) note = "请用系统打印或厂商服务";
            else if ("false".equals(first("printer-is-accepting-jobs"))) note = "打印机暂时拒绝新任务";
            else if ("5".equals(first("printer-state"))) note = "打印机已暂停";
            return new Printer(target.protocol,target.host,target.port,target.path,model,
                    first("printer-uuid"),format,attrs,note).trust(target.certificate);
        }
    }

    static String error(int status) {
        switch (status) {
            case 0x0401: case 0x0402: case 0x0403: return "打印机需要授权，请使用系统打印服务。";
            case 0x0406: return "找不到 IPP 队列，请检查路径。";
            case 0x040a: return "打印机不支持当前文档格式。";
            case 0x040b: return "打印机不支持当前打印设置。";
            case 0x0506: return "打印机暂不接收任务。";
            case 0x0507: return "打印机正忙，请稍后检查。";
            default: return String.format(Locale.ROOT, "打印机返回 IPP 状态 0x%04x。", status);
        }
    }

    Reply parse(byte[] packet, boolean query) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(packet));
        int major = in.readUnsignedByte();
        in.readUnsignedByte();
        if (major < 1 || major > 2) throw new IOException("响应不是有效的 IPP 数据");
        Reply reply = new Reply(in.readUnsignedShort());
        if (id != in.readInt()) throw new IOException("IPP 响应编号不匹配");
        String key = "";
        int group = 0, depth = 0;
        for (int count = 0; count < 16384; count++) {
            int type = in.readUnsignedByte();
            if (type == 3 && depth == 0) return reply;
            if (type <= 0x0f) {
                if (depth != 0) throw new IOException("IPP 集合结构无效");
                group = type; key = ""; continue;
            }
            if (type == 0x7f) in.readInt();
            int len = in.readUnsignedShort();
            if (len > 255) throw new IOException("IPP 属性名过长");
            if (len > 0) {
                byte[] name = new byte[len];
                in.readFully(name);
                key = new String(name, StandardCharsets.US_ASCII);
            }
            byte[] value = new byte[in.readUnsignedShort()];
            in.readFully(value);
            if (type == 0x34) { depth++; continue; }
            if (type == 0x37) {
                if (--depth < 0) throw new IOException("IPP 集合无效");
                continue;
            }
            if (depth > 0 || group != (query ? 4 : 2) || value.length > 1024) continue;
            if (query ? !Arrays.asList(FIELDS).contains(key) : !"job-id".equals(key)) continue;
            String decoded = decode(type,value);
            if (decoded.isEmpty()) continue;
            List<String> list = reply.attrs.computeIfAbsent(key, k -> new ArrayList<>());
            if (list.size() >= 512) continue;
            if (!(key.equals("printer-name") || key.equals("printer-make-and-model"))) decoded = decoded.toLowerCase(Locale.ROOT);
            if ("media-supported".equals(key) && !Arrays.asList(Printer.MEDIA).contains(decoded)) decoded = "other";
            if (!list.contains(decoded)) list.add(decoded);
        }
        throw new IOException("打印机返回的属性过多");
    }

    private static String decode(int tag, byte[] v) {
        ByteBuffer b = ByteBuffer.wrap(v);
        switch (tag) {
            case 0x21: case 0x23: return v.length == 4 ? String.valueOf(b.getInt()) : "";
            case 0x22: return v.length == 1 ? String.valueOf(v[0] != 0) : "";
            case 0x33: return v.length == 8 ? b.getInt() + "-" + b.getInt() : "";
            case 0x32:
                if (v.length != 9) return "";
                int x = b.getInt(), y = b.getInt(), unit = b.get();
                if (x != y || x <= 0 || x > 10000 || (unit != 3 && unit != 4)) return "";
                return String.valueOf(unit == 3 ? x : Math.round(x * 2.54));
            case 0x35: case 0x36:
                if (v.length < 4) return "";
                int start = (b.getShort() & 65535) + 4;
                if (start > v.length || (b.getShort(start - 2) & 65535) != v.length - start) return "";
                return new String(v,start,v.length-start,StandardCharsets.UTF_8).trim();
            default: return tag >= 0x41 && tag <= 0x49 ? new String(v,StandardCharsets.UTF_8).trim() : "";
        }
    }
}
