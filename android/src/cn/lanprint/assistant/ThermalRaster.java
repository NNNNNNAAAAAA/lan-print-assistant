package cn.lanprint.assistant;

import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** The preview and the TSPL stream both use this exact 1-bit raster, MSB first. */
final class ThermalRaster {
    final LabelSpec spec;
    final int stride;
    final byte[] bits;

    ThermalRaster(LabelSpec spec){
        this.spec=spec;
        stride=(spec.printDots()+7)/8;
        bits=new byte[stride*spec.rows()];
        Arrays.fill(bits,(byte)0xff);
    }

    private interface Draw { void band(Bitmap bitmap,Rect clip,Matrix matrix); }

    static ThermalRaster testPage(LabelSpec spec){
        ThermalRaster raster=new ThermalRaster(spec);
        int w=spec.printDots(),h=spec.rows(),m=LabelSpec.dots(spec.margin);
        raster.bands(m,(band,clip,matrix)->{
            Canvas canvas=new Canvas(band);
            canvas.clipRect(clip);
            canvas.concat(matrix);
            canvas.translate(m,m);
            TestPage.label(canvas,spec,w-2*m,h-2*m);
        },new Matrix(),null);
        return raster;
    }

    static ThermalRaster render(File file,int page,LabelSpec spec,PhotoLayout photos,
                                DirectPrinter.Progress progress) throws IOException {
        return render(file,page,spec,photos,progress,PageEdits.NONE);
    }

    static ThermalRaster render(File file,int page,LabelSpec spec,PhotoLayout photos,
                                DirectPrinter.Progress progress,PageEdits edits) throws IOException {
        ThermalRaster raster=new ThermalRaster(spec);
        // A single photo per page uses its original crop, without the A4 document margins.
        if(photos!=null && photos.layout==0 && !edits.at(page).edited()){
            Bitmap image=photos.decode(page,4_000_000);
            try {
                RectF crop=new RectF(photos.crops.get(page));
                crop.left*=image.getWidth(); crop.right*=image.getWidth();
                crop.top*=image.getHeight(); crop.bottom*=image.getHeight();
                Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
                raster.draw(crop,photos.turns[page]!=0,progress,(band,clip,matrix)->{
                    Canvas canvas=new Canvas(band);
                    canvas.clipRect(clip);
                    canvas.concat(matrix);
                    canvas.clipRect(crop);
                    canvas.drawBitmap(image,null,new RectF(0,0,image.getWidth(),image.getHeight()),paint);
                });
            } finally {image.recycle();}
        } else {
            try(ParcelFileDescriptor fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
                PdfRenderer renderer=new PdfRenderer(fd); PdfRenderer.Page pg=renderer.openPage(page)){
                PageEdits.Page edited=edits.bind(pg);
                raster.draw(new RectF(0,0,edited.width,edited.height),edited.manualRotation,progress,
                        (band,clip,matrix)->edited.render(band,clip,matrix,PdfRenderer.Page.RENDER_MODE_FOR_PRINT));
            }
        }
        return raster;
    }

    private void draw(RectF src,boolean manualRotation,DirectPrinter.Progress progress,Draw draw){
        int w=spec.printDots(), h=spec.rows(), m=LabelSpec.dots(spec.margin);
        int angle=spec.turn==0?(!manualRotation && (src.width()>src.height())!=(w>h)?90:0):(spec.turn-1)*90;
        boolean sideways=angle%180!=0;
        float sx=(w-2*m)/(sideways?src.height():src.width());
        float sy=(h-2*m)/(sideways?src.width():src.height());
        float scale=spec.fill?Math.max(sx,sy):Math.min(sx,sy);
        Matrix base=new Matrix();
        base.setTranslate(-src.centerX(),-src.centerY());
        base.postRotate(angle);
        base.postScale(scale,scale);
        base.postTranslate(w/2f,h/2f);
        bands(m,draw,base,progress);
    }

    private void bands(int m,Draw draw,Matrix base,DirectPrinter.Progress progress){
        int w=spec.printDots(),h=spec.rows();
        Bitmap band=Bitmap.createBitmap(w,Math.min(h,256),Bitmap.Config.ARGB_8888);
        int[] pixels=new int[w];
        try{
            for(int y=m;y<h-m;y+=band.getHeight()){
                if(progress!=null)progress.update("正在生成黑白标签 · "+(100*y/h)+"%");
                int rows=Math.min(band.getHeight(),h-m-y);
                band.eraseColor(Color.WHITE);
                Matrix matrix=new Matrix(base);
                matrix.postTranslate(0,-y);
                draw.band(band,new Rect(m,0,w-m,rows),matrix);
                for(int line=0;line<rows;line++){
                    band.getPixels(pixels,0,w,0,line,w,1);
                    for(int x=m;x<w-m;x++){
                        int c=pixels[x];
                        if(299*Color.red(c)+587*Color.green(c)+114*Color.blue(c)<150000)
                            bits[(y+line)*stride+x/8]&=~(128>>(x%8));
                    }
                }
            }
        }finally{band.recycle();}
    }

    Bitmap preview(){
        int width=spec.paperDots(),height=spec.rows(),left=(width-spec.printDots())/2;
        int step=Math.max(1,(int)Math.ceil(Math.sqrt(width*(double)height/4_000_000)));
        int w=(width+step-1)/step,h=(height+step-1)/step;
        Bitmap image=Bitmap.createBitmap(w,h,Bitmap.Config.RGB_565);
        int[] row=new int[w];
        for(int y=0;y<h;y++){
            for(int x=0;x<w;x++){
                int dot=x*step-left;
                boolean black=dot>=0 && dot<spec.printDots() && (bits[y*step*stride+dot/8]&(128>>(dot%8)))==0;
                row[x]=black?Color.BLACK:Color.WHITE;
            }
            image.setPixels(row,0,w,0,y,w,1);
        }
        return image;
    }

    void write(OutputStream out,int copies,DirectPrinter.Progress progress) throws IOException {
        if(copies<1||copies>20)throw new IllegalArgumentException("份数应在 1–20 之间");
        String prefix="SIZE "+LabelSpec.mm(spec.width)+" mm,"+LabelSpec.mm(spec.height)+" mm\r\n"
                +"GAP "+LabelSpec.mm(spec.gap)+" mm,0 mm\r\nDIRECTION 1,0\r\nREFERENCE 0,0\r\nCLS\r\n"
                +"BITMAP 0,0,"+stride+","+spec.rows()+",0,";
        out.write(prefix.getBytes(StandardCharsets.US_ASCII));
        for(int offset=0;offset<bits.length;offset+=4096){
            progress.update("正在发送标签 · "+(offset*100/bits.length)+"%");
            out.write(bits,offset,Math.min(bits.length-offset,4096));
        }
        progress.update("正在提交标签…");
        out.write(("\r\nPRINT 1,"+copies+"\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }
}
