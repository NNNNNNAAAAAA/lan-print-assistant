package cn.lanprint.assistant;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** An explicit destination. Only read-only IPP queries may change capability information. */
final class Printer {
    static final String IPP = "ipp", IPPS = "ipps", RAW = "raw", LPD = "lpd";
    static final String PDF = "application/pdf", PWG = "image/pwg-raster", URF = "image/urf",
            PS = "application/postscript", PCL5 = "application/vnd.hp-pcl",
            PCL6 = "application/vnd.hp-pclxl", JPEG = "image/jpeg";
    static final String[] PAPERS = {"A4", "A5", "Letter", "A3", "Legal", "4x6"};
    static final String[] MEDIA = {"iso_a4_210x297mm", "iso_a5_148x210mm",
            "na_letter_8.5x11in", "iso_a3_297x420mm", "na_legal_8.5x14in", "na_index-4x6_4x6in"};
    static final String[] SIDES = {"one-sided","two-sided-long-edge","two-sided-short-edge"};
    static final String[] FLIPS = {"simplex","long-edge","short-edge"};
    static final String[] SIDE_LABELS = {"单面","双面 · 长边翻转","双面 · 短边翻转"};
    static final String[] RAW_FORMATS = {PS, PCL5, PCL6};
    static final String HP = "HP LaserJet 1320N";
    final String protocol, host, path, model, uuid, format, note;
    final String certificate;
    static final String BT="bluetooth", TSPL="TSPL";
    final LabelSpec label;

    Printer(String address, LabelSpec label) {
        if(!address.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}")) throw new IllegalArgumentException("蓝牙地址无效");
        this.label=label;
        model=label.model;
        protocol=BT; format=TSPL; host=address; port=0;
        certificate=uuid=path=note="";
        attrs=Collections.emptyMap();
    }

    boolean thermal(){return label!=null;}
    final int port;
    final Map<String,List<String>> attrs;

    Printer(String protocol, String host, int port, String path, String model, String uuid,
            String format, Map<String,List<String>> attrs, String note) {
        this(protocol,host,port,path,model,uuid,format,attrs,note,"");
    }

    private Printer(String protocol, String host, int port, String path, String model, String uuid,
            String format, Map<String,List<String>> attrs, String note, String certificate) {
        if (!certificate.isEmpty() && (!IPPS.equals(protocol) || !certificate.matches("[0-9A-F]{64}")))
            throw new IllegalArgumentException("证书指纹无效，请重新添加打印机");
        this.label=null;
        this.certificate = certificate;
        this.protocol = protocol;
        this.host = validHost(host);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("端口应在 1 至 65535 之间");
        this.port = port;
        this.path = path;
        this.model = label(model, this.host);
        this.uuid = label(uuid, "").toLowerCase(Locale.ROOT);
        this.format = format;
        this.attrs = attrs == null ? Collections.emptyMap() : attrs;
        this.note = label(note, "");
        if (isIpp()) {
            if (port == 9100 || port == 515) throw new IllegalArgumentException("请勿向 RAW 或 LPD 端口发送 IPP 查询");
            if (path.length() > 1024 || !path.startsWith("/") || path.startsWith("//")
                    || path.matches(".*[?#\\\\].*") || path.matches(".*(?i:%0[ad]|%00).*"))
                throw new IllegalArgumentException("IPP 队列路径无效");
            URI uri = URI.create(uri());
            for (String segment : uri.getPath().split("/")) {
                if (segment.equals(".") || segment.equals("..") || segment.indexOf('\\') >= 0)
                    throw new IllegalArgumentException("IPP 路径包含无效分段");
            }
            if (!uri.normalize().equals(uri) || uri.getRawUserInfo() != null || uri.getHost() == null)
                throw new IllegalArgumentException("IPP 地址无效");
        } else if (LPD.equals(protocol)) {
            if (!path.matches("[A-Za-z0-9._-]{1,127}")) throw new IllegalArgumentException("请输入正确的 LPD 队列名");
        } else if (!RAW.equals(protocol)) throw new IllegalArgumentException("不支持此协议");
    }

    static String label(String s, String fallback) {
        if (s == null) return fallback;
        String cleaned = s.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
        return cleaned.isEmpty() ? fallback : cleaned.substring(0, Math.min(120, cleaned.length()));
    }

    static String validHost(String value) {
        String h = value.trim();
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        boolean ip6 = h.contains(":");
        if (h.length() > 253 || h.contains("..") || !(ip6
                ? h.matches("[a-fA-F0-9:.]+(%[a-zA-Z0-9_.-]+)?")
                : h.matches("[a-zA-Z0-9][a-zA-Z0-9_.-]*")))
            throw new IllegalArgumentException("请填写打印机 IP 或主机名");
        if (ip6) URI.create("ipp://[" + h + "]/");
        else if (h.matches("[0-9.]+")) {
            String[] parts=h.split("\\.",-1);
            if(parts.length!=4)throw new IllegalArgumentException("IPv4 地址无效");
            for(String part:parts)if(!part.matches("[0-9]{1,3}") || Integer.parseInt(part)>255)
                throw new IllegalArgumentException("IPv4 地址无效");
        }
        return h;
    }

    static Printer hp(String host, int port) {
        return new Printer(RAW, host, port, "", HP, "", PS, null, "");
    }

