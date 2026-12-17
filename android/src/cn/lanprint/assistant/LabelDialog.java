package cn.lanprint.assistant;

import android.Manifest;
import android.app.AlertDialog;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.provider.Settings;
import android.text.InputType;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import static cn.lanprint.assistant.MainActivity.*;

final class LabelDialog {
    private final MainActivity a;
    private final Consumer<Printer> save;
    private final Function<String,Printer> lookup;

    LabelDialog(MainActivity a,Function<String,Printer> lookup,Consumer<Printer> save){
        this.a=a;this.lookup=lookup;this.save=save;
    }

    private LinearLayout box(){
        LinearLayout l=a.col();
        l.setPadding(a.dp(20),a.dp(12),a.dp(20),a.dp(8));
        return l;
    }
    private ScrollView scroll(LinearLayout contents){
        ScrollView scroll=new ScrollView(a);scroll.addView(contents);return scroll;
    }
    private void settings(){
        try{a.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));}
        catch(Exception e){a.toast("请在手机设置中打开蓝牙并配对打印机");}
    }
    void paired(){
        if(!a.idle())return;
        if(!BluetoothLabels.permitted(a)){
            a.requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},BluetoothLabels.REQUEST);
            return;
        }
        LinearLayout l=box();
        AlertDialog d=new AlertDialog.Builder(a).setTitle("已配对的蓝牙设备").setView(scroll(l))
                .setNegativeButton("取消",null).setNeutralButton("蓝牙设置",(dialog,i)->settings()).create();
        l.addView(a.text("仅支持经典蓝牙 SPP。请先在系统配对，再回到这里选择设备。XP-P326B 请切换到标签模式。",13,MUTED,false));
        try{
            List<BluetoothDevice> devices=new ArrayList<>(BluetoothLabels.adapter(a).getBondedDevices());
            devices.removeIf(b->b.getType()==BluetoothDevice.DEVICE_TYPE_LE);
            devices.sort(Comparator.comparingInt(b->detect(b.getName())<0?1:0));
            if(devices.isEmpty())l.addView(a.text("还没有已配对的经典蓝牙设备。",14,TEAL,true));
            for(BluetoothDevice device:devices){
                String name=Printer.label(device.getName(),"未命名设备"), address=device.getAddress();
                a.gap(l,10);
                l.addView(a.button(name+"\n"+address,false,v->{
                    d.dismiss();
                    Printer existing=lookup.apply(address);
                    int suggested=detect(name);
                    if(existing!=null) suggested=existing.label.large()?0:1;
                    String[] models=LabelSpec.MODELS;
                    new AlertDialog.Builder(a).setTitle("请核对标签机型号")
                            .setSingleChoiceItems(models,suggested,(dialog,i)->{
                                dialog.dismiss();
                                edit(new Printer(address,existing!=null&&models[i].equals(existing.model)
                                        ?existing.label:LabelSpec.defaults(models[i])));
                            }).setNegativeButton("取消",null).show();
                }));
            }
        }catch(Exception e){l.addView(a.text(a.error(e),14,INK,false));}
        d.show();
    }

    static int detect(String name){
        if(name==null)return -1;
        String s=name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]","");
        return s.contains("420B")?0:s.contains("326B")?1:-1;
    }

    private EditText number(LinearLayout box,String title,int amount){
        EditText field=a.input("毫米",LabelSpec.mm(amount),InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setContentDescription(title);
        a.field(box,title,field);
        return field;
    }
    private int read(EditText e){return LabelSpec.parse(e.getText().toString());}

    void edit(Printer p){
        if(!a.idle())return;
        LabelSpec s=p.label;
        LinearLayout l=box();
        l.addView(a.text(p.address()+" · 203 dpi · TSPL",12,TEAL,true));
        a.gap(l,6);
        l.addView(a.text(s.limits()+"高度不含间隙，可填一位小数。左右滑动可选常用尺寸。",13,MUTED,false));
        a.gap(l,10);
        LinearLayout presets=a.row();
        HorizontalScrollView bar=new HorizontalScrollView(a);
        bar.addView(presets);l.addView(bar);
        a.gap(l,10);
        LinearLayout dims=a.row(),left=a.col(),right=a.col();
        dims.addView(left,new LinearLayout.LayoutParams(0,-2,1));
        dims.addView(right,new LinearLayout.LayoutParams(0,-2,1));
        l.addView(dims);
        EditText width=number(left,"纸宽 (mm)",s.width),height=number(right,"纸高 (mm)",s.height);
        for(int[] pair:new int[][]{{100,150},{100,100},{80,50},{70,50},{60,40},{50,30},{40,30},{30,20}}){
            if(pair[0]*10>s.maxWidth())continue;
            presets.addView(a.button(pair[0]+"×"+pair[1],false,v->{
                width.setText(""+pair[0]);height.setText(""+pair[1]);
            }));
            presets.addView(new android.view.View(a),new LinearLayout.LayoutParams(a.dp(6),1));
        }
        EditText gap=number(l,"标签间隙 (mm) · 连续纸填 0",s.gap);
        EditText margin=number(l,"可印区内边距 (mm)",s.margin);
        Spinner rotation=a.spinner(LabelSpec.TURNS,s.turn);
        a.field(l,"内容方向",rotation);
        Spinner layout=a.spinner(new String[]{"完整居中","铺满裁切 · 边缘可能丢失"},s.fill?1:0);
        a.field(l,"等比缩放",layout);
        l.addView(a.text("每页一张，黑白单面。按设备记住设置，保存后请重新核对预览。",13,MUTED,false));
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle(s.model+" · 标签尺寸").setView(scroll(l))
                .setNegativeButton("取消",null).setPositiveButton("保存并选择",null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{
            try{
                LabelSpec settings=new LabelSpec(p.model,read(width),read(height),read(gap),read(margin),
                        rotation.getSelectedItemPosition(),layout.getSelectedItemPosition()==1);
                save.accept(new Printer(p.host,settings));
                dialog.dismiss();
            }catch(IllegalArgumentException ex){a.toast(ex.getMessage());}
        }));
        dialog.show();
    }
}
