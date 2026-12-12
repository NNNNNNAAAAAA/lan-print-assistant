package cn.lanprint.assistant;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static cn.lanprint.assistant.MainActivity.*;

/** Foreground device list, saved destinations and preferences. Selection never starts a job. */
final class PrinterPanel implements PrinterSearch.Listener {
    private final MainActivity a;
    private final SharedPreferences prefs;
    private final PrinterSearch search;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String,Printer> saved = new LinkedHashMap<>();
    private TextView searchStatus, deviceName, deviceInfo;
    private AlertDialog devices;
    private LinearLayout results;
    private Printer selected;
    private boolean closed;
    private int manualRequest;
    private static final String[] MANUAL = {"自动识别 · IPP / IPPS","RAW · PostScript","RAW · PCL 5",
            "RAW · PCL 6 / XL","LPD · PostScript","LPD · PCL 5","LPD · PCL 6 / XL"};

    PrinterPanel(MainActivity activity, SharedPreferences prefs) {
        this.a = activity; this.prefs = prefs;
        search = new PrinterSearch(a,prefs,this);
        if (!prefs.contains("printers_v4")) {
            Printer hp = legacy();
            if (hp != null) {
                saved.put(hp.key(),hp);
                selected = hp;
            }
            try {
                JSONArray list = new JSONArray(prefs.getString("printer_profiles","[]"));
                for (int i=0; i<list.length(); i++) {
                    JSONObject item = list.getJSONObject(i);
                    Printer printer = Printer.hp(item.getString("host"),item.optInt("port",9100));
                    if (!saved.containsKey(printer.key())) saved.put(printer.key(),printer);
                }
            } catch (Exception ignored) { }
            persist();
        } else {
            try {
                JSONArray list = new JSONArray(prefs.getString("printers_v4","[]"));
                for (int i=0; i<list.length(); i++) {
                    try {
                        Printer p = Printer.load(list.getJSONObject(i));
                        saved.put(p.key(),p);
                    } catch (Exception ignored) { }
                }
            } catch (Exception ignored) { }
            selected = saved.get(prefs.getString("active_v4",""));
        }
    }

    private Printer legacy() {
        try { return Printer.hp(prefs.getString("direct_host",""),prefs.getInt("direct_port",9100)); }
        catch (RuntimeException invalid) { return null; }
    }

    private void persist() {
        JSONArray array = new JSONArray();
        try { for (Printer p : saved.values()) array.put(p.json()); }
        catch (Exception e) { a.toast("保存打印机失败"); return; }
        prefs.edit().remove("printer_profiles").putString("printers_v4",array.toString())
                .putString("active_v4",selected == null ? "" : selected.key()).apply();
    }

    Printer current() { return selected; }
    void start() { search.start(); }
    void stop() { search.pause(); }
    void close() { closed = true; search.close(); worker.shutdownNow(); }
    void detach() { searchStatus = null; deviceName = null; deviceInfo = null; }

    @Override public void networkChanged() {
        manualRequest++;
        a.invalidateNetwork();
    }

    @Override public void changed() {
        if (closed) return;
        if (searchStatus != null) searchStatus.setText(search.status());
        if (deviceName != null) {
            deviceName.setText(selected == null ? "选择打印机" : selected.model);
            deviceInfo.setText(selected == null ? "也可以在预览后使用系统打印" : selected.address() + "\n" + selected.summary());
        }
        if (devices != null && devices.isShowing()) updateList();
    }

    void card(LinearLayout card) {
        LinearLayout row = a.row();
        deviceName = a.text("",16,INK,true);
        row.addView(deviceName,new LinearLayout.LayoutParams(0,-2,1));
        Button button = a.button("管理打印机",false,v -> manage());
        button.setTextSize(13);
        row.addView(button);
        card.addView(row);
        deviceInfo = a.text("",13,MUTED,false);
        card.addView(deviceInfo);
        a.gap(card,5);
        searchStatus = a.text("",12,TEAL,false);
        card.addView(searchStatus);
        changed();
    }

    private void choose(Printer p) {
        if (!a.idle()) return;
        if (!p.usable()) { manual(p); return; }
        if (saved.size() >= 60 && !saved.containsKey(p.key())) { a.toast("最多保存 60 台，请先移除不用的打印机"); return; }
        saved.put(p.key(),p);
        selected = p;
        persist();
        if (devices != null) devices.dismiss();
        a.printerChanged("已选择 " + p.model);
    }