    static Printer parseIpp(String address) {
        String value = address.trim();
        if (!value.contains("://")) value = "ipp://" + value;
        URI uri = URI.create(value);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!Arrays.asList(IPP, IPPS).contains(scheme) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null)
            throw new IllegalArgumentException("请输入 IP、主机名或完整的 ipp:// 或 ipps:// 队列地址");
        String path = uri.getRawPath();
        if (path.isEmpty()) path = "/ipp/print";
        int port = uri.getPort() < 0 ? 631 : uri.getPort();
        return new Printer(scheme, uri.getHost(), port, path, "", "", "", null, "");
    }

    boolean isIpp() { return IPP.equals(protocol) || IPPS.equals(protocol); }
    Printer trust(String fingerprint) {
        return new Printer(protocol,host,port,path,model,uuid,format,attrs,note,fingerprint);
    }
    boolean isRaster() { return PWG.equals(format) || URF.equals(format); }
    boolean isPcl() { return PCL5.equals(format) || PCL6.equals(format); }
    boolean usable() { return !format.isEmpty() && note.isEmpty(); }
    String authority() { return thermal()?host:(host.contains(":") ? "[" + host + "]" : host) + ":" + port; }
    String uri() { return protocol + "://" + authority() + (LPD.equals(protocol) ? "/" : "") + path; }
    String key() { return uri() + "|" + (isIpp() ? "" : format); }
    String address() { return authority() + (LPD.equals(protocol) ? "/" : "") + path; }
    String protocolName() { return thermal()?"蓝牙":protocol.toUpperCase(Locale.ROOT); }

    static String language(String format) {
        switch (format) {
            case TSPL: return "TSPL";
            case PDF: return "PDF";
            case PS: return "PostScript";
            case PWG: return "PWG Raster";
            case URF: return "AirPrint 光栅";
            case JPEG: return "JPEG";
            case PCL5: return "PCL 5";
            case PCL6: return "PCL 6 / XL";
            default: return "未识别打印语言";
        }
    }

    static String choose(List<String> formats, boolean ipp) {
        String[] choices = ipp ? new String[]{PDF, PWG, URF, PS, PCL6, PCL5, JPEG} : RAW_FORMATS;
        for (String fmt : choices) if (formats.contains(fmt)) return fmt;
        return "";
    }

    List<String> values(String key) {
        List<String> result = attrs.get(key);
        return result == null ? Collections.emptyList() : result;
    }

    String first(String key) { return values(key).isEmpty() ? "" : values(key).get(0); }
    boolean has(String key, String value) { return values(key).contains(value); }

    boolean color() {
        if (!isIpp() || PS.equals(format) || isPcl()) return false;
        if ("false".equals(first("color-supported"))) return false;
        if (!values("print-color-mode-supported").isEmpty() && !has("print-color-mode-supported", "color")) return false;
        if (PWG.equals(format) && !values("pwg-raster-document-type-supported").isEmpty()
                && !has("pwg-raster-document-type-supported", "srgb_8")) return false;
        if (URF.equals(format) && !values("urf-supported").isEmpty() && !has("urf-supported", "srgb24")) return false;
        return "true".equals(first("color-supported")) || has("print-color-mode-supported", "color")
                || has("pwg-raster-document-type-supported", "srgb_8") || has("urf-supported", "srgb24");
    }

    boolean side(int which) {
        if(thermal()) return which==0;
        return isIpp() ? (values("sides-supported").isEmpty() ? which == 0
                : has("sides-supported", SIDES[which])) : which == 0 || !has("duplex", "false");
    }

    boolean paper(int which) {
        if ((isPcl() || PS.equals(format)) && which == 5) return false;
        return values("media-supported").isEmpty() || has("media-supported", MEDIA[which]);
    }

    String summary() {
        if(thermal())return "蓝牙 · TSPL · 黑白单面\n"+label.summary();
        return protocolName() + (certificate.isEmpty() ? "" : " · 已核对指纹") + " · " + language(format) + (format.isEmpty() ? "" :
                (color() ? " · 彩色" : " · 黑白") + (isIpp() ?
                        (side(1) || side(2) ? " · 双面" : " · 单面") : ""));
    }

    JSONObject json() throws Exception {
        if(thermal())return new JSONObject().put("protocol",BT).put("host",host).put("model",model).put("label",label.json());
        return new JSONObject().put("protocol", protocol).put("host",host).put("port",port)
                .put("path",path).put("model",model).put("uuid",uuid).put("format",format)
                .put("attrs",new JSONObject(attrs)).put("certificateSha256",certificate);
    }

    static Printer load(JSONObject json) throws Exception {
        if(BT.equals(json.getString("protocol")))return new Printer(json.getString("host"),
                LabelSpec.load(json.getString("model"),json.getJSONObject("label")));
        Map<String,List<String>> fields = new LinkedHashMap<>();
        JSONObject obj = json.optJSONObject("attrs");
        if (obj != null) for (java.util.Iterator<String> it = obj.keys(); it.hasNext();) {
            String name = it.next();
            JSONArray values = obj.getJSONArray(name);
            List<String> entries = new ArrayList<>();
            for (int i = 0; i < values.length(); i++) entries.add(values.getString(i));
            fields.put(name, entries);
        }
        return new Printer(json.getString("protocol"),json.getString("host"),json.getInt("port"),
                json.getString("path"),json.getString("model"),json.optString("uuid"),
                json.getString("format"),fields,"",json.optString("certificateSha256",""));
    }
}
