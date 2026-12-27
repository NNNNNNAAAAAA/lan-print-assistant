package cn.lanprint.assistant;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.Locale;

final class PageOutput {
    private static final long LIMIT = 512L * 1024 * 1024;

    private static Matrix fit(PageEdits.Page page, int width, int height, int margin, int flipX, int flipY) {
        float w = page.width, h = page.height;
        float normal = Math.min((width-2f*margin)/w,(height-2f*margin)/h);
        float rotated = Math.min((width-2f*margin)/h,(height-2f*margin)/w);
        Matrix m = new Matrix();
        if (!page.manualRotation && rotated > normal + 0.0001f) {
            m.setValues(new float[]{0,-rotated,(width + h*rotated)/2,rotated,0,(height-w*rotated)/2,0,0,1});
        } else {
            m.setValues(new float[]{normal,0,(width-w*normal)/2,0,normal,(height-h*normal)/2,0,0,1});
        }
        m.postScale(flipX,flipY,width/2f,height/2f);
        return m;
    }

    private static void checkSize(File spool) throws IOException {
        if (spool.length() > LIMIT) throw new IOException("打印数据超过 512 MiB，请缩小页码范围分批打印。");
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("打印已中断");
    }

    static File raster(File pdf, Printer p, int[] pages, int copies, int paper, int side, boolean color,
            int band, DirectPrinter.Progress progress, boolean test, PageEdits edits) throws Exception {
        File spool = File.createTempFile("lanprint-raster-",".bin",pdf.getParentFile());
        boolean complete = false;
        int pad = side != 0 && pages.length % 2 == 1 ? 1 : 0;
        int count = copies * (pages.length + pad) - pad;
        try {
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(pdf,ParcelFileDescriptor.MODE_READ_ONLY);
                    PdfRenderer renderer = new PdfRenderer(fd);
                    OutputStream out = new BufferedOutputStream(new FileOutputStream(spool),65536)) {
                MobileRaster mobile = p.isRaster() ? new MobileRaster(out,p,paper,side,color,count) : null;
                int[] size = MobileRaster.dimensions(paper,300);
                // PCL 5 positions X at the left printable edge; keep the image within both side margins.
                int width = mobile == null ? size[0] - (Printer.PCL5.equals(p.format) ? 144 : 0) : mobile.width;
                int height = mobile == null ? size[1] : mobile.height;
                int margin = mobile == null ? 75 : Math.max(12,mobile.dpi / 5);
                int channels = mobile == null ? 1 : mobile.channels;
                LegacyRaster legacy = mobile != null ? null : new LegacyRaster(out,Printer.PCL6.equals(p.format),
                        !p.isIpp(),paper,side,width,height);
                int[] argb = new int[width];
                byte[] row = new byte[width * channels];
                Bitmap tile = Bitmap.createBitmap(width,band,Bitmap.Config.ARGB_8888);
                try {
                    for (int i=0; i<count; i++) {
                        int pos = i % (pages.length + pad);
                        boolean blank = pos == pages.length;
                        String label = "本机渲染 " + (i+1) + "/" + count + " 页";
                        progress.update(label);
                        int[] flip = {1,1};
                        if (mobile != null) flip = mobile.page(i); else legacy.page(i);
                        try (PdfRenderer.Page original = blank ? null : renderer.openPage(pages[pos])) {
                            PageEdits.Page page = blank ? null : edits.bind(original);
                            Matrix fit = blank ? null : fit(page,width,height,margin,flip[0],flip[1]);
                            if(test&&!blank){
                                // Test artwork already has a 10 mm inset. Keep its physical scale even
                                // on a PCL 5 canvas that omits the unprintable left and right strips.
                                int[] full=mobile==null?size:MobileRaster.dimensions(paper,mobile.dpi);
                                fit.setScale(full[0]/(float)page.width,full[1]/(float)page.height);
                                fit.postTranslate((width-full[0])/2f,0);
                            }
                            for (int top=0; top<height; top+=band) {
                                checkSize(spool);
                                if (top % (band*8) == 0) progress.update(label + " · " + (top * 100 / height) + "%");
                                tile.eraseColor(Color.WHITE);
                                if (!blank) {
                                    Matrix matrix = new Matrix(fit);
                                    matrix.postTranslate(0,-top);
                                    page.render(tile,null,matrix,PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                                }
                                for (int y=0; y<Math.min(band,height-top); y++) {
                                    tile.getPixels(argb,0,width,0,y,width,1);
                                    for (int x=0, b=0; x<width; x++) {
                                        int pixel=argb[x];
                                        int r=(pixel>>>16)&255, g=(pixel>>>8)&255, blue=pixel&255;
                                        if (!color || channels==1) r=g=blue=(77*r + 150*g + 29*blue + 128) >> 8;
                                        row[b++]=(byte)r;
                                        if (channels == 3) { row[b++]=(byte)g; row[b++]=(byte)blue; }
                                    }
                                    if (mobile != null) mobile.row(row,top+y); else legacy.row(row,top+y);
                                }
                            }
                        }
                        if (mobile != null) mobile.flush(); else legacy.endPage();
                    }
                    if (legacy != null) legacy.finish();
                } finally { tile.recycle(); }
            }
            checkSize(spool);
            complete = true;
            return spool;
        } finally { if (!complete) spool.delete(); }
    }

