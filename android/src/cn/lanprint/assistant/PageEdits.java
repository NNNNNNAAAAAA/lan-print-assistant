package cn.lanprint.assistant;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.util.SparseArray;

/** Immutable per-document edits. Coordinates refer to the displayed page after quarter turns. */
final class PageEdits {
    static final class Frame {
        static final Frame ORIGINAL = new Frame(0, new RectF(0, 0, 1, 1));
        final int turns;
        private final RectF crop;

        Frame(int turns, RectF crop) {
            if (turns < 0 || turns > 3 || !(crop.left >= 0 && crop.top >= 0
                    && crop.right <= 1 && crop.bottom <= 1 && crop.width() >= .0099f && crop.height() >= .0099f))
                throw new IllegalArgumentException("页面选区无效");
            this.turns = turns;
            this.crop = new RectF(crop);
        }

        RectF bounds() { return new RectF(crop); }

        Frame turn(boolean right) {
            return right ? new Frame((turns+1)%4, new RectF(1-crop.bottom, crop.left, 1-crop.top, crop.right))
                    : new Frame((turns+3)%4, new RectF(crop.top, 1-crop.right, crop.bottom, 1-crop.left));
        }

        boolean same(Frame other) {
            return turns == other.turns && Math.abs(crop.left-other.crop.left)<.00001f
                    && Math.abs(crop.top-other.crop.top)<.00001f && Math.abs(crop.right-other.crop.right)<.00001f
                    && Math.abs(crop.bottom-other.crop.bottom)<.00001f;
        }

        boolean edited() { return !same(ORIGINAL); }
        String description() {
            if (!edited()) return "原始页面";
            String angle = turns==0 ? "" : "旋转 "+turns*90+"°";
            if (crop.width()>.99999f && crop.height()>.99999f) return angle;
            return turns==0 ? "已裁切" : "已裁切 · "+angle;
        }
    }

    static final PageEdits NONE = new PageEdits(Frame.ORIGINAL, new SparseArray<>());
    private final Frame common;
    private final SparseArray<Frame> exceptions;
    private final int[] photoTurns;

    private PageEdits(Frame common, SparseArray<Frame> exceptions) {
        this(common,exceptions,null);
    }

    private PageEdits(Frame common, SparseArray<Frame> exceptions, int[] photoTurns) {
        this.common=common;
        this.exceptions=exceptions;
        this.photoTurns=photoTurns;
    }

    // Single photos are already rotated in their PDF. Keep the requested angle when
    // placing on fixed media, without rotating twice or rasterizing that PDF again.
    PageEdits forPrint(PhotoLayout photos) {
        if(photos==null||photos.layout!=0)return this;
        return new PageEdits(common,exceptions,photos.turns.clone());
    }

    Frame at(int page) { return exceptions.get(page,common); }
    boolean any() { return common.edited() || exceptions.size()!=0; }
    boolean includesEdits(int[] pages) {
        for (int page:pages) if (at(page).edited()) return true;
        return false;
    }

    PageEdits with(int page, Frame frame, boolean all) {
        if (all) return frame.edited() ? new PageEdits(frame,new SparseArray<>()) : NONE;
        SparseArray<Frame> next=exceptions.clone();
        if (common.same(frame)) next.remove(page); else next.put(page,frame);
        return new PageEdits(common,next);
    }

    // One entry for the default and one for each exception, not one bitmap per page.
    Bundle save() {
        Bundle state=new Bundle();
        int[] keys=new int[exceptions.size()+1];
        float[] values=new float[keys.length*5];
        for(int i=0;i<keys.length;i++) {
            keys[i]=i==0 ? -1 : exceptions.keyAt(i-1);
            Frame frame=i==0 ? common : exceptions.valueAt(i-1);
            int k=i*5;
            values[k]=frame.turns;
            values[k+1]=frame.crop.left;
            values[k+2]=frame.crop.top;
            values[k+3]=frame.crop.right;
            values[k+4]=frame.crop.bottom;
        }
        state.putIntArray("pages",keys);
        state.putFloatArray("frames",values);
        return state;
    }

    static PageEdits load(Bundle state) {
        if (state==null) return NONE;
        int[] keys=state.getIntArray("pages");
        float[] values=state.getFloatArray("frames");
        SparseArray<Frame> frames=new SparseArray<>();
        Frame common=Frame.ORIGINAL;
        for(int i=0;i<keys.length;i++) {
            int k=i*5;
            Frame frame=new Frame((int)values[k],new RectF(values[k+1],values[k+2],values[k+3],values[k+4]));
            if (i==0) common=frame; else frames.put(keys[i],frame);
        }
        return new PageEdits(common,frames);
    }

    /** One transformation shared by screen, PDF/JPEG, PostScript, raster bands and labels. */
    static final class Page {
        final int width, height;
        final boolean manualRotation;
        private final PdfRenderer.Page source;
        private final Matrix transform;

        Page(PdfRenderer.Page source, Frame frame, boolean rotatedPhoto) {
            this.source=source;
            manualRotation=rotatedPhoto || frame.turns!=0;
            if (!frame.edited()) {
                transform=null;
                width=source.getWidth();
                height=source.getHeight();
                return;
            }
            transform=new Matrix();
            transform.setRotate(frame.turns*90f);
            RectF page=new RectF(0,0,source.getWidth(),source.getHeight());
            transform.mapRect(page);
            RectF r=frame.crop;
            float w=page.width()*r.width(), h=page.height()*r.height();
            // Enlarge a small selection to fit the original sheet, without stretching it.
            float scale=1f/Math.max(r.width(),r.height());
            width=Math.max(1,Math.round(w*scale));
            height=Math.max(1,Math.round(h*scale));
            transform.postTranslate(-page.left-r.left*page.width(),-page.top-r.top*page.height());
            transform.postScale(width/w,height/h);
        }

        void render(Bitmap target, Rect clip, Matrix placement, int mode) {
            if (transform==null) {
                source.render(target,clip,placement,mode);
                return;
            }
            Matrix fit=placement==null ? new Matrix() : new Matrix(placement);
            if (placement==null) fit.setScale(target.getWidth()/(float)width,target.getHeight()/(float)height);
            // Intersect in device coordinates. Never draw the discarded edges into
            // white margins or into another band when rendering just part of a page.
            RectF box=new RectF(0,0,width,height);
            fit.mapRect(box);
            Rect visible=new Rect(Math.round(box.left),Math.round(box.top),Math.round(box.right),Math.round(box.bottom));
            if (!visible.intersect(0,0,target.getWidth(),target.getHeight())
                    || (clip!=null && !visible.intersect(clip))) return;
            fit.preConcat(transform);
            source.render(target,visible,fit,mode);
        }
    }

    Page bind(PdfRenderer.Page page) {
        int i=page.getIndex();
        return new Page(page,at(i),photoTurns!=null&&i<photoTurns.length&&photoTurns[i]!=0);
    }
}
