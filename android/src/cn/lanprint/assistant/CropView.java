package cn.lanprint.assistant;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;

/** Crop the visible page, not the pixels of the preview. Pinching never changes the selection. */
final class CropView extends View {
    private static final int LEFT=1, RIGHT=2, TOP=4, BOTTOM=8, MOVE=16;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF photo=new RectF(), box=new RectF(), crop=new RectF(), initial=new RectF(), local=new RectF();
    private final float dp;
    private final Runnable changed;
    private Bitmap bitmap;
    private int mode,turns;
    private float startX,startY,zoom=1,span;

    CropView(Context context,Runnable changed) {
        super(context);
        this.changed=changed;
        dp=getResources().getDisplayMetrics().density;
        setBackgroundColor(0xff16292c);
        setClickable(true);
        setFocusable(true);
    }

    void replace(Bitmap bitmap,PageEdits.Frame edit) {
        if(this.bitmap!=null) this.bitmap.recycle();
        this.bitmap=bitmap;
        reset(edit);
    }

    PageEdits.Frame current() { return new PageEdits.Frame(turns,crop); }

    void reset(PageEdits.Frame edit) {
        turns=edit.turns;
        crop.set(edit.bounds());
        fit();
        describe();
    }

    private void describe() {
        setContentDescription("裁切选区，旋转 "+turns*90+" 度，保留宽度 "+Math.round(crop.width()*100)
                +"%，高度 "+Math.round(crop.height()*100)+"%");
        changed.run();
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) { fit(); }

    private void fit() {
        mode=0;
        zoom=1;
        span=0;
        photo.setEmpty();
        if(bitmap!=null){
            int w=turns%2==0?bitmap.getWidth():bitmap.getHeight();
            int h=turns%2==0?bitmap.getHeight():bitmap.getWidth();
            // Keep the handles clear of Android's back gesture strip at either side.
            float s=Math.min((getWidth()-72*dp)/w,(getHeight()-40*dp)/h);
            if(s>0) photo.set((getWidth()-w*s)/2,(getHeight()-h*s)/2,(getWidth()+w*s)/2,(getHeight()+h*s)/2);
        }
        invalidate();
    }

    private void positionBox() {
        box.set(photo.left+crop.left*photo.width(),photo.top+crop.top*photo.height(),
                photo.left+crop.right*photo.width(),photo.top+crop.bottom*photo.height());
    }

    @Override protected void onDraw(Canvas canvas) {
        if(bitmap==null||photo.isEmpty())return;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawRect(photo,paint);
        canvas.save();
        canvas.translate(photo.centerX(),photo.centerY());
        canvas.rotate(turns*90f);
        float w=(turns%2==0?photo.width():photo.height())/2;
        float h=(turns%2==0?photo.height():photo.width())/2;
        local.set(-w,-h,w,h);
        canvas.drawBitmap(bitmap,null,local,paint);
        canvas.restore();
        positionBox();
        canvas.save();
        canvas.clipRect(photo);
        canvas.clipOutRect(box);
        canvas.drawColor(0x9e071719);
        canvas.restore();
        paint.setStyle(Paint.Style.STROKE);
        for(int layer=0;layer<2;layer++){
            paint.setColor(layer==0?0x46000000:0x9effffff);
            paint.setStrokeWidth(dp*(layer==0?1.4f:.6f));
            for(int i=1;i<=2;i++){
                float x=box.left+box.width()*i/3, y=box.top+box.height()*i/3;
                canvas.drawLine(x,box.top,x,box.bottom,paint);
                canvas.drawLine(box.left,y,box.right,y,paint);
            }
            paint.setStrokeWidth(dp*(layer==0?3.5f:2));
            paint.setColor(layer==0?0xff063d41:0xff7cfff0);
            canvas.drawRect(box,paint);
        }
        paint.setStyle(Paint.Style.FILL);
        for(int i=0;i<4;i++){
            float x=i%2==0?box.left:box.right,y=i<2?box.top:box.bottom;
            paint.setColor(Color.WHITE);
            canvas.drawCircle(x,y,8*dp,paint);
            paint.setColor(MainActivity.TEAL);
            canvas.drawCircle(x,y,5.5f*dp,paint);
        }
    }

