package cn.lanprint.assistant;

import android.content.Context;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.media.ExifInterface;
import android.os.Bundle;
import java.io.*;
import java.util.*;

/** Crop coordinates refer to the displayed, EXIF-corrected and rotated photo. */
final class PhotoLayout {
    static final int MAX=12;
    static final int[] COUNTS={1,2,4,6,9};
    final ArrayList<File> files=new ArrayList<>();
    final ArrayList<RectF> crops=new ArrayList<>();
    final int[] turns=new int[MAX];
    int layout;
    boolean fill;

    PhotoLayout(File file) { this(Collections.singletonList(file)); }
    boolean sameLayout(PhotoLayout original) {
        if(layout!=original.layout||fill!=original.fill||!Arrays.equals(turns,original.turns))return false;
        for(int i=0;i<files.size();i++){
            PageEdits.Frame frame=new PageEdits.Frame(turns[i],crops.get(i));
            if(!frame.same(new PageEdits.Frame(original.turns[i],original.crops.get(i))))return false;
        }
        return true;
    }
    PhotoLayout(List<File> input) {
        files.addAll(input);
        for(File f:files) crops.add(new RectF(0,0,1,1));
        layout=files.size()==1?0:files.size()==2?1:2;
    }
    void rotate(int i) {
        turns[i]=(turns[i]+1)%4;
        RectF old=crops.get(i);
        old.set(1-old.bottom,old.left,1-old.top,old.right);
    }
    Bundle save() {
        Bundle state=new Bundle();
        ArrayList<String> paths=new ArrayList<>();
        for(File f:files) paths.add(f.getAbsolutePath());
        state.putStringArrayList("photos",paths);
        state.putParcelableArrayList("crop",crops);
        state.putIntArray("turns",turns);
        state.putInt("layout",layout);
        state.putBoolean("fill",fill);
        return state;
    }
    static PhotoLayout load(Bundle state) {
        List<File> files=new ArrayList<>();
        for(String path:state.getStringArrayList("photos")) files.add(new File(path));
        PhotoLayout result=new PhotoLayout(files);
        result.crops.clear();
        for(RectF crop:state.<RectF>getParcelableArrayList("crop")) result.crops.add(new RectF(crop));
        System.arraycopy(state.getIntArray("turns"),0,result.turns,0,MAX);
        result.layout=state.getInt("layout");
        result.fill=state.getBoolean("fill");
        return result;
    }

    Bitmap decode(int i,long limit) throws IOException {
        return decode(i,limit,turns[i]);
    }

    Bitmap decode(int i,long limit,int rotation) throws IOException {
        File source=files.get(i);
        if (!source.isFile()) throw new IOException("第 "+(i+1)+" 张照片已被清理，请重新选择。");
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("手机无法解码此图片，请另存为 JPG 或 PNG 后重试。");
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while ((long) Math.ceil(bounds.outWidth / (double) options.inSampleSize)
                * (long) Math.ceil(bounds.outHeight / (double) options.inSampleSize) > limit
                || Math.max(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 8192) {
            options.inSampleSize *= 2;
        }
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap = BitmapFactory.decodeFile(source.getAbsolutePath(), options);
        if (bitmap == null) throw new IOException("图片解码失败。");

        try {
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try {
                orientation = new ExifInterface(source.getAbsolutePath()).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            } catch (IOException ignored) {
                // Some supported image formats have no EXIF metadata.
            }
            Matrix transform = orientationMatrix(orientation);
            transform.postRotate(rotation * 90f);
            if (!transform.isIdentity()) {
                Bitmap oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(),
                        bitmap.getHeight(), transform, true);
                if (oriented != bitmap) bitmap.recycle();
                bitmap = oriented;
            }
            return bitmap;
        } catch (RuntimeException | OutOfMemoryError ex) {
            bitmap.recycle();
            throw ex;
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



    File render(Context context) throws IOException {
        int count=COUNTS[layout], cols=count==9?3:count==1 || count==2?1:2;
        int rows=count/cols;
        long pixels=Math.min(4_000_000L/count,16_000_000L/files.size());
        PdfDocument doc=new PdfDocument();
        File file=null;
        boolean done=false;
        Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
        try {
            for(int start=0;start<files.size();start+=count) {
                PdfDocument.Page page=null;
                try {
                    for(int i=start;i<Math.min(start+count,files.size());i++) {
                        Bitmap image=decode(i,pixels);
                        try {
                            RectF crop=crops.get(i);
                            int w=image.getWidth(),h=image.getHeight();
                            int x=Math.min(w-1,Math.round(crop.left*w)), y=Math.min(h-1,Math.round(crop.top*h));
                            Rect src=new Rect(x,y,Math.max(x+1,Math.round(crop.right*w)),Math.max(y+1,Math.round(crop.bottom*h)));
                            if (page==null) {
                                boolean wide=count==1 && src.width()>src.height();
                                page=doc.startPage(new PdfDocument.PageInfo.Builder(wide?842:595,wide?595:842,start/count+1).create());
                                page.getCanvas().drawColor(Color.WHITE);
                            }
                            Canvas canvas=page.getCanvas();
                            float cw=(page.getInfo().getPageWidth()-48f-10*(cols-1))/cols;
                            float ch=(page.getInfo().getPageHeight()-48f-10*(rows-1))/rows;
                            float left=24+((i-start)%cols)*(cw+10);
                            float top=24+((i-start)/cols)*(ch+10);
                            float scale=fill?Math.max(cw/src.width(),ch/src.height()):Math.min(cw/src.width(),ch/src.height());
                            float dx=(cw-src.width()*scale)/2,dy=(ch-src.height()*scale)/2;
                            canvas.save();
                            canvas.clipRect(left,top,left+cw,top+ch);
                            canvas.drawBitmap(image,src,new RectF(left+dx,top+dy,left+cw-dx,top+ch-dy),paint);
                            canvas.restore();
                        } finally { image.recycle(); }
                    }
                } finally { if(page!=null) doc.finishPage(page); }
            }
            file=File.createTempFile("lanprint-image-", ".pdf",context.getCacheDir());
            try(FileOutputStream out=new FileOutputStream(file)) { doc.writeTo(out); }
            done=true;
            return file;
        } finally { doc.close(); if(!done && file!=null) file.delete(); }
    }
}
