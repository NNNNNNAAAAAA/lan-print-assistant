package cn.lanprint.assistant;

import android.app.Dialog;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.ExecutorService;

/** Edits are staged until the user applies them. Decodes one small preview at a time. */
final class PhotoEditor {
    private final MainActivity host;
    private final PhotoLayout draft;
    private final ExecutorService worker;
    private final CropView view;
    private final TextView label;
    private int index,request;
    private final Dialog dialog;
    private final Button prev,next,apply;

    PhotoEditor(MainActivity host, PhotoLayout current, ExecutorService worker, java.util.function.Consumer<PhotoLayout> result) {
        this.host=host;
        this.worker=worker;
        draft=PhotoLayout.load(current.save());
        dialog=new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root=host.col();
        root.setBackgroundColor(MainActivity.BG);
        int pad=host.dp(14);
        root.setPadding(pad,pad,pad,pad);
        LinearLayout bar=host.row();
        label=host.text("",16,MainActivity.INK,true);
        bar.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(host.button("取消",false,v->dialog.dismiss()));
        root.addView(bar);
        root.addView(host.text("拖动四角裁剪，拖动框内移动。每张照片可单独调整。",12,MainActivity.MUTED,false));
        host.gap(root,8);
        view=new CropView();
        root.addView(view,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout controls=host.row();
        prev=host.button("上张",false,v->{index--;refresh();});
        next=host.button("下张",false,v->{index++;refresh();});
        if(draft.files.size()>1) add(controls,prev);
        add(controls,host.button("旋转",false,v->{draft.rotate(index);refresh();}));
        add(controls,host.button("还原",false,v->{draft.crops.get(index).set(0,0,1,1);draft.turns[index]=0;refresh();}));
        if(draft.files.size()>1) add(controls,next);
        root.addView(controls);
        LinearLayout options=host.row();
        Spinner grid=host.spinner(new String[]{"每页 1 张","每页 2 张","每页 4 张","每页 6 张","每页 9 张"},draft.layout);
        if(draft.files.size()>1) add(options,grid);
        Spinner fill=host.spinner(new String[]{"完整显示","裁剪铺满"},draft.fill?1:0);
        add(options,fill);
        root.addView(options);
        root.addView(host.text("更改将应用到打印预览。铺满会裁去边缘，保留纸张安全边距。",12,MainActivity.MUTED,false));
        host.gap(root,8);
        apply=host.button("应用并预览",true,v->{
            draft.layout=grid.getSelectedItemPosition();
            draft.fill=fill.getSelectedItemPosition()==1;
            dialog.dismiss();
            result.accept(draft);
        });
        root.addView(apply,new LinearLayout.LayoutParams(-1,host.dp(48)));
        dialog.setContentView(root);
        dialog.setOnDismissListener(d->{request++;view.replace(null);});
        dialog.show();
        if(dialog.getWindow()!=null) dialog.getWindow().setLayout(-1,-1);
        refresh();
    }
    private void add(LinearLayout row, View item) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,host.dp(48),1);
        p.setMargins(host.dp(2),host.dp(4),host.dp(2),0);
        row.addView(item,p);
    }
    private void refresh() {
        int version=++request, selected=index;
        prev.setEnabled(index>0);
        next.setEnabled(index+1<draft.files.size());
        label.setText("照片 "+(index+1)+" / "+draft.files.size()+"  ·  "+(draft.turns[index]*90)+"°");
        apply.setEnabled(false);
        view.replace(null);
        PhotoLayout snapshot=PhotoLayout.load(draft.save());
        worker.execute(()->{
            try {
                Bitmap b=snapshot.decode(selected,1_200_000);
                host.runOnUiThread(()->{
                    if(!dialog.isShowing() || request!=version || host.isDestroyed()) b.recycle();
                    else {view.replace(b);apply.setEnabled(true);}
                });
            } catch(Exception | OutOfMemoryError ex) {
                host.ui(()->{if(request==version)label.setText("无法解码第 "+(selected+1)+" 张照片");});
            }
        });
    }

    private final class CropView extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final RectF photo=new RectF(), box=new RectF(), initial=new RectF();
        private Bitmap bitmap;
        private int mode;
        private float startX,startY;
        CropView(){super(host);setContentDescription("照片裁剪区");}
        void replace(Bitmap b) { if(bitmap!=null) bitmap.recycle(); bitmap=b;photo.setEmpty();invalidate(); }
        @Override protected void onDraw(Canvas c) {
            c.drawColor(0xff14282f);
            if(bitmap==null)return;
            int pad=host.dp(12);
            float scale=Math.min((getWidth()-2f*pad)/bitmap.getWidth(),(getHeight()-2f*pad)/bitmap.getHeight());
            if(scale<=0)return;
            float dx=(getWidth()-bitmap.getWidth()*scale)/2,dy=(getHeight()-bitmap.getHeight()*scale)/2;
            photo.set(dx,dy,getWidth()-dx,getHeight()-dy);
            RectF r=draft.crops.get(index);
            box.set(dx+r.left*photo.width(),dy+r.top*photo.height(),dx+r.right*photo.width(),dy+r.bottom*photo.height());
            paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);
            c.drawBitmap(bitmap,null,photo,paint);
            c.save();c.clipOutRect(box);c.drawColor(0x87000000);c.restore();
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(host.dp(2));
            c.drawRect(box,paint);
            paint.setStyle(Paint.Style.FILL);
            for(float x:new float[]{box.left,box.right}) for(float y:new float[]{box.top,box.bottom})
                c.drawCircle(x,y,host.dp(6),paint);
        }
        private float clamp(float x,float min,float max){return Math.max(min,Math.min(x,max));}
        @Override public boolean onTouchEvent(MotionEvent event) {
            if(bitmap==null||photo.isEmpty())return false;
            RectF r=draft.crops.get(index);
            float x=event.getX(), y=event.getY();
            switch(event.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    startX=x;startY=y;initial.set(r);
                    float radius=host.dp(30);
                    boolean left=x<box.centerX(), top=y<box.centerY();
                    if(Math.abs(x-(left?box.left:box.right))<radius && Math.abs(y-(top?box.top:box.bottom))<radius)
                        mode=(left?1:2)|(top?4:8);
                    else if(box.contains(x,y)) mode=0;
                    else return false;
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_MOVE:
                    float dx=(x-startX)/photo.width(),dy=(y-startY)/photo.height();
                    if(mode==0) {
                        r.set(initial);
                        r.offset(clamp(dx,-r.left,1-r.right),clamp(dy,-r.top,1-r.bottom));
                    } else {
                        if((mode&1)!=0)r.left=clamp(initial.left+dx,0,r.right-.08f);
                        if((mode&2)!=0)r.right=clamp(initial.right+dx,r.left+.08f,1);
                        if((mode&4)!=0)r.top=clamp(initial.top+dy,0,r.bottom-.08f);
                        if((mode&8)!=0)r.bottom=clamp(initial.bottom+dy,r.top+.08f,1);
                    }
                    invalidate();return true;
                case MotionEvent.ACTION_CANCEL:r.set(initial);invalidate();return true;
                default:return true;
            }
        }
    }
}