    private void remove(Printer p) {
        new AlertDialog.Builder(a).setTitle("移除常用打印机？").setMessage(p.model + "\n" + p.address()
                + "\n\n仅移除本机收藏。在线设备仍可被搜索到。")
                .setNegativeButton("取消",null).setPositiveButton("移除",(dialog,w) -> {
                    if (!a.idle()) return;
                    saved.remove(p.key());
                    if (selected == p) selected = null;
                    persist(); a.printerChanged("已移除常用打印机"); changed();
                }).show();
    }

    private LinearLayout box() {
        LinearLayout box = a.col(); box.setPadding(a.dp(20),a.dp(12),a.dp(20),a.dp(12)); return box;
    }

    private ScrollView scroll(LinearLayout content) {
        ScrollView scroll = new ScrollView(a); scroll.addView(content); return scroll;
    }

    void manage() {
        if (!a.idle()) return;
        results = box();
        devices = new AlertDialog.Builder(a).setTitle("管理打印机").setView(scroll(results))
                .setNeutralButton("重新搜索",null).setNegativeButton("关闭",null)
                .setPositiveButton("手动添加",null).create();
        devices.setOnShowListener(v -> {
            devices.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(b -> search.search());
            devices.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> manual(null));
            updateList();
            if (!search.scanning()) search.search();
        });
        devices.setOnDismissListener(d -> { devices = null; results = null; });
        devices.show();
    }

    private void updateList() {
        results.removeAllViews();
        results.addView(a.text(search.status(),14,TEAL,true));
        a.gap(results,6);
        for (Printer p : search.list()) deviceRow(p,false);
        if (search.list().isEmpty()) results.addView(a.text("有些设备没有广播服务。可手动输入 IP 地址，或在预览中选择系统打印。",13,MUTED,false));
        a.gap(results,18);
        results.addView(a.text("已保存 · " + saved.size(),14,TEAL,true));
        for (Printer p : saved.values()) deviceRow(p,true);
    }

    private void deviceRow(Printer p, boolean known) {
        LinearLayout row = a.row();
        a.gap(results,10);
        row.setPadding(a.dp(12),a.dp(9),a.dp(6),a.dp(9));
        boolean active = known && p == selected;
        row.setBackground(a.bg(active ? 0xffe6f4f3 : 0xfff4f7f8,12));
        LinearLayout info = a.col();
        info.addView(a.text((active ? "✓  " : "") + p.model,15,active ? TEAL : INK,true));
        a.gap(info,3);
        info.addView(a.text(p.address() + "\n" + p.summary(),12,MUTED,false));
        if (!p.note.isEmpty()) info.addView(a.text(p.note,12,0xff946018,false));
        info.setOnClickListener(v -> {
            if (p.usable()) choose(p);
            else if (!p.isIpp()) manual(p);
            else a.toast(p.note);
        });
        row.addView(info,new LinearLayout.LayoutParams(0,-2,1));
        if (known || p.usable() || !p.isIpp()) {
            Button action = a.button(known ? "移除" : p.usable() ? "选择" : "设置",false,
                    v -> { if (known) remove(p); else if (p.usable()) choose(p); else manual(p); });
            action.setMinimumWidth(0); action.setMinWidth(0); action.setTextSize(13);
            row.addView(action,new LinearLayout.LayoutParams(a.dp(62),a.dp(48)));
        }
        results.addView(row);
    }

    private void manual(Printer initial) {
        LinearLayout box = box();
        int defaultIndex = initial == null || initial.isIpp() ? 0 : Printer.LPD.equals(initial.protocol) ? 4 : 1;
        Spinner mode = a.spinner(MANUAL,defaultIndex);
        a.field(box,"连接方式",mode);
        EditText address = a.input("IP 或 ipp://主机:631/ipp/print",initial == null ? "" : initial.host,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        a.field(box,"打印机地址",address);
        LinearLayout raw = a.col();
        EditText label = a.input("可填品牌和型号",initial == null ? "" : initial.model,InputType.TYPE_CLASS_TEXT);
        EditText port = a.input("端口",initial == null ? "9100" : String.valueOf(initial.port),InputType.TYPE_CLASS_NUMBER);
        a.field(raw,"备注名称（可选）",label); a.field(raw,"端口",port);
        LinearLayout lpd = a.col();
        EditText queue = a.input("lp",defaultIndex == 4 ? initial.path : "lp",InputType.TYPE_CLASS_TEXT);
        a.field(lpd,"LPD 队列名",queue); raw.addView(lpd);
        raw.addView(a.text("请根据打印机说明选择语言。端口连通只能确认网络可达，语言选错可能打印乱码。",13,0xff946018,false));
        box.addView(raw);
        TextView hint = a.text("输入 IP 后查询常用 IPP 队列。加密连接请用证书对应的 ipps:// 主机名。",13,MUTED,false);
        box.addView(hint);
        TextView status = a.text("",13,TEAL,false); a.gap(box,6); box.addView(status);
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("手动添加打印机").setView(scroll(box))
                .setNegativeButton("取消",null).setPositiveButton("识别并保存",null).create();
        int[] last = {defaultIndex};
        mode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
            @Override public void onItemSelected(android.widget.AdapterView<?> parent,View v,int i,long id) {
                raw.setVisibility(i == 0 ? View.GONE : View.VISIBLE);
                hint.setVisibility(i == 0 ? View.VISIBLE : View.GONE);
                lpd.setVisibility(i >= 4 ? View.VISIBLE : View.GONE);
                if ((i>=4) != (last[0]>=4)) port.setText(i>=4 ? "515" : "9100");
                last[0] = i;
                if (dialog.isShowing()) dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(i==0 ? "识别并保存" : "测试并保存");
            }
        });
        raw.setVisibility(defaultIndex==0 ? View.GONE : View.VISIBLE);
        dialog.setOnDismissListener(d -> manualRequest++);
        dialog.setOnShowListener(d -> {
            Button confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            confirm.setOnClickListener(v -> {
                if (!a.idle()) return;
                int index = mode.getSelectedItemPosition();
                String h = address.getText().toString().trim();
                String title = label.getText().toString().trim();
                try {
                    Printer p;
                    if (index == 0) p = Printer.parseIpp(h);
                    else {
                        boolean isLpd = index >= 4;
                        int number = Integer.parseInt(port.getText().toString().trim());
                        p = new Printer(isLpd ? Printer.LPD : Printer.RAW,h,number,
                                isLpd ? queue.getText().toString().trim() : "",title,"",
                                Printer.RAW_FORMATS[(index-1)%3],null,"");
                    }
                    int serial = ++manualRequest;
                    confirm.setEnabled(false); status.setText("正在检测，不发送文档…");
                    String requestedPort=port.getText().toString().trim(), requestedQueue=queue.getText().toString().trim();
                    PrintOptions options = new PrintOptions(prefs);
                    worker.execute(() -> {
                        try {
                            Printer identified = test(p,options,index == 0 && !h.contains("/"));
                            if (!identified.usable()) throw new Exception(identified.model + " · " + identified.note);
                            a.ui(() -> {
                                if (!dialog.isShowing()) return;
                                confirm.setEnabled(true);
                                if (serial != manualRequest) { status.setText("网络已变化，请重新检测"); return; }
                                if (index != mode.getSelectedItemPosition() || !h.equals(address.getText().toString().trim())
                                        || !requestedPort.equals(port.getText().toString().trim())
                                        || !requestedQueue.equals(queue.getText().toString().trim())
                                        || !title.equals(label.getText().toString().trim())) {
                                    status.setText("设置已变化，请重新检测"); return;
                                }
                                dialog.dismiss(); choose(identified);
                            });
                        } catch (Exception e) {
                            a.ui(() -> {
                                confirm.setEnabled(true);
                                status.setText("未能添加 · " + a.error(e));
                            });
                        }
                    });
                } catch (Exception e) { status.setText("请核对地址、端口和队列名"); }
            });
        });
        dialog.show();
    }

    private static Printer test(Printer p,PrintOptions options,boolean tryPaths) throws Exception {
        if (!p.isIpp()) {
            try (Socket socket = new Socket()) { socket.connect(new InetSocketAddress(p.host,p.port),options.connectMs); }
            return p;
        }
        try { return IppClient.identify(p,options); }
        catch (Exception error) {
            if (tryPaths && error.getMessage() != null && (error.getMessage().contains("404") || error.getMessage().contains("队列"))) {
                for (String path : new String[]{"/ipp/printer","/ipp","/"}) {
                    try { return IppClient.identify(new Printer(p.protocol,p.host,p.port,path,p.model,"","",null,""),options); }
                    catch (Exception ignored) { }
                }
            }
            throw error;
        }
    }

    void legacyDialog() {
        LinearLayout box = box();
        Printer hp = legacy();
        EditText address = a.input("IP 或主机名",hp == null ? "" : hp.host,InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText port = a.input("9100",hp == null ? "9100" : String.valueOf(hp.port),InputType.TYPE_CLASS_NUMBER);
        a.field(box,"打印机 IP 或主机名",address);
        a.field(box,"RAW 打印端口",port);
        TextView hint = a.text("专用于 HP 1320N。此处同时配置其他应用调用本助手打印服务时的目标。",13,MUTED,false);
        box.addView(hint);
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("HP 1320N 专用连接")
                .setView(scroll(box)).setNegativeButton("取消",null).setPositiveButton("保存并测试连接",null).create();
        dialog.setOnDismissListener(d -> manualRequest++);
        dialog.setOnShowListener(d -> {
            Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            ok.setOnClickListener(v -> {
                if (!a.idle()) return;
                try {
                    Printer p = Printer.hp(address.getText().toString().trim(),Integer.parseInt(port.getText().toString().trim()));
                    int serial = ++manualRequest;
                    ok.setEnabled(false);
                    hint.setText("正在测试端口，不发送文档…");
                    worker.execute(() -> {
                        try {
                            test(p,new PrintOptions(prefs),false);
                            a.ui(() -> {
                                ok.setEnabled(true);
                                if (serial != manualRequest) { hint.setText("网络已变化，请重新测试"); return; }
                                if (!dialog.isShowing() || !a.idle()) return;
                                if (!p.host.equals(address.getText().toString().trim())
                                        || !String.valueOf(p.port).equals(port.getText().toString().trim())) {
                                    hint.setText("地址已变化，请重新测试"); return;
                                }
                                prefs.edit().putString("direct_host",p.host).putInt("direct_port",p.port).apply();
                                dialog.dismiss();
                                choose(p);
                                a.toast("端口可达，未发送任务。请核对设备型号。");
                            });
                        } catch (Exception e) { a.ui(() -> { ok.setEnabled(true); hint.setText("连接失败 · " + a.error(e)); }); }
                    });
                } catch (Exception e) { hint.setText("请核对 IP 地址和端口"); }
            });
        });
        dialog.show();
    }

    private CheckBox option(LinearLayout box,String title,String key,boolean fallback) {
        CheckBox b = new CheckBox(a);
        b.setText(title); b.setTextSize(15); b.setTextColor(INK);
        b.setMinHeight(a.dp(46)); b.setChecked(prefs.getBoolean(key,fallback)); box.addView(b);
        return b;
    }

    void advanced() {
        LinearLayout box = box();
        Spinner paper = a.spinner(Printer.PAPERS,prefs.getInt("default_paper",prefs.getInt("paper",0)));
        a.field(box,"默认纸张",paper);
        CheckBox lit = option(box,"打印时保持屏幕亮起","stay_lit",true);
        CheckBox dialog = option(box,"显示打印结果对话框","result_dialog",true);
        CheckBox bands = option(box,"光栅打印使用更小的分块","small_bands",false);
        box.addView(a.text("默认按 192 行渲染。内存紧张时可改用 32 行，处理时间可能更长。",12,MUTED,false));
        a.gap(box,16);
        box.addView(a.text("超时设置 · 秒",16,INK,true)); a.gap(box,10);
        EditText[] fields = new EditText[PrintOptions.KEYS.length];
        for (int i=0; i<fields.length; i++) {
            fields[i] = a.input("",String.valueOf(PrintOptions.get(prefs,i)),InputType.TYPE_CLASS_NUMBER);
            a.field(box,PrintOptions.LABELS[i] + "  " + PrintOptions.MIN[i] + "–" + PrintOptions.MAX[i] + " 秒",fields[i]);
        }
        AlertDialog d = new AlertDialog.Builder(a).setTitle("打印偏好与超时").setView(scroll(box))
                .setNegativeButton("取消",null).setNeutralButton("恢复默认",null).setPositiveButton("保存",null).create();
        d.setOnShowListener(ignored -> {
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                lit.setChecked(true); dialog.setChecked(true); bands.setChecked(false); paper.setSelection(0);
                for (int i=0; i<fields.length; i++) fields[i].setText(String.valueOf(PrintOptions.DEFAULTS[i]));
            });
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                SharedPreferences.Editor change = prefs.edit();
                for (int i=0; i<fields.length; i++) {
                    int value = 0;
                    try { value = Integer.parseInt(fields[i].getText().toString()); } catch (Exception ignoredNumber) { }
                    if (value < PrintOptions.MIN[i] || value > PrintOptions.MAX[i]) {
                        fields[i].requestFocus(); fields[i].setError("请按上方的范围填写秒数"); return;
                    }
                    change.putInt(PrintOptions.KEYS[i],value);
                }
                change.putInt("default_paper",paper.getSelectedItemPosition()).putInt("paper",paper.getSelectedItemPosition())
                        .putBoolean("stay_lit",lit.isChecked()).putBoolean("result_dialog",dialog.isChecked())
                        .putBoolean("small_bands",bands.isChecked()).apply();
                d.dismiss(); a.printerChanged("已保存打印偏好");
            });
        });
        d.show();
    }
}