    private int hit(float x,float y) {
        positionBox();
        float reach=24*dp;
        if(x<box.left-reach||x>box.right+reach||y<box.top-reach||y>box.bottom+reach)return 0;
        float dx=Math.min(reach,box.width()/3),dy=Math.min(reach,box.height()/3);
        int h=x<=box.left+dx?LEFT:x>=box.right-dx?RIGHT:0;
        int v=y<=box.top+dy?TOP:y>=box.bottom-dy?BOTTOM:0;
        return h+v==0?MOVE:(h|v);
    }

    private static float clamp(float value,float min,float max) {
        return Math.max(min,Math.min(value,max));
    }

    private void drag(float x,float y) {
        float dx=(x-startX)/photo.width(),dy=(y-startY)/photo.height();
        if(mode==MOVE) {
            float left=clamp(initial.left+dx,0,1-initial.width());
            float top=clamp(initial.top+dy,0,1-initial.height());
            crop.set(left,top,Math.min(1,left+initial.width()),Math.min(1,top+initial.height()));
        } else {
            float w=Math.min(initial.width(),Math.max(.01f,32*dp/photo.width()));
            float h=Math.min(initial.height(),Math.max(.01f,32*dp/photo.height()));
            if((mode&LEFT)!=0) crop.left=clamp(initial.left+dx,0,initial.right-w);
            if((mode&RIGHT)!=0) crop.right=clamp(initial.right+dx,Math.min(initial.right,initial.left+w),1);
            if((mode&TOP)!=0) crop.top=clamp(initial.top+dy,0,initial.bottom-h);
            if((mode&BOTTOM)!=0) crop.bottom=clamp(initial.bottom+dy,Math.min(initial.bottom,initial.top+h),1);
        }
        invalidate();
    }

    private float bound(float value,float size,float screen,float margin) {
        return size<=screen-2*margin?(screen-size)/2:clamp(value,screen-margin-size,margin);
    }

    private void pinch(MotionEvent e) {
        float x=(e.getX(0)+e.getX(1))/2,y=(e.getY(0)+e.getY(1))/2;
        float distance=(float)Math.max(1,Math.hypot(e.getX(0)-e.getX(1),e.getY(0)-e.getY(1)));
        if(span>0){
            float next=clamp(zoom*distance/span,1,6),ratio=next/zoom;
            float w=photo.width()*ratio,h=photo.height()*ratio;
            float left=x-(startX-photo.left)*ratio,top=y-(startY-photo.top)*ratio;
            photo.set(0,0,w,h);
            photo.offsetTo(bound(left,w,getWidth(),36*dp),bound(top,h,getHeight(),20*dp));
            zoom=next;
            invalidate();
        }
        startX=x;
        startY=y;
        span=distance;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if(bitmap==null||photo.isEmpty())return false;
        float x=event.getX(),y=event.getY();
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                startX=x;startY=y;initial.set(crop);mode=hit(x,y);
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                mode=0;span=0;
                if(event.getPointerCount()==2)pinch(event);
                break;
            case MotionEvent.ACTION_MOVE:
                if(event.getPointerCount()==2)pinch(event);
                else if(mode!=0)drag(x,y);
                break;
            case MotionEvent.ACTION_POINTER_UP:
                span=0;
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                if(mode!=0) {
                    if(event.getActionMasked()==MotionEvent.ACTION_CANCEL) {crop.set(initial);invalidate();}
                    else if(Math.abs(x-startX)+Math.abs(y-startY)<dp)performClick();
                    else drag(x,y);
                }
                mode=0;span=0;
                describe();
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
        return true;
    }

    @Override public boolean performClick() { super.performClick();return true; }
}
