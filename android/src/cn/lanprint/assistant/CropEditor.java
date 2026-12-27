package cn.lanprint.assistant;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.view.*;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;
import static cn.lanprint.assistant.MainActivity.*;

/** One editor for original photos and for already typeset pages. Only Apply commits a draft. */
final class CropEditor {
    interface Source { Bitmap load(int index) throws Exception; }

    private final MainActivity host;
    private final ExecutorService worker;
    private final Source source;
    private final PhotoLayout photos;
    private final PageEdits edits;
    private final CropView view;
    private final Dialog dialog;
    private final TextView label,help;
    private final CheckBox all;
    private final Button prev,next,apply,left,right,reset;
    private final int count;
    private int index,request;
    private boolean ready;

    CropEditor(MainActivity host, ExecutorService worker, Source source, int index, int count,
               PageEdits edits, PhotoLayout layout, BiConsumer<PhotoLayout,PageEdits> commit) {
        this.host=host;
        this.worker=worker;
        this.source=source;
        this.index=index;
        this.count=count;
        this.edits=edits;
        photos=layout==null?null:PhotoLayout.load(layout.save());
        LinearLayout root=host.col();
        dialog=host.pageDialog(root);
        LinearLayout bar=host.row();
        bar.setPadding(host.dp(4),host.dp(6),host.dp(12),host.dp(6));
        bar.addView(host.iconButton("取消编辑",R.drawable.ic_close,v->dialog.dismiss()),square());
        label=host.text("",17,INK,true);
        bar.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        apply=host.button("应用并预览",true,null);
        apply.setTextSize(14);
        bar.addView(apply);
        root.addView(bar);
        view=new CropView(host,this::update);
        root.addView(view,new LinearLayout.LayoutParams(-1,0,1));
        help=host.text("",13,MUTED,false);
        help.setGravity(Gravity.CENTER);
        help.setPadding(host.dp(12),host.dp(8),host.dp(12),host.dp(4));
        root.addView(help,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout controls=host.row();
        controls.setPadding(host.dp(10),host.dp(4),host.dp(10),host.dp(8));
        left=host.iconText("左转",R.drawable.ic_left,false,v->view.reset(view.current().turn(false)));
        right=host.iconText("右转",R.drawable.ic_right,false,v->view.reset(view.current().turn(true)));
        reset=host.iconText("还原",R.drawable.ic_reset,false,v->view.reset(PageEdits.Frame.ORIGINAL));
        add(controls,left);add(controls,right);add(controls,reset);
        root.addView(controls);

        all=host.check("应用到全部 "+count+" 页");
        if(photos==null && count>1) {
            all.setOnCheckedChangeListener((b,checked)->update());
            LinearLayout.LayoutParams position=new LinearLayout.LayoutParams(-2,-2);
            position.gravity=Gravity.CENTER_HORIZONTAL;
            position.bottomMargin=host.dp(8);
            root.addView(all,position);
        }
        prev=host.button("上张",false,v->step(-1));
        next=host.button("下张",false,v->step(1));
        if(photos!=null) {
            LinearLayout options=host.row();
            options.setPadding(host.dp(12),0,host.dp(12),host.dp(10));
            Spinner grid=host.spinner(new String[]{"每页 1 张","每页 2 张","每页 4 张","每页 6 张","每页 9 张"},photos.layout);
            if(count>1) {
                LinearLayout sequence=host.row();
                sequence.setPadding(host.dp(10),0,host.dp(10),host.dp(6));
                add(sequence,prev);
                sequence.addView(grid,new LinearLayout.LayoutParams(0,host.dp(48),1.6f));
                add(sequence,next);
                root.addView(sequence);
            }
            options.addView(host.text("图片适配",14,INK,true),new LinearLayout.LayoutParams(0,-2,1));
            Spinner fill=host.spinner(new String[]{"完整显示","裁剪铺满"},photos.fill?1:0);
            options.addView(fill,new LinearLayout.LayoutParams(0,host.dp(48),1.6f));
            root.addView(options);
            apply.setOnClickListener(v->{
                if(!ready)return;
                storePhoto();
                photos.layout=grid.getSelectedItemPosition();
                photos.fill=fill.getSelectedItemPosition()==1;
                dialog.dismiss();
                if(!photos.sameLayout(layout))commit.accept(photos,PageEdits.NONE);
            });
        } else {
            apply.setOnClickListener(v->{
                if(!ready)return;
                PageEdits result=edits.with(index,view.current(),all.isChecked());
                dialog.dismiss();
                commit.accept(null,result);
            });
        }
        host.showPageDialog(dialog,()->{request++;ready=false;view.replace(null,PageEdits.Frame.ORIGINAL);});
        load();
    }

    private LinearLayout.LayoutParams square(){return new LinearLayout.LayoutParams(host.dp(48),host.dp(48));}
    private void add(LinearLayout row,View item) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
        p.setMargins(host.dp(3),0,host.dp(3),0);
        row.addView(item,p);
    }

    private void storePhoto() {
        PageEdits.Frame current=view.current();
        photos.crops.set(index,current.bounds());
        photos.turns[index]=current.turns;
    }

    private void step(int delta) {
        if(!ready || index+delta<0 || index+delta>=count)return;
        storePhoto();
        index+=delta;
        load();
    }

    private void update() {
        PageEdits.Frame edit=view.current();
        label.setText((photos==null?"第 "+(index+1)+" 页":"照片 "+(index+1)+" / "+count)+"  ·  "+edit.turns*90+"°");
        help.setText(!ready?"正在载入原稿…" : all.isChecked()?"同一选区和角度将覆盖其他页面的编辑"
                :"拖动边角裁切，框内移动，双指缩放");
        prev.setEnabled(ready&&index>0);
        next.setEnabled(ready&&index+1<count);
        left.setEnabled(ready);
        right.setEnabled(ready);
        reset.setEnabled(ready&&edit.edited());
        boolean changed=!edit.same(edits.at(index));
        if(!changed&&all.isChecked()){
            for(int i=0;i<count;i++)if(!edit.same(edits.at(i))){changed=true;break;}
        }
        apply.setEnabled(ready&&(photos!=null||changed));
        apply.setAlpha(apply.isEnabled()?1f:.52f);
    }

    private void load() {
        int version=++request, selected=index;
        ready=false;
        PageEdits.Frame original=photos==null?edits.at(selected):
                new PageEdits.Frame(photos.turns[selected],photos.crops.get(selected));
        view.replace(null,original);
        worker.execute(()->{
            try {
                Bitmap b=source.load(selected);
                host.runOnUiThread(()->{
                    if(!dialog.isShowing() || request!=version || host.isDestroyed())b.recycle();
                    else {ready=true;view.replace(b,original);}
                });
            }catch(Exception|OutOfMemoryError error) {
                host.ui(()->{
                    if(request==version)help.setText("无法载入原稿，请返回后重试");
                });
            }
        });
    }
}
