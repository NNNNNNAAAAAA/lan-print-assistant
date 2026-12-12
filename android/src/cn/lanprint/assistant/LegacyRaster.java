package cn.lanprint.assistant;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Monochrome PCL 5 raster and PCL XL direct grayscale images, in page order. */
final class LegacyRaster {
    private static final String ESC = "\033", UEL = ESC + "%-12345X";
    private static final int[] PCL_SIZE = {26,25,2,27,3}, XL_SIZE = {2,16,0,5,1};
    private static final int[] THRESHOLDS = {0,8,2,10,12,4,14,6,3,11,1,9,15,7,13,5};
    private final OutputStream out;
    private final boolean xl, raw;
    private final int width, height, paper, side;
    private final byte[] bits;
    private final ByteArrayOutputStream block = new ByteArrayOutputStream();
    private int blockStart;
    private byte[] writeRow;

    LegacyRaster(OutputStream out, boolean xl, boolean raw, int paper, int side, int width, int height) throws IOException {
        this.out = out; this.xl = xl; this.raw = raw;
        this.width = width; this.height = height; this.paper = paper; this.side = side;
        bits = new byte[(width + 7) / 8];
        if (raw) ascii(UEL + "@PJL ENTER LANGUAGE=" + (xl ? "PCLXL" : "PCL") + "\r\n");
        if (xl) {
            ascii(") HP-PCL XL;2;1;LAN Print\n");
            xy(137,300,300); u8(134,0); u8(143,0); out.write(0x41); // BeginSession
            u8(136,0); u8(130,1); out.write(0x48); // OpenDataSource, little endian
        } else {
            ascii(ESC + "E" + ESC + "&l0O" + ESC + "&l" + PCL_SIZE[paper] + "A" + ESC + "&l" + side
                    + "S" + ESC + "&l0E" + ESC + "&l0L" + ESC + "&u300D");
            writeRow = (ESC + "*b" + bits.length + "W").getBytes(StandardCharsets.US_ASCII);
        }
    }

    void page(int index) throws IOException {
        if (xl) {
            u8(40,0); u8(37,XL_SIZE[paper]); u8(38,1);
            if (side == 0) u8(52,0);
            else { u8(53,side == 1 ? 1 : 0); u8(54,index & 1); }
            out.write(0x43); // BeginPage
            u8(3,1); out.write(0x6a); // Gray
            xy(76,0,0); out.write(0x6b); // SetCursor
            u8(100,0); u8(98,2); u16(108,width); u16(107,height); xy(103,width,height);
            out.write(0xb0); // BeginImage
            blockStart = 0;
        } else {
            ascii(ESC + "*p0X" + ESC + "*p0Y" + ESC + "*t300R" + ESC + "*r" + width
                    + "S" + ESC + "*r" + height + "T" + ESC + "*r1A" + ESC + "*b0M");
        }
    }

    static void monochrome(byte[] row, byte[] result, int y, boolean ink) {
        Arrays.fill(result, ink ? (byte)0 : (byte)0xff);
        for (int x = 0; x < row.length; x++) {
            if ((row[x] & 255) < 8 + THRESHOLDS[(y & 3) * 4 + (x & 3)] * 16)
                result[x / 8] ^= (byte)(128 >> (x & 7));
        }
    }

    void row(byte[] gray, int y) throws IOException {
        if (xl) {
            block.write(gray,0,width);
            for (int x = width; x % 4 != 0; x++) block.write(255);
            if (block.size() >= 48 * 1024 || y == height - 1) {
                u16(109,blockStart); u16(99,y + 1 - blockStart); u8(101,0); out.write(0xb1);
                out.write(0xfa); word(block.size()); word(block.size() >>> 16);
                block.writeTo(out); block.reset(); blockStart = y + 1;
            }
        } else {
            monochrome(gray,bits,y,true);
            out.write(writeRow); out.write(bits);
        }
    }

    void endPage() throws IOException {
        if (xl) { out.write(0xb2); out.write(0x44); }
        else ascii(ESC + "*rB\f");
    }

    void finish() throws IOException {
        if (xl) { out.write(0x49); out.write(0x42); }
        else ascii(ESC + "E");
        if (raw) ascii(UEL);
    }

    private void ascii(String value) throws IOException { out.write(value.getBytes(StandardCharsets.US_ASCII)); }
    private void word(int value) throws IOException { out.write(value); out.write(value >>> 8); }
    private void attr(int id) throws IOException { out.write(0xf8); out.write(id); }
    private void u8(int id, int value) throws IOException { out.write(0xc0); out.write(value); attr(id); }
    private void u16(int id, int value) throws IOException { out.write(0xc1); word(value); attr(id); }
    private void xy(int id, int x, int y) throws IOException { out.write(0xd1); word(x); word(y); attr(id); }
}
