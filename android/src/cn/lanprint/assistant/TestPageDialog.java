package cn.lanprint.assistant;

import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import static cn.lanprint.assistant.MainActivity.*;

/** One isolated test job. The document preview, range and copy count remain untouched. */
final class TestPageDialog {
    interface Submit {void send(String paper,boolean color,ThermalRaster label);}
    private final MainActivity a;
    private final Printer printer;
    private final Executor worker;
    private final AlertDialog dialog;
    private final ImageView image;
    private final TextView hint;
    private final List<String> papers=new ArrayList<>();
    private final Spinner sizes;
    private final CheckBox color;
    private ThermalRaster label;
    private int revision;
    private String readyPaper;
    private boolean readyColor;

    TestPageDialog(MainActivity a,Printer p,String preferred,boolean useColor,Executor worker,Submit submit){
        this.a=a;this.printer=p;this.worker=worker;
        boolean thermal=p!=null&&p.thermal();
        LinearLayout body=a.col();
        body.setPadding(a.dp(20),a.dp(8),a.dp(20),a.dp(4));
        ScrollView scroll=new ScrollView(a);
        scroll.addView(body);
        body.addView(a.text(p==null?"Android 系统打印":p.model+" · "+p.protocolName(),15,INK,true));
        if(p!=null)body.addView(a.text(p.address(),12,MUTED,false));
        if(thermal){
            LabelSpec s=p.label;
            a.gap(body,6);
            body.addView(a.text(s.size()+" · "+(s.gap==0?"连续纸":"间隙 "+LabelSpec.mm(s.gap)+" mm")
                    +" · 边距 "+LabelSpec.mm(s.margin)+" mm",14,TEAL,true));
            sizes=null;
        }else{
            for(int i=0;i<Printer.PAPERS.length;i++)if(p==null||p.paper(i))papers.add(Printer.PAPERS[i]);
            if(papers.isEmpty()||p!=null&&(!p.usable()||!p.side(0))){
                throw new IllegalArgumentException("该设备未提供可用的单面纸型，请在设置中用系统打印测试。");
            }
            String[] options=new String[papers.size()];
            for(int i=0;i<options.length;i++)options[i]=TestPage.title(papers.get(i));
            sizes=a.spinner(options,Math.max(0,papers.indexOf(preferred)));
            sizes.setContentDescription("测试纸张");
            body.addView(sizes,new LinearLayout.LayoutParams(-1,a.dp(50)));
        }
        color=new CheckBox(a);
        if(p==null||p.color()){
            color.setText("彩色测试");
            color.setChecked(useColor);
            body.addView(color);
        }
        a.gap(body,8);
        image=new ImageView(a);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(0xffe6ecec);
        image.setContentDescription("测试页预览");
        int dpHeight=Math.min(300,Math.max(158,a.getResources().getConfiguration().screenHeightDp/3));
        body.addView(image,new LinearLayout.LayoutParams(-1,a.dp(dpHeight)));
        a.gap(body,8);
        hint=a.text("",13,MUTED,false);
        body.addView(hint);
        String note=thermal?"按装纸方向打印 1 张。检查边框、中心十字和走纸，短刻度间隔 1 mm。":
                p==null?"在系统中确认纸张、设备和份数。更换纸型后测试页会重新排版。":
                "单面 1 份。请核对纸张与设备，检查边框、刻度和色块。";
        if(thermal&&Math.min(p.label.printDots(),p.label.rows())-2*LabelSpec.dots(p.label.margin)<32)
            note="按装纸方向打印 1 张。可印区较小，仅显示边框和中心十字。";
        if(p!=null&&p.isIpp()&&p.values("media-supported").isEmpty())
            note+=" 设备未公布纸型，请将打印机默认纸张设为所选尺寸。";
        body.addView(a.text(note,13,MUTED,false));
        dialog=new AlertDialog.Builder(a).setTitle("测试页预览").setView(scroll)
                .setNegativeButton("取消",null).setPositiveButton(p==null?"打开系统打印":"确认打印 1 张",null).create();
        dialog.setOnDismissListener(d->{revision++;image.setImageDrawable(null);label=null;});
        dialog.show();
        Button confirm=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        confirm.setOnClickListener(v->{
            if(!confirm.isEnabled()||!paper().equals(readyPaper)||readyColor!=color.isChecked()||!a.idle())return;
            confirm.setEnabled(false);
            ThermalRaster snapshot=label;
            dialog.dismiss();
            submit.send(readyPaper,readyColor,snapshot);
        });
        if(sizes!=null)sizes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onNothingSelected(AdapterView<?> v){}
            public void onItemSelected(AdapterView<?> v,View row,int pos,long id){refresh();}
        });
        color.setOnCheckedChangeListener((b,on)->refresh());
        refresh();
    }
    private String paper(){return sizes==null?printer.label.size():papers.get(sizes.getSelectedItemPosition());}

    private void refresh(){
        if(!dialog.isShowing())return;
        int id=++revision;
        boolean rgb=color.isChecked();
        String paper=paper();
        Button confirm=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        confirm.setEnabled(false);
        image.setImageDrawable(null);
        hint.setText("正在生成测试页…");
        worker.execute(()->{
            try{
                ThermalRaster raster=printer!=null&&printer.thermal()?ThermalRaster.testPage(printer.label):null;
                Bitmap bitmap=raster==null?TestPage.preview(paper,rgb):raster.preview();
                a.ui(()->{
                    if(id!=revision||!dialog.isShowing()){bitmap.recycle();return;}
                    label=raster;
                    readyPaper=paper;
                    readyColor=rgb;
                    image.setImageBitmap(bitmap);
                    hint.setText(raster==null?TestPage.title(paper)+(rgb?" · 彩色":" · 黑白"):
                            "可印宽度 "+LabelSpec.mm(Math.min(raster.spec.width,raster.spec.maxPrint()))+" mm · 黑白");
                    confirm.setEnabled(true);
                });
            }catch(RuntimeException|OutOfMemoryError ex){
                a.ui(()->{if(id==revision)hint.setText("生成测试页失败，请关闭后重试。");});
            }
        });
    }
}
