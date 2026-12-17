package cn.lanprint.assistant;

import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import java.io.*;

/** Calibration artwork uses only physical dimensions, never device addresses or user content. */
final class TestPage {
    private static void center(Canvas c,Paint p,String text,float x,float y,float maxWidth,float size) {
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(size);
        float measured=p.measureText(text);
        if(measured>maxWidth)p.setTextSize(size*maxWidth/measured);
        c.drawText(text,x,y-(p.ascent()+p.descent())/2,p);
    }

    static void label(Canvas c,LabelSpec spec,int w,int h){
        Paint ink=new Paint();
        // Keep a full dot on every edge even on very small labels.
        c.drawRect(0,0,w,1,ink);
        c.drawRect(0,h-1,w,h,ink);
        c.drawRect(0,0,1,h,ink);
        c.drawRect(w-1,0,w,h,ink);
        int x=w/2,y=h/2,shorter=Math.min(w,h);
        int arm=Math.max(1,Math.min(18,shorter/10));
        c.drawRect(x-arm,y,x+arm+1,y+1,ink);
        c.drawRect(x,y-arm,x+1,y+arm+1,ink);
        if(shorter<32)return;
        int tick=Math.min(14,shorter/10);
        for(int i=8;i<w-1;i+=8){
            int length=i%40==0?tick:Math.max(2,tick/2);
            c.drawRect(i,0,i+1,length,ink);
            c.drawRect(i,h-length,i+1,h,ink);
        }
        for(int i=8;i<h-1;i+=8){
            int length=i%40==0?tick:Math.max(2,tick/2);
            c.drawRect(0,i,length,i+1,ink);
            c.drawRect(w-length,i,w,i+1,ink);
        }
        if(w<80||h<54)return;
        ink.setAntiAlias(true);
        ink.setTypeface(Typeface.DEFAULT_BOLD);
        float line=Math.min(68,h*.23f);
        center(c,ink,spec.size(),x,y-line,w-2*tick-6,Math.min(42,h*.17f));
        ink.setTypeface(Typeface.DEFAULT);
        center(c,ink,spec.model,x,y+line,w-2*tick-6,Math.min(30,h*.15f));
    }

    static String dimensions(String paper) {
        int[] mm=MobileRaster.dimensions(java.util.Arrays.asList(Printer.PAPERS).indexOf(paper),254);
        return LabelSpec.mm(mm[0])+" × "+LabelSpec.mm(mm[1])+" mm";
    }

    static Bitmap preview(String paper,boolean color){
        int[] pt=DirectPrinter.paperSize(paper);
        float scale=920f/pt[1];
        Bitmap image=Bitmap.createBitmap(Math.round(pt[0]*scale),920,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(image);
        canvas.scale(scale,scale);
        sheet(canvas,pt[0],pt[1],title(paper),color);
        return image;
    }

    static File pdf(File dir,String paper,boolean color) throws IOException {
        int[] pt=DirectPrinter.paperSize(paper);
        File file=File.createTempFile("lanprint-test-",".pdf",dir);
        boolean done=false;
        try(FileOutputStream stream=new FileOutputStream(file)){
            write(stream,pt[0],pt[1],title(paper),color);
            done=true;
            return file;
        }finally{if(!done)file.delete();}
    }

    static void write(OutputStream stream,int width,int height,String paper,boolean color) throws IOException {
        PdfDocument doc=new PdfDocument();
        try{
            PdfDocument.Page page=doc.startPage(new PdfDocument.PageInfo.Builder(width,height,1).create());
            try{sheet(page.getCanvas(),width,height,paper,color);}
            finally{doc.finishPage(page);}
            doc.writeTo(stream);
        }finally{doc.close();}
    }

    private static void sheet(Canvas c,int w,int h,String paper,boolean color){
        c.drawColor(Color.WHITE);
        Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        float mm=72f/25.4f, inset=10*mm, x=w/2f, y=h/2f;
        float width=w-2*inset, height=h-2*inset;
        float size=Math.min(22,Math.min(width/17,height/16));
        ink.setStrokeWidth(.8f);
        ink.setStyle(Paint.Style.STROKE);
        c.drawRect(inset,inset,w-inset,h-inset,ink);
        c.drawCircle(x,y,Math.min(8*mm,size*1.35f),ink);
        c.drawLine(x-1.6f*size,y,x+1.6f*size,y,ink);
        c.drawLine(x,y-1.6f*size,x,y+1.6f*size,ink);
        ink.setStyle(Paint.Style.FILL);
        ink.setTypeface(Typeface.DEFAULT_BOLD);
        center(c,ink,"打印测试页",x,inset+.105f*height,width*.9f,size*1.65f);
        ink.setTypeface(Typeface.DEFAULT);
        center(c,ink,paper,x,inset+.205f*height,width*.86f,size);
        center(c,ink,"中文  Aa Bb  0123456789",x,inset+.30f*height,width*.86f,size*.84f);
        int length=width>=124*mm?100:50;
        float start=x-length*mm/2, base=inset+height*.69f;
        c.drawLine(start,base,start+length*mm,base,ink);
        for(int i=0;i<=length;i++){
            float pos=start+i*mm;
            c.drawLine(pos,base,pos,base-(i%10==0?4:i%5==0?2.5f:1.3f)*mm,ink);
        }
        center(c,ink,length+" mm",x,base+size,width*.8f,size*.72f);
        int[] swatches=color?new int[]{Color.CYAN,Color.MAGENTA,Color.YELLOW,Color.RED,Color.GREEN,Color.BLUE,Color.BLACK}
                :new int[]{0xff111111,0xff333333,0xff555555,0xff777777,0xff999999,0xffbbbbbb,0xffdddddd};
        float block=width*.76f/swatches.length;
        for(int i=0;i<swatches.length;i++){
            ink.setColor(swatches[i]);
            float left=x-width*.38f+i*block;
            c.drawRect(left,inset+.81f*height,left+block-1,inset+.86f*height,ink);
        }
        ink.setColor(Color.BLACK);
        center(c,ink,(color?"彩色":"灰阶")+"  /  边框距纸边 10 mm",x,inset+.93f*height,width*.92f,size*.7f);
    }

    static String title(String paper){return paper+"   "+dimensions(paper);}
}
