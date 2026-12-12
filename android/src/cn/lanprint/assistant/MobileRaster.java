package cn.lanprint.assistant;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** PWG Raster and Apple Raster (URF) share pixel-oriented run-length encoding. */
final class MobileRaster {
    final int dpi, width, height, channels;
    private final DataOutputStream out;
    private final boolean urf, ink;
    private final byte[] bits, saved;
    private final int paper, side, count;
    private final String back;
    private int repeats;
    private static final String TYPES = "pwg-raster-document-type-supported";
    private static final int[][] MEDIA_MM100 = {{21000,29700},{14800,21000},{21590,27940},
            {29700,42000},{21590,35560},{10160,15240}};

    static int[] dimensions(int paper, int dpi) {
        int[] mm = MEDIA_MM100[paper];
        return new int[]{(int)Math.round(mm[0] * dpi / 2540.0), (int)Math.round(mm[1] * dpi / 2540.0)};
    }

    MobileRaster(OutputStream out, Printer p, int paper, int side, boolean color, int count) throws Exception {
        this.out = new DataOutputStream(out);
        this.paper = paper; this.side = side; this.count = count;
        urf = Printer.URF.equals(p.format);
        boolean gray8, rgb;
        String sheetBack;
        List<String> resolutions = new ArrayList<>();
        if (urf) {
            List<String> values = p.values("urf-supported");
            gray8 = values.isEmpty() || values.contains("w8");
            rgb = values.contains("srgb24");
            sheetBack = values.contains("dm2") ? "flipped" : values.contains("dm3") ?
                    "rotated" : values.contains("dm4") ? "manual-tumble" : "normal";
            for (String value : values) {
                if (value.startsWith("rs")) resolutions.addAll(Arrays.asList(value.substring(2).split("-")));
            }
        } else {
            gray8 = p.values(TYPES).isEmpty() || p.has(TYPES,"sgray_8");
            rgb = p.has(TYPES,"srgb_8");
            sheetBack = p.first("pwg-raster-document-sheet-back");
            resolutions.addAll(p.values("pwg-raster-document-resolution-supported"));
        }
        back = sheetBack;
        if (resolutions.isEmpty()) resolutions.addAll(p.values("printer-resolution-supported"));
        int chosen = resolutions.isEmpty() ? 300 : 0;
        for (String value : resolutions) {
            if (!value.matches("[0-9]{2,4}")) continue;
            int candidate = Integer.parseInt(value);
            if (candidate < 72 || candidate > 600) continue;
            if (chosen == 0 || (chosen < 300 && candidate > chosen)
                    || (candidate >= 300 && candidate < chosen)) chosen = candidate;
        }
        if (chosen == 0) throw new IOException("打印机公布的光栅分辨率不受支持，请用系统打印。");
        dpi = chosen;
        int[] size = dimensions(paper,dpi);
        width = size[0]; height = size[1];
        channels = color || (!gray8 && rgb) ? 3 : 1;
        ink = !urf && p.has(TYPES,"black_1");
        bits = channels == 1 && !gray8 ? new byte[(width + 7) / 8] : null;
        if ((bits != null && !ink && !p.has(TYPES,"sgray_1")) || (color && !rgb && !p.values(TYPES).isEmpty()))
            throw new IOException("此设备的光栅颜色格式需要系统打印服务。");
        saved = new byte[bits != null ? bits.length : channels * width];
        this.out.writeBytes(urf ? "UNIRAST\0" : "RaS2");
        if (urf) this.out.writeInt(count);
    }

    int[] page(int index) throws Exception {
        repeats = 0;
        int cross = 1, feed = 1;
        if (side != 0 && (index & 1) != 0) {
            if ("flipped".equals(back)) { if (side == 1) feed = -1; else cross = -1; }
            if ((side == 1 && "rotated".equals(back)) || (side == 2 && "manual-tumble".equals(back))) {
                cross = -1; feed = -1;
            }
        }
        if (urf) {
            ByteBuffer b = ByteBuffer.allocate(32);
            b.put((byte)(channels * 8)).put((byte)(channels == 3 ? 1 : 0));
            b.put((byte)(side == 1 ? 3 : side == 2 ? 2 : 1)).put((byte)4);
            b.putInt(12,width).putInt(16,height).putInt(20,dpi);
            out.write(b.array());
        } else {
            int[] pt = DirectPrinter.paperSize(Printer.PAPERS[paper]);
            ByteBuffer b = ByteBuffer.allocate(1796);
            b.put("PwgRaster".getBytes(StandardCharsets.US_ASCII));
            b.putInt(272,side == 0 ? 0 : 1).putInt(276,dpi).putInt(280,dpi);
            b.putInt(340,1).putInt(352,pt[0]).putInt(356,pt[1]).putInt(368,side == 2 ? 1 : 0);
            b.putInt(372,width).putInt(376,height).putInt(384,bits == null ? 8 : 1);
            b.putInt(388,bits == null ? channels * 8 : 1).putInt(392,saved.length);
            b.putInt(400,channels == 3 ? 19 : (bits != null && ink ? 3 : 18)).putInt(420,channels);
            b.putInt(452,count).putInt(456,cross).putInt(460,feed);
            b.putInt(472,width).putInt(476,height).putInt(480,0x00ffffff).putInt(484,4);
            b.position(1732);
            b.put(Printer.MEDIA[paper].getBytes(StandardCharsets.US_ASCII));
            out.write(b.array());
        }
        return new int[]{cross,feed};
    }

    void row(byte[] pixels, int y) throws IOException {
        if (bits != null) {
            LegacyRaster.monochrome(pixels,bits,y,ink);
            pixels = bits;
        }
        if (repeats == 256 || (repeats != 0 && !Arrays.equals(saved,pixels))) flush();
        if (repeats == 0) System.arraycopy(pixels,0,saved,0,saved.length);
        repeats++;
    }

    void flush() throws IOException {
        if (repeats == 0) return;
        out.writeByte(repeats - 1);
        repeats = 0;
        encode(out,saved,channels);
    }

    static void encode(OutputStream out, byte[] row, int n) throws IOException {
        int length = row.length;
        for (int i = 0; i < length;) {
            int start = i;
            i += n;
            if (i < length && same(row,start,i,n)) {
                while (i < length && i - start < n * 128 && same(row,start,i,n)) i += n;
                out.write((i - start) / n - 1);
                out.write(row,start,n);
            } else {
                while (i < length && i - start < n * 128
                        && (i + n == length || !same(row,i,i+n,n))) i += n;
                int count = (i - start) / n;
                out.write(count == 1 ? 0 : 257 - count);
                out.write(row,start,i-start);
            }
        }
    }

    private static boolean same(byte[] r, int a, int b, int n) {
        return r[a] == r[b] && (n == 1 || (r[a+1] == r[b+1] && r[a+2] == r[b+2]));
    }
}
