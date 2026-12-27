package cn.lanprint.assistant;

import android.Manifest;
import android.bluetooth.*;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class BluetoothLabels {
    static final int REQUEST=326;
    private static final UUID SPP=UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");

    static boolean permitted(Context c){
        return Build.VERSION.SDK_INT<31 ||
                c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;
    }
    static BluetoothAdapter adapter(Context c) throws IOException {
        if(!permitted(c)) throw new IOException("请允许“附近的设备”权限，再选择蓝牙打印机。");
        BluetoothManager manager=c.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
        if(adapter==null)throw new IOException("本机没有可用的蓝牙适配器。");
        if(!adapter.isEnabled())throw new IOException("请先在系统设置中打开蓝牙。");
        return adapter;
    }

    static DirectPrinter.Result print(Context context,File file,PhotoLayout photos,Printer printer,
            PrintOptions options,String pages,int copies,AtomicBoolean cancel,DirectPrinter.Progress progress,
            ThermalRaster test,PageEdits edits) throws Exception {
        if(!printer.thermal()||copies<1||copies>20)throw new IOException("请核对标签机与份数");
        if(test!=null&&(test.spec!=printer.label||copies!=1||file!=null))throw new IOException("请重新预览测试页");
        int[] selected=test==null?DirectPrinter.parsePages(pages,DirectPrinter.pageCount(file)):new int[]{0};
        BluetoothDevice device=adapter(context).getRemoteDevice(printer.host);
        if(device.getBondState()!=BluetoothDevice.BOND_BONDED)
            throw new IOException("设备尚未配对，请在系统蓝牙设置中重新配对。");
        if(device.getType()==BluetoothDevice.DEVICE_TYPE_LE)
            throw new IOException("此设备仅支持低功耗蓝牙，请选择经典蓝牙 SPP 设备。");
        boolean started=false;
        AtomicBoolean expired=new AtomicBoolean();
        ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
        try(BluetoothSocket socket=device.createRfcommSocketToServiceRecord(SPP)){
            Runnable close=()->{try{socket.close();}catch(IOException ignored){}};
            timer.scheduleWithFixedDelay(()->{if(cancel.get())close.run();},100,100,TimeUnit.MILLISECONDS);
            Runnable timeout=()->{expired.set(true);close.run();};
            progress.update("正在连接蓝牙标签机…");
            ScheduledFuture<?> deadline=timer.schedule(timeout,Math.max(12000,options.connectMs),TimeUnit.MILLISECONDS);
            socket.connect();
            deadline.cancel(false);
            OutputStream out=socket.getOutputStream();
            for(int i=0;i<selected.length;i++){
                final String prefix="第 "+(i+1)+"/"+selected.length+" 张 · ";
                DirectPrinter.Progress update=s->progress.update(prefix+s);
                update.update("准备排版");
                ThermalRaster raster=test!=null?test:ThermalRaster.render(file,selected[i],printer.label,photos,update,edits);
                update.update("开始发送");
                deadline=timer.schedule(timeout,options.sendSeconds,TimeUnit.SECONDS);
                started=true;
                raster.write(out,copies,update);
                deadline.cancel(false);
            }
            return new DirectPrinter.Result("submitted_unconfirmed","已发送 "+selected.length+" 页，每页 "+copies
                    +" 份 · "+printer.label.size()+"。请核对实际出纸。");
        }catch(Exception|OutOfMemoryError error){
            String reason=cancel.get()?"已停止发送":expired.get()?"蓝牙连接或发送超时":
                    error instanceof SecurityException?"请允许附近设备权限":"蓝牙连接或渲染失败，请检查配对、距离和 TSPL 模式";
            if(started)return new DirectPrinter.Result("result_unknown",reason+"。可能已打印部分标签，请核对出纸并重启打印机后再试，不会自动重打。");
            return new DirectPrinter.Result(cancel.get()?"canceled":"failed_before_submission",reason+"，未发送标签。");
        }finally{timer.shutdownNow();}
    }
}