    /** Only selected pages are ever included. Write each JPEG and PDF object straight to disk. */
    static File selected(File pdf, int[] pages, boolean color, boolean jpegOnly, DirectPrinter.Progress progress, PageEdits edits) throws Exception {
        if (jpegOnly && pages.length != 1) throw new IOException("这台打印机仅接收单张 JPEG，请选择一页或用系统打印。");
        File spool = File.createTempFile("lanprint-pages-",jpegOnly ? ".jpg" : ".pdf",pdf.getParentFile());
        boolean complete = false;
        try {
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(pdf,ParcelFileDescriptor.MODE_READ_ONLY);
                    PdfRenderer renderer = new PdfRenderer(fd);
                    RandomAccessFile out = new RandomAccessFile(spool,"rw")) {
                if (pages.length < 1 || pages.length > 2000) throw new IOException("请选择 1 至 2000 页。");
                long[] offsets = new long[3+3*pages.length];
                if (!jpegOnly) {
                    out.writeBytes("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
                    offsets[1] = out.getFilePointer();
                    out.writeBytes("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
                    offsets[2] = out.getFilePointer();
                    out.writeBytes("2 0 obj\n<< /Type /Pages /Count " + pages.length + " /Kids [");
                    for (int i=0; i<pages.length; i++) out.writeBytes((i*3+3) + " 0 R ");
                    out.writeBytes("] >>\nendobj\n");
                }
                for (int i=0; i<pages.length; i++) {
                    progress.update("正在准备第 " + (pages[i]+1) + " 页…");
                    try (PdfRenderer.Page original = renderer.openPage(pages[i])) {
                        PageEdits.Page page=edits.bind(original);
                        int w = page.width, h = page.height;
                        double scale = Math.min(3.0,Math.min(4096.0/Math.max(w,h),Math.sqrt(6500000.0/w/h)));
                        int width = Math.max(1,(int)Math.round(w*scale)), height = Math.max(1,(int)Math.round(h*scale));
                        Bitmap bitmap = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
                        try {
                            bitmap.eraseColor(Color.WHITE);
                            page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                            if (!color) {
                                int[] line = new int[width];
                                for (int y=0; y<height; y++) {
                                    bitmap.getPixels(line,0,width,0,y,width,1);
                                    for (int x=0; x<width; x++) {
                                        int p = line[x];
                                        int v=(77*((p>>>16)&255)+150*((p>>>8)&255)+29*(p&255)+128)>>8;
                                        line[x]=0xff000000 | v*0x010101;
                                    }
                                    bitmap.setPixels(line,0,width,0,y,width,1);
                                }
                            }
                            long sizeAt = 0;
                            if (!jpegOnly) {
                                int id = i*3+3;
                                offsets[id] = out.getFilePointer();
                                out.writeBytes(id + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + w + " " + h
                                        + "] /Resources << /XObject << /Im " + (id+2) + " 0 R >> >> /Contents " + (id+1) + " 0 R >>\nendobj\n");
                                offsets[id+1] = out.getFilePointer();
                                String cmd = "q " + w + " 0 0 " + h + " 0 0 cm /Im Do Q\n";
                                out.writeBytes((id+1) + " 0 obj\n<< /Length " + cmd.length() + " >>\nstream\n" + cmd + "endstream\nendobj\n");
                                offsets[id+2] = out.getFilePointer();
                                out.writeBytes((id+2) + " 0 obj\n<< /Type /XObject /Subtype /Image /ColorSpace /DeviceRGB /Width " + width
                                        + " /Height " + height + " /BitsPerComponent 8 /Filter /DCTDecode /Length ");
                                sizeAt = out.getFilePointer();
                                out.writeBytes("          >>\nstream\n");
                            }
                            long start = out.getFilePointer();
                            OutputStream dest = new OutputStream() {
                                @Override public void write(int b) throws IOException { out.write(b); }
                                @Override public void write(byte[] b,int offset,int len) throws IOException { out.write(b,offset,len); }
                            };
                            if (!bitmap.compress(Bitmap.CompressFormat.JPEG,94,dest)) throw new IOException("页面编码失败。");
                            if (!jpegOnly) {
                                long end = out.getFilePointer();
                                out.seek(sizeAt);
                                out.writeBytes(String.valueOf(end-start));
                                out.seek(end);
                                out.writeBytes("\nendstream\nendobj\n");
                            }
                        } finally { bitmap.recycle(); }
                    }
                    checkSize(spool);
                }
                if (!jpegOnly) {
                    long pos = out.getFilePointer();
                    out.writeBytes("xref\n0 " + offsets.length + "\n0000000000 65535 f \n");
                    for (int i=1; i<offsets.length; i++) out.writeBytes(String.format(Locale.ROOT,"%010d 00000 n \n",offsets[i]));
                    out.writeBytes("trailer\n<< /Size " + offsets.length + " /Root 1 0 R >>\nstartxref\n" + pos + "\n%%EOF\n");
                }
            }
            complete = true;
            return spool;
        } finally { if (!complete) spool.delete(); }
    }
}
