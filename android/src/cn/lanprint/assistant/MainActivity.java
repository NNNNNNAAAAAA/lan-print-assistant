package cn.lanprint.assistant;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.MimeTypeMap;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local document preview and direct printing; document content stays on this device. */
public class MainActivity extends Activity {
    static final int TEAL=0xff006d6b, INK=0xff142e31, MUTED=0xff506568, BG=0xfff3f8f7, PICK=10;
    private static final int TONAL=0xffdcefeb;
    private static final long LIMIT=100L*1024*1024;
    private static volatile String runningId="";
    private static final AtomicBoolean cancelDirect=new AtomicBoolean(false);
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private AppUpdates updates;
    private boolean updatePending;

    void updateHint(boolean pending) {
        updatePending = pending;
        if(nav!=null && nav.getChildCount()==3) ((Button)nav.getChildAt(2)).setText(pending?"设置 · 新版":"设置");
    }

    boolean canInstallUpdate() {
        if(!idle()) return false;
        if(LanPrintService.hasActiveJob()) {toast("请在系统打印任务完成后再安装更新");return false;}
        return true;
    }
    private LinearLayout content,nav;
    private ScrollView scroll;
    private TextView banner,pageLabel,title,versionLabel,editSummary;
    private Button replaceFile,editButton;
    private ImageButton more,previous,next,zoomButton;
    private PageEdits edits=PageEdits.NONE;
    private Dialog activePageDialog;
    private ProgressBar progress;
    private ImageView preview;
    private CheckBox reviewCheck;
    private Button printButton,systemButton;
    private PrinterPanel printers;
    private volatile long networkVersion;
    private boolean directPossible;
    private LabelSpec previewLabel;

    @Override public void onRequestPermissionsResult(int code,String[] names,int[] results){
        super.onRequestPermissionsResult(code,names,results);
        if(code!=BluetoothLabels.REQUEST||destroyed)return;
        if(BluetoothLabels.permitted(this))printers.labels.paired();
        else toast("连接蓝牙打印机需要附近设备权限。可在应用权限设置中开启，局域网打印不受影响。");
    }
    private Spinner colorField;
    private EditText pagesField,copiesField;
    private Spinner paperField,duplexField;
    private File source,pdf;
    private PhotoLayout photos;
    private String name="";
    private int pageCount,page,tab;
    private volatile boolean destroyed;
    private boolean office,reviewed,busy,previewReady,rendering;
    private long documentVersion,renderVersion;
    private String status="本机排版预览 · 手机直连打印机";
    private int statusTab;

    @Override public void onCreate(Bundle b){
        super.onCreate(b); prefs=getSharedPreferences("lan_print",MODE_PRIVATE);
        printers=new PrinterPanel(this,prefs);
        updates=new AppUpdates(this);
        recoverJobs();
        if(b!=null){
            name=b.getString("name","");source=existing(b.getString("source",""));pdf=existing(b.getString("pdf",""));
            if(source!=null && b.containsKey("photos"))photos=PhotoLayout.load(b.getBundle("photos"));
            if(pdf!=null)edits=PageEdits.load(b.getBundle("edits"));
            office=b.getBoolean("office");reviewed=false;page=b.getInt("page");pageCount=b.getInt("count");tab=b.getInt("tab");
            if(pdf==null){page=0;pageCount=0;}else page=Math.max(0,Math.min(page,Math.max(0,pageCount-1)));
        }
        build();
        final Intent initial=getIntent();
        if(b==null && incoming(initial)){
            // Launching a shared document does not need the home illustration, scanner
            // card and printer controls that are about to be replaced by its preview.
            title.setText("局域网打印助手");
            replaceFile.setVisibility(View.GONE);
            more.setVisibility(View.GONE);
            message("正在打开文件…");
            scroll.post(()->{
                if(destroyed||isFinishing()||initial!=getIntent())return;
                receive(initial);
                if(!busy)showTab(0);
            });
        }else{
            if(pdf!=null)status=printHint();
            showTab(tab);
        }
    }
    private File existing(String p){return !p.isEmpty()&&new File(p).isFile()?new File(p):null;}
    @Override protected void onStart(){super.onStart();printers.start();}
    @Override protected void onStop(){printers.stop();super.onStop();}
    @Override protected void onResume(){super.onResume();updates.resume();if(prefs!=null&&tab==1)showTab(1);}
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);receive(i);}
    @Override protected void onSaveInstanceState(Bundle b){
        saveParams();b.putString("name",name);if(source!=null)b.putString("source",source.getAbsolutePath());if(pdf!=null)b.putString("pdf",pdf.getAbsolutePath());
        b.putBoolean("office",office);
        if(photos!=null)b.putBundle("photos",photos.save());
        if(pdf!=null)b.putBundle("edits",edits.save());
        b.putInt("page",page);b.putInt("count",pageCount);b.putInt("tab",tab);super.onSaveInstanceState(b);
    }
    @Override protected void onDestroy(){
        destroyed=true;
        if(activePageDialog!=null)activePageDialog.dismiss();
        printers.close();updates.close();worker.shutdown();super.onDestroy();
    }

    Dialog pageDialog(LinearLayout root){
        Dialog d=new Dialog(this,android.R.style.Theme_Material_Light_NoActionBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                    i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i;
        });
        d.setContentView(root);
        Window w=d.getWindow();
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        return d;
    }

    void showPageDialog(Dialog d,Runnable closed){
        activePageDialog=d;
        d.setOnDismissListener(ignored->{
            if(activePageDialog==d)activePageDialog=null;
            closed.run();
        });
        d.show();
        d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);
    }
    int dp(float n){return(int)(getResources().getDisplayMetrics().density*n+.5f);}
    LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(1);return l;}
    LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    GradientDrawable bg(int c,int r){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(r));return d;}
    TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setLineSpacing(dp(3),1);if(bold)t.setTypeface(Typeface.DEFAULT,1);return t;}
    void gap(LinearLayout l,int n){l.addView(new View(this),new LinearLayout.LayoutParams(1,dp(n)));}
    private RippleDrawable surface(int fill,int radius){
        return new RippleDrawable(ColorStateList.valueOf(0x29006d6b),bg(fill,radius),bg(Color.WHITE,radius));
    }
    Button button(String s,boolean primary,View.OnClickListener action){
        Button b=new Button(this);
        b.setText(s);b.setTextSize(15);b.setAllCaps(false);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        int ink=primary?Color.WHITE:TEAL;
        b.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{primary?0xc0ffffff:0xff829996,ink}));
        b.setBackground(surface(primary?TEAL:TONAL,24));b.setStateListAnimator(null);
        b.setPadding(dp(14),dp(9),dp(14),dp(9));b.setMinHeight(dp(48));b.setMinWidth(0);b.setMinimumWidth(0);
        b.setOnClickListener(action);return b;
    }
    private Drawable glyph(int image,int color,int size){
        Drawable d=getDrawable(image).mutate();d.setTint(color);d.setBounds(0,0,dp(size),dp(size));return d;
    }
    Button iconText(String s,int image,boolean primary,View.OnClickListener action){
        Button b=button(s,primary,action);
        b.setTextSize(14);b.setCompoundDrawablePadding(dp(5));
        b.setCompoundDrawablesRelative(glyph(image,primary?Color.WHITE:TEAL,20),null,null,null);
        b.setPadding(dp(10),dp(8),dp(10),dp(8));return b;
    }
    ImageButton iconButton(String description,int image,View.OnClickListener action){
        ImageButton b=new ImageButton(this);
        b.setImageDrawable(glyph(image,TEAL,23));b.setContentDescription(description);
        b.setBackground(surface(Color.TRANSPARENT,24));b.setPadding(dp(8),dp(8),dp(8),dp(8));
        b.setOnClickListener(action);return b;
    }
    CheckBox check(String label){
        CheckBox b=new CheckBox(this);
        b.setText(label);b.setTextSize(14);b.setTextColor(INK);b.setMinHeight(dp(48));
        b.setButtonTintList(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{0xffa4b7b4,TEAL}));
        return b;
    }
    private void full(LinearLayout l,String s,boolean primary,View.OnClickListener action){l.addView(button(s,primary,action),new LinearLayout.LayoutParams(-1,dp(50)));}
    private LinearLayout card(String title){LinearLayout l=col();l.setPadding(dp(18),dp(18),dp(18),dp(18));l.setBackground(bg(Color.WHITE,18));LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(14);content.addView(l,p);if(!title.isEmpty()){l.addView(text(title,17,INK,true));gap(l,12);}return l;}
    EditText input(String hint,String value,int type){EditText e=new EditText(this);e.setText(value);e.setHint(hint);e.setTextSize(15);e.setTextColor(INK);e.setInputType(type);e.setSingleLine(true);e.setSelectAllOnFocus(true);return e;}
    Spinner spinner(String[] list,int selected){Spinner s=new Spinner(this);ArrayAdapter<String>a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,list);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);s.setSelection(Math.max(0,Math.min(selected,list.length-1)));return s;}
    void field(LinearLayout l,String title,View v){l.addView(text(title,13,MUTED,false));l.addView(v,new LinearLayout.LayoutParams(-1,dp(50)));gap(l,8);}
    private void build(){
        LinearLayout shell=col();shell.setBackgroundColor(BG);
        shell.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        LinearLayout head=row();head.setPadding(dp(20),dp(10),dp(10),dp(3));head.setMinimumHeight(dp(58));
        title=text("",21,INK,true);title.setMaxLines(1);title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        head.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        versionLabel=text("本机版 "+updates.version,12,TEAL,true);
        versionLabel.setBackground(bg(TONAL,18));versionLabel.setPadding(dp(11),dp(6),dp(11),dp(6));
        LinearLayout.LayoutParams vp=new LinearLayout.LayoutParams(-2,-2);vp.rightMargin=dp(8);
        head.addView(versionLabel,vp);
        replaceFile=button("更换文件",false,v->choose());replaceFile.setTextSize(14);
        head.addView(replaceFile);
        more=iconButton("文件选项",R.drawable.ic_more,this::fileMenu);
        head.addView(more,new LinearLayout.LayoutParams(dp(42),dp(48)));
        shell.addView(head);
        banner=text(status,13,MUTED,false);
        banner.setPadding(dp(20),0,dp(16),dp(6));shell.addView(banner);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setIndeterminate(true);progress.setVisibility(View.GONE);shell.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        scroll=new ScrollView(this);scroll.setFillViewport(true);content=col();content.setPadding(dp(16),dp(6),dp(16),dp(16));scroll.addView(content);shell.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        nav=row();nav.setBackgroundColor(Color.WHITE);nav.setPadding(dp(10),dp(5),dp(10),dp(5));shell.addView(nav,new LinearLayout.LayoutParams(-1,-2));setContentView(shell);shell.requestApplyInsets();
    }
    private void showTab(int n){
        saveParams();tab=n;printers.detach();systemButton=null;colorField=null;directPossible=false;content.removeAllViews();nav.removeAllViews();pagesField=null;copiesField=null;paperField=null;duplexField=null;preview=null;pageLabel=null;reviewCheck=null;printButton=null;
        renderVersion++;rendering=false;previewReady=false;
        previous=next=zoomButton=null;editButton=null;editSummary=null;
        boolean document=n==0&&pdf!=null;
        title.setText(document?name:n==0?"局域网打印助手":n==1?"打印任务":"设置");
        title.setTextSize(document?18:22);
        title.setCompoundDrawablesRelative(document?glyph(R.drawable.ic_file,TEAL,22):null,null,null,null);
        title.setCompoundDrawablePadding(dp(7));
        title.setOnClickListener(document?v->toast(name):null);
        versionLabel.setVisibility(document?View.GONE:View.VISIBLE);
        replaceFile.setVisibility(document?View.VISIBLE:View.GONE);more.setVisibility(replaceFile.getVisibility());
        banner.setVisibility(n==0||n==statusTab||busy?View.VISIBLE:View.GONE);
        banner.setText(!busy&&n==0&&statusTab!=0?printHint():status);
        String[] labels={"打印","任务",updatePending?"设置 · 新版":"设置"};
        int[] icons={R.drawable.ic_print,R.drawable.ic_jobs,R.drawable.ic_settings};
        for(int i=0;i<3;i++){
            final int target=i;
            Button item=button(labels[i],false,v->{if(tab!=target)showTab(target);else scroll.smoothScrollTo(0,0);});
            item.setTextSize(12);item.setTextColor(i==n?TEAL:MUTED);
            item.setBackground(surface(i==n?TONAL:Color.TRANSPARENT,26));
            item.setSelected(i==n);item.setPadding(dp(4),dp(6),dp(4),dp(6));
            item.setCompoundDrawablesRelative(null,glyph(icons[i],i==n?TEAL:MUTED,22),null,null);
            item.setCompoundDrawablePadding(dp(2));
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.setMargins(dp(5),0,dp(5),0);nav.addView(item,p);
        }
        if(n==0)printPage();else if(n==1)jobsPage();else settingsPage();
        scroll.scrollTo(0,0);
    }
    private int selectedIndex(Spinner spinner,String[] values){
        return Math.max(0,Arrays.asList(values).indexOf(String.valueOf(spinner.getSelectedItem())));
    }
    private void saveParams(){
        if(prefs==null||pagesField==null)return;
        SharedPreferences.Editor change=prefs.edit().putString("pages",pagesField.getText().toString())
                .putString("copies",copiesField.getText().toString());
        if(pdf!=null&&previewLabel==null)change
                .putInt("paper",selectedIndex(paperField,Printer.PAPERS)).putInt("duplex",selectedIndex(duplexField,Printer.SIDE_LABELS))
                .putBoolean("use_color",colorField!=null&&colorField.getSelectedItemPosition()==1);
        change.apply();
    }
    void invalidateNetwork(){
        networkVersion++;
        if(reviewed && runningId.isEmpty())message("网络已变化，请重新核对打印机地址和预览。");
        reviewed=false;
        if(reviewCheck!=null)reviewCheck.setChecked(false);
        syncPreviewControls();
    }
    void printerChanged(String note){
        reviewed=false;
        if(reviewCheck!=null)reviewCheck.setChecked(false);
        message(note);showTab(tab);
    }
    private Spinner choices(String[] all, List<String> options, int index){
        String preferred=all[Math.max(0,Math.min(index,all.length-1))];
        if(options.isEmpty())options.add(all[0]);
        return spinner(options.toArray(new String[0]),Math.max(0,options.indexOf(preferred)));
    }
    private String printHint(){
        return pdf==null?"本机排版预览 · 手机直连打印机":"本机预览已生成，共 "+pageCount+" 页。请检查排版。";
    }
    private void message(String m){
        statusTab=tab;status=m;
        if(banner!=null){banner.setText(m);banner.setVisibility(View.VISIBLE);}
    }
    private void busy(boolean b,String m){busy=b;progress.setVisibility(b?View.VISIBLE:View.GONE);if(m!=null)message(m);syncPreviewControls();}
    void ui(Runnable r){if(!destroyed)runOnUiThread(()->{if(!destroyed)r.run();});}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    String error(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
    private void fail(String title,Exception e){
        busy(false,title+"："+error(e));
        if(nav.getChildCount()==0)showTab(0);
        new AlertDialog.Builder(this).setTitle(title).setMessage(error(e)).setPositiveButton("知道了",null).show();
    }
    boolean idle(){if(busy||!runningId.isEmpty()){toast("正在处理，请稍候");return false;}return true;}

    private void fileMenu(View anchor){
        if(!idle())return;
        PopupMenu menu=new PopupMenu(this,anchor);
        if(pageCount>1)menu.getMenu().add("跳转页码").setOnMenuItemClickListener(i->{jumpPage();return true;});
        menu.getMenu().add("全屏放大").setOnMenuItemClickListener(i->{fullscreen();return true;});
        menu.getMenu().add("重新生成预览").setOnMenuItemClickListener(i->{
            if(edits.any())new AlertDialog.Builder(this).setTitle("重新生成预览？")
                    .setMessage("重新排版可能会改变分页，本次整页裁切和旋转将清除。")
                    .setNegativeButton("取消",null).setPositiveButton("重新生成",(d,w)->prepare()).show();
            else prepare();
            return true;
        });
        menu.getMenu().add("打印测试页").setOnMenuItemClickListener(i->{testPage(false);return true;});
        menu.show();
    }

    private LinearLayout compactCard(int padding){
        LinearLayout l=card("");
        l.setPadding(dp(padding),dp(10),dp(padding),dp(10));
        ((LinearLayout.LayoutParams)l.getLayoutParams()).bottomMargin=dp(10);
        return l;
    }

    private void initialPage(){
        LinearLayout pick=card("");
        pick.setBackground(bg(0xffe1f3ef,24));
        pick.setGravity(Gravity.CENTER_HORIZONTAL);
        if(source==null){
            ImageView image=new ImageView(this);
            image.setImageResource(R.drawable.print_welcome);
            pick.addView(image,new LinearLayout.LayoutParams(dp(188),dp(108)));
            gap(pick,12);
            TextView headline=text("打印文档和照片",20,INK,true);
            headline.setGravity(Gravity.CENTER);pick.addView(headline);
            gap(pick,6);
            TextView subtitle=text("从微信分享，或在手机上选择文件",13,MUTED,false);
            subtitle.setGravity(Gravity.CENTER);pick.addView(subtitle);
            gap(pick,16);
            Button open=iconText("选择手机文件",R.drawable.ic_add,true,v->choose());
            open.setTextSize(16);open.setCompoundDrawablePadding(dp(9));
            open.setPadding(dp(24),dp(10),dp(24),dp(10));
            pick.addView(open,new LinearLayout.LayoutParams(-2,-2));
            gap(pick,14);
            TextView formats=text("PDF、Office、Markdown、表格等\n支持多选照片，最多 12 张",12,MUTED,false);
            formats.setGravity(Gravity.CENTER);pick.addView(formats);
        }else{
            pick.addView(text(name,16,INK,true));gap(pick,12);
            full(pick,"生成本地预览",true,v->prepare());gap(pick,8);
            full(pick,"更换文件",false,v->choose());
        }
        printers.card(card(""));
        TextView help=text("搜不到设备时，可以手动添加打印机，或在预览后选择系统打印。蓝牙标签机请先在系统中配对。",13,MUTED,false);
        help.setPadding(dp(6),0,dp(6),dp(10));
        content.addView(help);
    }

    private void printPage(){
        Printer target=printers.current();
        previewLabel=target==null?null:target.label;
        if(pdf==null){
            if(busy&&source!=null&&runningId.isEmpty()){
                TextView pending=text(name,16,INK,true);
                pending.setPadding(dp(6),dp(10),dp(6),dp(10));
                content.addView(pending);
            }else initialPage();
            return;
        }

        LinearLayout paper=compactCard(10);
        preview=new ImageView(this);preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackground(bg(0xffe6eeed,15));preview.setClipToOutline(true);
        preview.setPadding(dp(8),dp(10),dp(8),dp(10));
        preview.setContentDescription("打印预览，点按全屏放大");preview.setOnClickListener(v->fullscreen());
        int height=Math.max(194,Math.min(390,(int)(getResources().getConfiguration().screenHeightDp*.35f)));
        paper.addView(preview,new LinearLayout.LayoutParams(-1,dp(height)));
        gap(paper,6);

        LinearLayout tools=row();
        previous=iconButton("上一页",R.drawable.ic_prev,v->turn(-1));
        next=iconButton("下一页",R.drawable.ic_next,v->turn(1));
        pageLabel=text((page+1)+" / "+pageCount,14,INK,true);
        pageLabel.setGravity(Gravity.CENTER);pageLabel.setMinHeight(dp(48));
        pageLabel.setSingleLine(true);
        pageLabel.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        pageLabel.setOnClickListener(v->jumpPage());pageLabel.setContentDescription("跳转页码");
        int size=getResources().getConfiguration().screenWidthDp>=360?44:38;
        if(pageCount>1)tools.addView(previous,new LinearLayout.LayoutParams(dp(size),dp(48)));
        tools.addView(pageLabel,new LinearLayout.LayoutParams(0,-2,1));
        if(pageCount>1)tools.addView(next,new LinearLayout.LayoutParams(dp(size),dp(48)));
        editButton=iconText("裁切与旋转",R.drawable.ic_crop,false,v->editPage());
        if(pageCount>1 && (getResources().getConfiguration().screenWidthDp<350
                ||getResources().getConfiguration().fontScale>1.15f||pageCount>=100)){
            editButton.setCompoundDrawablesRelative(null,null,null,null);
            editButton.setTextSize(13);editButton.setPadding(dp(8),dp(8),dp(8),dp(8));
        }
        LinearLayout.LayoutParams cropSize=new LinearLayout.LayoutParams(-2,-2);
        cropSize.leftMargin=dp(4);cropSize.rightMargin=dp(2);
        tools.addView(editButton,cropSize);
        zoomButton=iconButton("全屏放大",R.drawable.ic_full,v->fullscreen());
        tools.addView(zoomButton,new LinearLayout.LayoutParams(dp(size),dp(48)));
        paper.addView(tools);
        if(photos!=null && photos.files.size()>1){
            gap(paper,6);
            full(paper,"逐张编辑与拼版  ·  每页 "+PhotoLayout.COUNTS[photos.layout]+" 张",false,v->editPhotos());
        }
        String ext=Formats.ext(name);
        if(office||Formats.table(ext)||Formats.markdown(ext)||Arrays.asList("dxf","tif","tiff","gif","webp","avif").contains(ext)){
            TextView hint=text(Formats.hint(ext,office),12,MUTED,false);
            hint.setPadding(dp(6),dp(6),dp(6),0);paper.addView(hint);
        }
        editSummary=text("",13,TEAL,true);
        editSummary.setPadding(dp(6),dp(4),dp(6),0);paper.addView(editSummary);
        reviewCheck=check(ext.equals("dxf")?"已核对图纸，了解打印比例不准确":"已检查预览，确认排版和打印范围");
        reviewCheck.setTextSize(13);reviewCheck.setChecked(reviewed);reviewCheck.setEnabled(false);
        reviewCheck.setOnCheckedChangeListener((b,value)->{reviewed=value&&previewReady&&!rendering;syncPreviewControls();});
        paper.addView(reviewCheck);

        LinearLayout settings=compactCard(14);
        LinearLayout device=row();
        TextView model=text(target==null?"选择打印机":target.model,16,INK,true);
        model.setMaxLines(2);model.setEllipsize(android.text.TextUtils.TruncateAt.END);
        model.setCompoundDrawablesRelative(glyph(R.drawable.ic_print,TEAL,21),null,null,null);
        model.setCompoundDrawablePadding(dp(7));
        device.addView(model,new LinearLayout.LayoutParams(0,-2,1));
        Button manage=button("管理打印机",false,v->printers.manage());
        manage.setTextSize(13);manage.setBackground(surface(Color.TRANSPARENT,22));
        manage.setPadding(dp(8),dp(6),dp(6),dp(6));device.addView(manage);
        settings.addView(device);
        if(previewLabel!=null) {
            full(settings,"自定义标签尺寸",false,v->printers.labels.edit(target));
            gap(settings,6);
            settings.addView(text(previewLabel.summary()+" · 蓝牙黑白预览",13,MUTED,false));
            gap(settings,6);
        }

        pagesField=input("全部，或 1,3-5",prefs.getString("pages",""),InputType.TYPE_CLASS_TEXT);
        copiesField=input("1–20",prefs.getString("copies","1"),InputType.TYPE_CLASS_NUMBER);
        List<String> papers=new ArrayList<>(),sides=new ArrayList<>();
        for(int i=0;i<Printer.PAPERS.length;i++) if(target==null||target.paper(i)) papers.add(Printer.PAPERS[i]);
        for(int i=0;i<Printer.SIDES.length;i++) if(target==null||target.side(i)) sides.add(Printer.SIDE_LABELS[i]);
        directPossible=target!=null&&target.usable()&&!papers.isEmpty()&&!sides.isEmpty();
        paperField=choices(Printer.PAPERS,papers,prefs.getInt("paper",0));
        duplexField=choices(Printer.SIDE_LABELS,sides,prefs.getInt("duplex",0));
        boolean supportsColor=target!=null&&target.color();
        colorField=spinner(supportsColor?new String[]{"黑白","彩色"}:new String[]{"黑白"},prefs.getBoolean("use_color",false)?1:0);
        Button summary=button("",false,null);
        summary.setTextSize(13);summary.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        summary.setCompoundDrawablePadding(dp(6));
        summary.setPadding(dp(11),dp(8),dp(11),dp(8));
        summary.setCompoundDrawablesRelative(glyph(R.drawable.ic_settings,TEAL,19),null,glyph(R.drawable.ic_next,TEAL,18),null);
        summary.setContentDescription("打印设置");
        summary.setBackground(surface(0xffeff5f4,14));
        settings.addView(summary,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout details=col();details.setVisibility(View.GONE);
        gap(details,12);
        LinearLayout numbers=row(),ranges=col(),copies=col();
        field(ranges,"页码（留空打印全部）",pagesField);
        numbers.addView(ranges,new LinearLayout.LayoutParams(0,-2,1.8f));
        if(directPossible){
            field(copies,"份数",copiesField);
            LinearLayout.LayoutParams countParams=new LinearLayout.LayoutParams(0,-2,1);
            countParams.leftMargin=dp(10);numbers.addView(copies,countParams);
        }
        details.addView(numbers);
        if(directPossible&&previewLabel==null){
            LinearLayout media=row(),paperRow=col(),colorRow=col();
            field(paperRow,"纸张",paperField);field(colorRow,"颜色",colorField);
            media.addView(paperRow,new LinearLayout.LayoutParams(0,-2,1));
            media.addView(colorRow,new LinearLayout.LayoutParams(0,-2,1));
            details.addView(media);
            field(details,"单双面",duplexField);
            if(target.isIpp()&&target.values("media-supported").isEmpty())
                details.addView(text("设备没有公布纸张清单，IPP 将使用打印机默认纸张。",12,MUTED,false));
        }
        settings.addView(details);
        summary.setOnClickListener(v->{
            boolean expand=details.getVisibility()!=View.VISIBLE;
            details.setVisibility(expand?View.VISIBLE:View.GONE);
            if(expand){
                summary.setText("收起打印设置");
                scroll.post(()->scroll.smoothScrollTo(0,settings.getTop()-dp(6)));
            }else{
                getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(v.getWindowToken(),0);
                details.clearFocus();summary.setText(optionSummary());
            }
        });
        summary.setText(optionSummary());

        gap(settings,10);
        LinearLayout actions=row();
        if(directPossible){
            printButton=button("确认并打印",true,v->confirmPrint());
            actions.addView(printButton,new LinearLayout.LayoutParams(0,-2,1));
        }else if(target!=null){
            settings.addView(text("这台设备的设置暂不支持直连，请选择系统打印。",13,MUTED,false));
        }
        if(previewLabel==null){
            systemButton=button("使用系统打印",!directPossible,v->systemPrint());
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);
            if(directPossible)params.leftMargin=dp(8);
            actions.addView(systemButton,params);
        }
        settings.addView(actions);
        TextView note=text(previewLabel!=null?"每页一张标签，发送后请核对实际走纸。"
                :"系统打印仅接收选定页，份数和单双面在系统中设置。",12,MUTED,false);
        note.setPadding(dp(4),0,dp(4),dp(4));details.addView(note);
        // Give the preview the space left by the actual labels, font size and
        // printer controls. Keep the minimum usable size on shorter screens.
        final ImageView sheet=preview;
        settings.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->sheet.post(()->{
            if(preview!=sheet||details.getVisibility()==View.VISIBLE||sheet.getHeight()==0)return;
            int free=scroll.getHeight()-settings.getBottom()-dp(6);
            int fit=Math.max(dp(194),Math.min(dp(height),sheet.getHeight()+free));
            ViewGroup.LayoutParams lp=sheet.getLayoutParams();
            if(lp.height!=fit){lp.height=fit;sheet.setLayoutParams(lp);}
        }));
        render();
    }

    private String optionSummary(){
        String pages=pagesField.getText().toString().trim();
        if(pages.isEmpty()||pages.equalsIgnoreCase("all"))pages="全部";else pages="第 "+pages+" 页";
        if(!directPossible)return pages+"  ·  设置页码";
        String copies=copiesField.getText().toString().trim();
        String brief=pages+" · "+(copies.isEmpty()?"—":copies)+" 份";
        int side=selectedIndex(duplexField,Printer.SIDE_LABELS);
        String sides=side==0?"单面":side==1?"长边双面":"短边双面";
        return previewLabel!=null?brief:brief+" · "+paperField.getSelectedItem()+" · "+sides+" · "+colorField.getSelectedItem();
    }
    private void choose(){
        if(!idle()) return;
        // File providers often report Markdown, DXF and logs as application/octet-stream.
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        startActivityForResult(i,PICK);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==PICK && result==RESULT_OK && data!=null) importSelection(data,false);
    }
    private static boolean incoming(Intent i){
        return i!=null&&(Intent.ACTION_SEND.equals(i.getAction()) || Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())
                || Intent.ACTION_VIEW.equals(i.getAction()));
    }
    private void receive(Intent i){if(incoming(i))importSelection(i,true);}
    private void importSelection(Intent intent,boolean shared){
        if(!idle())return;
        ArrayList<Uri> uris=new ArrayList<>();
        String action=intent.getAction();
        try {
            if(Intent.ACTION_SEND_MULTIPLE.equals(action)){
                ArrayList<Uri> list=intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if(list!=null)uris.addAll(list);
            } else if(Intent.ACTION_SEND.equals(action)){
                Uri file=intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if(file!=null)uris.add(file);
            }
            android.content.ClipData clip=intent.getClipData();
            if(uris.isEmpty() && clip!=null && (!shared||!Intent.ACTION_VIEW.equals(action))){
                for(int j=0;j<clip.getItemCount();j++){
                    Uri u=clip.getItemAt(j).getUri();
                    if(u!=null)uris.add(u);
                }
            }
            if(uris.isEmpty() && intent.getData()!=null)uris.add(intent.getData());
            if(uris.size()>PhotoLayout.MAX){toast("一次最多选择 "+PhotoLayout.MAX+" 张照片");return;}
            if(uris.isEmpty()){
                if(Intent.ACTION_SEND.equals(action)){
                    CharSequence text=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
                    if(text!=null)importText(text.toString(),Formats.markdown(mimeExtension(intent.getType())));
                }
                return;
            }
            for(Uri uri:uris) if(uri==null || (!"content".equals(uri.getScheme())&&!"file".equals(uri.getScheme()))){
                toast("不支持的文件来源");return;
            }
            importFiles(uris,intent.getType());
        } catch(RuntimeException e){ toast("分享的文件信息不完整，请从手机重新选择"); }
    }
    private void resetPages() {
        if(pagesField!=null)pagesField.setText("");
        prefs.edit().putString("pages","").putInt("paper",prefs.getInt("default_paper",prefs.getInt("paper",0))).apply();
    }
    private void imported(List<File> files,String title) {
        documentVersion++;
        if(activePageDialog!=null)activePageDialog.dismiss();
        clearPreview();
        resetPages();
        if(photos!=null)for(File old:photos.files)old.delete();
        else if(source!=null)source.delete();
        source=files.get(0);
        photos=Formats.photo(Formats.ext(source.getName()))?new PhotoLayout(files):null;
        name=title;
        office=OfficeConverter.supports(name);
        busy(false,null);
        prepare();
    }
    private void importText(String text,boolean markdown){
        if(text.trim().isEmpty()){toast("分享的文字为空");return;}
        busy(true,"正在导入分享的文字…");
        worker.execute(()->{
            File copy=null;
            try{
                byte[] data=text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                if(data.length>TextDocument.LIMIT)throw new IOException("文字超过 2 MiB，请分段打印。");
                String suffix=markdown?".md":".txt";
                copy=File.createTempFile("import-",suffix,getCacheDir());
                try(FileOutputStream output=new FileOutputStream(copy)){output.write(data);}
                File result=copy;
                if(destroyed){result.delete();return;}
                ui(()->imported(Collections.singletonList(result),"分享的文字"+suffix));
            }catch(Exception e){if(copy!=null)copy.delete();ui(()->fail("文字导入失败",e));}
        });
    }
    private String mimeExtension(String mime){
        if(mime==null)return"";String m=mime.toLowerCase(Locale.ROOT).split(";",2)[0].trim();
        switch(m){
            case "text/markdown":case "text/x-markdown":case "application/markdown":return "md";
            case "text/csv":case "application/csv":return "csv";
            case "text/tab-separated-values":return "tsv";
            case "application/rtf":case "text/rtf":return "rtf";
            case "image/vnd.dxf":case "image/x-dxf":case "application/dxf":case "application/x-dxf":case "application/vnd.dxf":return "dxf";
            case "image/tiff":return "tif";
            case "image/avif":return "avif";
            case "image/gif":return "gif";
            case "application/xml":case "text/xml":return "xml";
            case "application/json":return "json";
            case "application/javascript":case "text/javascript":return "js";
            case "application/yaml":case "text/yaml":return "yaml";
            case"text/plain":return"txt";case"image/heic":return"heic";case"image/heif":return"heif";case"image/bmp":return"bmp";case"application/pdf":return"pdf";case"image/jpeg":return"jpg";case"image/png":return"png";case"image/webp":return"webp";case"application/msword":return"doc";case"application/vnd.openxmlformats-officedocument.wordprocessingml.document":return"docx";case"application/vnd.ms-excel":return"xls";case"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":return"xlsx";case"application/vnd.ms-powerpoint":return"ppt";case"application/vnd.openxmlformats-officedocument.presentationml.presentation":return"pptx";default:String value=MimeTypeMap.getSingleton().getExtensionFromMimeType(m);return m.startsWith("text/")&&(value==null||!Formats.supported("document."+value))?"txt":value==null?"":value;}
    }
    private void clearPreview(){renderVersion++;previewReady=false;rendering=false;reviewed=false;edits=PageEdits.NONE;page=0;pageCount=0;if(pdf!=null&&!pdf.equals(source))pdf.delete();pdf=null;if(preview!=null)preview.setImageDrawable(null);if(reviewCheck!=null)reviewCheck.setChecked(false);syncPreviewControls();}
    private void importFiles(List<Uri> uris,String mimeHint){
        busy(true,"正在导入手机文件…");
        worker.execute(()->{
            List<File> files=new ArrayList<>();
            String title=null;
            long total=0;
            try {
                for(Uri u:uris){
                    if("file".equals(u.getScheme())){
                        String path=new File(u.getPath()).getCanonicalPath();
                        if(!path.startsWith(android.os.Environment.getExternalStorageDirectory().getCanonicalPath()+File.separator))
                            throw new IOException("请使用手机文件选择器打开此文件。");
                    }
                    String n=null;
                    long size=-1;
                    try(Cursor c=getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
                        if(c!=null&&c.moveToFirst()){
                            int a=c.getColumnIndex(OpenableColumns.DISPLAY_NAME),b=c.getColumnIndex(OpenableColumns.SIZE);
                            if(a>=0)n=c.getString(a);
                            if(b>=0&&!c.isNull(b))size=c.getLong(b);
                        }
                    } catch(Exception ignored){}
                    if(n==null||n.isEmpty())n=u.getLastPathSegment();
                    if(n==null||n.isEmpty())n="导入文档";
                    n=new File(n).getName();
                    if(Formats.ext(n).equals("dwg"))throw new IOException("暂不支持 DWG，请从 CAD 导出 PDF 或二维 DXF。");
                    if(!Formats.supported(n)){
                        String mime=null;
                        try{mime=getContentResolver().getType(u);}catch(Exception ignored){}
                        String inferred=mimeExtension(mime);
                        if(!Formats.supported("document."+inferred))inferred=mimeExtension(mimeHint);
                        if(Formats.supported("document."+inferred))n=n+"."+inferred;
                    }
                    String ext=Formats.ext(n);
                    if(!Formats.supported(n))throw new IOException("无法识别文件格式。请保留文件扩展名后重试。");
                    if(uris.size()>1 && !Formats.photo(ext))throw new IOException("多选仅限普通照片。文档、DXF 和多页 TIFF 请单独打开。");
                    long limit=Formats.limit(ext);
                    if(size>limit)throw new IOException("单个文件限制为 "+(limit>>20)+" MiB。");
                    if(size>LIMIT-total)throw new IOException("所选文件总计超过 100 MiB。");
                    File copy=File.createTempFile("import-","."+ext,getCacheDir());
                    files.add(copy);
                    try(InputStream in=getContentResolver().openInputStream(u);FileOutputStream out=new FileOutputStream(copy)){
                        if(in==null)throw new IOException("文件没有可读取的内容");
                        byte[] buffer=new byte[65536];
                        long length=0;
                        int count;
                        while((count=in.read(buffer))!=-1){
                            length+=count;total+=count;
                            if(length>limit||total>LIMIT)throw new IOException("文件超出大小限制，请拆分后重试。");
                            out.write(buffer,0,count);
                        }
                        if(length==0) throw new IOException("文件为空。");
                    }
                    if(title==null)title=n;
                }
                final String label=files.size()==1?title:files.size()+" 张照片";
                if(destroyed){for(File f:files)f.delete();return;}
                ui(()->imported(files,label));
            } catch(Exception ex){
                for(File f:files)f.delete();
                ui(()->fail("导入失败",ex));
            }
        });
    }
    private void editPage(){
        if(!idle()||!previewReady||rendering||pdf==null)return;
        if(photos!=null&&photos.layout==0){editPhotos();return;}
        final File original=pdf;
        final int selected=page;
        final long before=documentVersion;
        new CropEditor(this,worker,i->pageBitmap(original,i,1900,2600,null,null,PageEdits.NONE),
                selected,pageCount,edits,null,(ignored,changes)->{
            if(before!=documentVersion||pdf!=original||page!=selected||!idle())return;
            edits=changes;
            documentVersion++;
            reviewed=false;previewReady=false;
            if(reviewCheck!=null)reviewCheck.setChecked(false);
            message("本机预览已生成，共 "+pageCount+" 页。请重新核对。");
            render();
        });
    }

    private void editPhotos(){
        if(!idle()||photos==null||!previewReady)return;
        final PhotoLayout layout=photos;
        final long before=documentVersion;
        int first=Math.min(page*PhotoLayout.COUNTS[layout.layout],layout.files.size()-1);
        new CropEditor(this,worker,i->layout.decode(i,3_000_000,0),first,layout.files.size(),PageEdits.NONE,layout,(changed,ignored)->{
            Runnable apply=()->{
                if(before!=documentVersion||photos!=layout||!idle())return;
                photos=changed;
                documentVersion++;
                if(layout.layout!=changed.layout){
                    resetPages();
                    page=first/PhotoLayout.COUNTS[changed.layout];
                }
                prepare();
            };
            if(edits.any())new AlertDialog.Builder(this).setTitle("重新拼版？")
                    .setMessage("重新拼版会清除在拼版页面上做的整页裁切和旋转。")
                    .setNegativeButton("取消",null).setPositiveButton("重新拼版",(d,w)->apply.run()).show();
            else apply.run();
        });
    }
    private File convertFile(File file,String title,PhotoLayout layout,long version) throws Exception {
        if(layout!=null)return layout.render(this);
        if(!OfficeConverter.supports(title))return DirectPrinter.prepareDocument(this,file,title);
        File input=Formats.markdown(Formats.ext(title))?Formats.markdownCopy(file):file;
        try {
            return OfficeConverter.convert(this,input,input.getName(),m->ui(()->{if(documentVersion==version)message(m);}));
        } finally { if(input!=file)input.delete(); }
    }
    private void prepare(){
        if(!idle()||source==null)return;final File f=source;final String n=name;final long version=documentVersion;
        final int selectedPage=page;
        clearPreview();
        final PhotoLayout layout=photos;
        busy(true,office?"正在本机排版，较大的文件可能需要稍候…":"正在手机本地生成预览…");
        showTab(0);
        worker.execute(()->{File converted=null;try{
            converted=convertFile(f,n,layout,version);
            int count=DirectPrinter.pageCount(converted);if(count<1)throw new Exception("文件没有可打印页面");final File result=converted;
            if(destroyed){if(!result.equals(f))result.delete();return;}
            ui(()->{if(documentVersion!=version||source!=f){if(!result.equals(f))result.delete();return;}pdf=result;pageCount=count;page=Math.min(selectedPage,count-1);reviewed=false;busy(false,"本机预览已生成，共 "+count+" 页。请检查排版。");showTab(0);});
        }catch(Exception | OutOfMemoryError problem){Exception e=problem instanceof Exception?(Exception)problem:new IOException("手机内存不足，请缩小文件或减少照片数量。");if(converted!=null&&!converted.equals(f))converted.delete();ui(()->{if(documentVersion!=version)return;clearPreview();fail("生成预览失败",e);showTab(0);});}});
    }
    private void printSettings(){try{startActivity(new Intent(Settings.ACTION_PRINT_SETTINGS));}catch(Exception e){toast("请到手机设置中搜索“打印”，启用本应用的打印服务");}}
    private void syncPreviewControls(){
        boolean ready=previewReady&&!rendering&&!busy&&pdf!=null&&runningId.isEmpty();
        if(editButton!=null){
            editButton.setEnabled(ready);zoomButton.setEnabled(ready);
            previous.setEnabled(ready&&page>0);next.setEnabled(ready&&page+1<pageCount);
            previous.setAlpha(previous.isEnabled()?1f:.3f);next.setAlpha(next.isEnabled()?1f:.3f);
            pageLabel.setEnabled(ready&&pageCount>1);
            PageEdits.Frame edit=edits.at(page);
            if(photos!=null&&photos.layout==0&&page<photos.files.size())
                edit=new PageEdits.Frame(photos.turns[page],photos.crops.get(page));
            editSummary.setVisibility(edit.edited()?View.VISIBLE:View.GONE);
            editSummary.setText("第 "+(page+1)+" 页 · "+edit.description());
        }
        if(reviewCheck!=null)reviewCheck.setEnabled(ready);
        if(printButton!=null){printButton.setEnabled(ready&&reviewed);printButton.setAlpha(ready&&reviewed?1f:.5f);}
        if(systemButton!=null){systemButton.setEnabled(ready&&reviewed);systemButton.setAlpha(ready&&reviewed?1f:.5f);}
    }
    private void turn(int delta){goPage(page+delta);}
    private void goPage(int p){if(p<0||p>=pageCount||p==page||busy)return;page=p;reviewed=false;if(reviewCheck!=null)reviewCheck.setChecked(false);if(pageLabel!=null)pageLabel.setText((page+1)+" / "+pageCount);render();}
    private void jumpPage(){
        if(pdf==null||pageCount<1)return;EditText value=input("1–"+pageCount,String.valueOf(page+1),InputType.TYPE_CLASS_NUMBER);
        LinearLayout box=col();box.setPadding(dp(20),dp(8),dp(20),0);box.addView(value);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("跳转到页码").setView(box).setNegativeButton("取消",null).setPositiveButton("跳转",null).create();
        d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(clicked->{try{int n=Integer.parseInt(value.getText().toString().trim());if(n<1||n>pageCount)throw new NumberFormatException();goPage(n-1);d.dismiss();}catch(NumberFormatException e){value.setError("请输入 1 到 "+pageCount+" 之间的页码");}}));d.show();
    }
    private Bitmap pageBitmap(File file,int selected,int maxWidth,int maxHeight,LabelSpec spec,PhotoLayout layout,PageEdits changes)throws Exception{
        if(spec!=null)return ThermalRaster.render(file,selected,spec,layout,null,changes).preview();
        try(ParcelFileDescriptor fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);PdfRenderer r=new PdfRenderer(fd);PdfRenderer.Page original=r.openPage(selected)){
            PageEdits.Page pg=changes.bind(original);
            double scale=Math.min(maxWidth/(double)pg.width,maxHeight/(double)pg.height);int w=Math.max(1,(int)Math.round(pg.width*scale)),h=Math.max(1,(int)Math.round(pg.height*scale));
            Bitmap bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.WHITE);try{pg.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);return bitmap;}catch(Exception|OutOfMemoryError e){bitmap.recycle();throw e;}
        }catch(OutOfMemoryError e){throw new IOException("页面过大，预览内存不足。请尝试较小的文件。");}
    }
    private void render(){
        final PageEdits changes=edits;
        final LabelSpec spec=previewLabel;final PhotoLayout layout=photos;
        final File file=pdf;final int selected=page;final ImageView target=preview;final long document=documentVersion,request=++renderVersion;
        previewReady=false;rendering=file!=null&&target!=null;syncPreviewControls();if(file==null||target==null)return;target.setImageDrawable(null);
        worker.execute(()->{try{Bitmap bitmap=pageBitmap(file,selected,Math.min(1400,Math.max(720,getResources().getDisplayMetrics().widthPixels)),2400,spec,layout,changes);
            if(destroyed){bitmap.recycle();return;}ui(()->{if(documentVersion!=document||renderVersion!=request||pdf!=file||preview!=target||page!=selected){bitmap.recycle();return;}target.setImageBitmap(bitmap);rendering=false;previewReady=true;syncPreviewControls();});
        }catch(Exception e){ui(()->{if(documentVersion!=document||renderVersion!=request||preview!=target)return;rendering=false;previewReady=false;reviewed=false;if(reviewCheck!=null)reviewCheck.setChecked(false);syncPreviewControls();message("第 "+(selected+1)+" 页预览失败："+error(e)+"。请重新生成预览，暂不能打印。");});}});
    }
    private void fullscreen(){
        final PageEdits changes=edits;
        if(!previewReady||rendering||busy||pdf==null){toast("请等待当前页面预览成功后再放大");return;}
        final LabelSpec spec=previewLabel;final PhotoLayout layout=photos;
        final File file=pdf;final int selected=page;final long document=documentVersion,request=++renderVersion;
        LinearLayout box=col();
        Dialog d=pageDialog(box);
        LinearLayout tools=row();
        tools.setPadding(dp(4),dp(6),dp(12),dp(6));
        tools.addView(iconButton("关闭",R.drawable.ic_close,v->d.dismiss()),new LinearLayout.LayoutParams(dp(48),dp(48)));
        tools.addView(text("第 "+(selected+1)+" / "+pageCount+" 页",17,INK,true),new LinearLayout.LayoutParams(0,-2,1));
        Button crop=iconText("裁切与旋转",R.drawable.ic_crop,false,v->{d.dismiss();editPage();});
        crop.setEnabled(false);
        tools.addView(crop);box.addView(tools);
        ZoomPreview zoom=new ZoomPreview();box.addView(zoom,new LinearLayout.LayoutParams(-1,0,1));
        TextView hint=text("正在生成清晰预览…",13,MUTED,false);
        hint.setPadding(dp(12),dp(12),dp(12),dp(12));hint.setGravity(Gravity.CENTER);box.addView(hint);
        showPageDialog(d,()->{
            zoom.release();
            if(!destroyed&&documentVersion==document&&pdf==file&&tab==0&&renderVersion==request&&!previewReady)render();
        });
        previewReady=false;rendering=true;syncPreviewControls();worker.execute(()->{try{Bitmap bitmap=pageBitmap(file,selected,2400,3600,spec,layout,changes);if(destroyed){bitmap.recycle();return;}ui(()->{if(!d.isShowing()||documentVersion!=document||renderVersion!=request||pdf!=file){bitmap.recycle();return;}zoom.show(bitmap);hint.setText("可双指缩放到 6 倍，拖动查看细节");rendering=false;previewReady=true;crop.setEnabled(true);syncPreviewControls();});
        }catch(Exception e){ui(()->{if(!d.isShowing()||documentVersion!=document||renderVersion!=request)return;rendering=false;previewReady=false;reviewed=false;if(reviewCheck!=null)reviewCheck.setChecked(false);syncPreviewControls();hint.setText("清晰预览失败："+error(e));});}});
    }
    private final class ZoomPreview extends ImageView {
        private final Matrix transform=new Matrix();
        private final ScaleGestureDetector pinch;
        private final android.view.GestureDetector taps;
        private final android.graphics.RectF visible=new android.graphics.RectF();
        private Bitmap bitmap;
        private float fitted=1,scale=1,lastX,lastY;
        private boolean moving;

        ZoomPreview(){
            super(MainActivity.this);
            setScaleType(ScaleType.MATRIX);
            setBackgroundColor(0xff16292c);
            setContentDescription("全屏预览，双击放大或还原");
            pinch=new ScaleGestureDetector(MainActivity.this,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                @Override public boolean onScale(ScaleGestureDetector d){
                    if(bitmap==null)return false;
                    scaleAt(scale*d.getScaleFactor(),d.getFocusX(),d.getFocusY());
                    return true;
                }
            });
            pinch.setQuickScaleEnabled(false);
            taps=new android.view.GestureDetector(MainActivity.this,new android.view.GestureDetector.SimpleOnGestureListener(){
                @Override public boolean onDown(MotionEvent e){return true;}
                @Override public boolean onDoubleTap(MotionEvent e){
                    if(bitmap==null)return false;
                    if(scale>fitted*1.01f)fit();else scaleAt(fitted*2.5f,e.getX(),e.getY());
                    return true;
                }
            });
        }
        void show(Bitmap value){bitmap=value;setImageBitmap(value);post(this::fit);}
        private void fit(){
            if(bitmap==null||getWidth()==0||getHeight()==0)return;
            fitted=Math.min(getWidth()/(float)bitmap.getWidth(),getHeight()/(float)bitmap.getHeight());
            scale=fitted;
            transform.setScale(scale,scale);
            constrain();
        }
        private void scaleAt(float wanted,float x,float y){
            float next=Math.max(fitted,Math.min(fitted*6,wanted));
            transform.postScale(next/scale,next/scale,x,y);
            scale=next;
            constrain();
        }
        private float offset(float start,float length,int room){
            if(length<=room)return (room-length)/2-start;
            return start>0?-start:Math.max(0,room-start-length);
        }
        private void constrain(){
            visible.set(0,0,bitmap.getWidth(),bitmap.getHeight());
            transform.mapRect(visible);
            transform.postTranslate(offset(visible.left,visible.width(),getWidth()),
                    offset(visible.top,visible.height(),getHeight()));
            setImageMatrix(transform);
        }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            super.onSizeChanged(w,h,oldW,oldH);fit();
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(bitmap==null)return true;
            pinch.onTouchEvent(e);
            taps.onTouchEvent(e);
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    lastX=e.getX();lastY=e.getY();moving=true;break;
                case MotionEvent.ACTION_MOVE:
                    if(!pinch.isInProgress()&&e.getPointerCount()==1&&moving){
                        transform.postTranslate(e.getX()-lastX,e.getY()-lastY);
                        constrain();
                    }
                    lastX=e.getX();lastY=e.getY();break;
                default: moving=false;
            }
            return true;
        }
        void release(){setImageDrawable(null);if(bitmap!=null){bitmap.recycle();bitmap=null;}}
    }
    private void validPages(String s)throws Exception{if(s.isEmpty()||s.equalsIgnoreCase("all"))return;if(s.length()>256||!s.matches("\\d+(-\\d+)?(,\\d+(-\\d+)?)*"))throw new Exception("页码格式示例：1,3-5");for(String part:s.split(",")){String[]range=part.split("-");int a=Integer.parseInt(range[0]),b=range.length==1?a:Integer.parseInt(range[1]);if(a<1||b<a||b>pageCount)throw new Exception("页码需要在 1 到 "+pageCount+" 之间");}}
    private boolean readyForPrint(){
        if(!idle())return false;
        if(pdf==null||!previewReady||rendering||!reviewed){toast("请先检查预览并勾选确认");return false;}
        return true;
    }
    private String range() throws Exception{
        String pages=pagesField.getText().toString().trim().replace('，',',').replace(" ","");
        validPages(pages);return pages;
    }
    private void systemPrint(){
        if(!readyForPrint())return;
        try{
            saveParams();
            final File file=pdf;
            final String title=name,paper=paperField.getSelectedItem().toString();
            final int count=pageCount;
            final int[] ids=DirectPrinter.parsePages(range(),count);
            final PageEdits changes=edits;
            busy(true,"正在为系统打印准备选中的 "+ids.length+" 页…");
            worker.execute(()->{
                try{
                    SystemPrint adapter=new SystemPrint(file,title,ids,count,changes);
                    runOnUiThread(()->{
                        if(destroyed){adapter.onFinish();return;}
                        busy(false,"请在系统中选择目标打印机并确认打印。");
                        if(isFinishing()||file!=pdf||edits!=changes||!reviewed){adapter.onFinish();return;}
                        try{adapter.open(this,paper);}
                        catch(Exception e){adapter.onFinish();fail("无法打开系统打印",e);}
                    });
                }catch(Exception e){ui(()->fail("准备系统打印失败",e));}
            });
        }catch(Exception e){toast(error(e));}
    }
    void testPage(boolean system){
        if(!idle())return;
        Printer target=system?null:printers.current();
        long network=networkVersion;
        int index=paperField==null||previewLabel!=null?prefs.getInt("default_paper",prefs.getInt("paper",0))
                :selectedIndex(paperField,Printer.PAPERS);
        String preferred=Printer.PAPERS[Math.max(0,Math.min(index,Printer.PAPERS.length-1))];
        boolean color=colorField==null?prefs.getBoolean("use_color",false):colorField.getSelectedItemPosition()==1;
        try{
            new TestPageDialog(this,target,preferred,color,worker,(paper,rgb,label)->{
                if(!idle()||destroyed||isFinishing())return;
                if(target==null){
                    SystemPrint adapter=new SystemPrint(rgb);
                    try{adapter.open(this,paper);}
                    catch(Exception ex){adapter.onFinish();fail("无法打开系统打印",ex);}
                    return;
                }
                if(target!=printers.current()||network!=networkVersion||target.thermal()!=(label!=null)){
                    toast("设备已变化，请重新预览测试页");return;
                }
                if(target.thermal()&&!BluetoothLabels.permitted(this)){
                    toast("请先在附近设备权限中允许蓝牙连接，再重新确认测试页。");
                    printers.labels.paired();return;
                }
                send(null,"打印测试页 · "+paper,target,"1",1,paper,"simplex",rgb,network,true,label);
            });
        }catch(IllegalArgumentException ex){toast(error(ex));}
    }

    private void confirmPrint(){
        if(!readyForPrint()||!directPossible)return;
        try{
            saveParams();
            int copies=Integer.parseInt(copiesField.getText().toString().trim());
            if(copies<1||copies>20)throw new Exception("份数需要在 1 到 20 之间");
            String pages=range();
            String paper=previewLabel==null?paperField.getSelectedItem().toString():previewLabel.size();
            String duplex=Printer.FLIPS[selectedIndex(duplexField,Printer.SIDE_LABELS)];
            boolean color=colorField.getSelectedItemPosition()==1;
            Printer target=printers.current();
            if(target==null){printers.manage();return;}
            if(target.label!=previewLabel){toast("打印机已变化，请重新检查预览");return;}
            if(target.thermal()&&!BluetoothLabels.permitted(this)){printers.labels.paired();return;}
            String details=name+(Formats.ext(name).equals("dxf")?"\nDXF 仅供看图，不能按比例出图。":"")+"\n\n"+target.model+"\n"+target.address()+"\n"+target.protocolName()
                    +" · "+Printer.language(target.format)+"\n页码："+(pages.isEmpty()?"全部 "+pageCount+" 页":pages)
                    +"\n份数："+copies+"\n纸张："+(target.thermal()?previewLabel.summary():paper)+(target.isIpp()&&target.values("media-supported").isEmpty()?"（设备默认优先）":"")
                    +"\n"+duplexField.getSelectedItem()+" · "+(color?"彩色":"黑白")
                    +(edits.includesEdits(DirectPrinter.parsePages(pages,pageCount))?"\n已应用页面裁切或旋转":"")
                    +"\n\n"+(target.thermal()?"请核对纸卷和 TSPL 标签模式。":Printer.IPPS.equals(target.protocol)?(target.certificate.isEmpty()?"加密直连。":
                            "加密直连，将核对已保存的证书指纹。"):"局域网明文传输，请使用可信网络。")
                    +"请核对设备地址，确认后将发送真实打印。";
            final File f=pdf;final String n=name;final long version=documentVersion,network=networkVersion;
            new AlertDialog.Builder(this).setTitle("直连打印？").setMessage(details).setNegativeButton("再检查一下",null)
                    .setPositiveButton("打印",(d,w)->{
                        if(version!=documentVersion||f!=pdf||!previewReady||rendering||!reviewed||network!=networkVersion||target!=printers.current()){
                            toast("文件或网络已变化，请重新检查后确认打印");return;
                        }
                        send(f,n,target,pages,copies,paper,duplex,color,network,false,null);
                    }).show();
        }catch(NumberFormatException e){toast("请填写 1 至 20 之间的份数");}
        catch(Exception e){toast(error(e));}
    }
    private void send(File file,String document,Printer target,String pages,int copies,String paper,String duplex,boolean color,long network,
                      boolean test,ThermalRaster testLabel){
        if(test){
            if(!idle()||target!=printers.current()||file!=null||target.label!=(testLabel==null?null:testLabel.spec))return;
        }else if(!readyForPrint()||file!=pdf)return;
        String id=UUID.randomUUID().toString();
        try{
            JSONObject j=new JSONObject().put("id",id).put("name",document).put("state","submitting")
                    .put("message","正在准备或发送。中断时需人工核对。")
                    .put("created_at",new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT).format(new Date()))
                    .put("host",target.host).put("port",target.port).put("pages",pages).put("copies",copies)
                    .put("paper",paper).put("duplex",duplex).put("color",color)
                    .put("destination",target.model+" · "+target.address()+" · "+target.protocolName());
            if(!addJob(j))throw new Exception("无法保存任务记录，未开始发送");
        }catch(Exception e){fail("未开始打印",e);return;}
        PrintOptions options=new PrintOptions(prefs);
        cancelDirect.set(false);runningId=id;
        if(options.lit)getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        busy(true,"正在本地渲染并发送，请勿重复打印…");
        final PhotoLayout layout=test?null:photos;
        final PageEdits changes=test?PageEdits.NONE:edits.forPrint(layout);
        worker.execute(()->{
            File testFile=null;
            DirectPrinter.Result result;
            try{
                DirectPrinter.Progress report=m->{
                    if(cancelDirect.get())throw new CancellationException("用户已停止发送");
                    if(network!=networkVersion)throw new CancellationException("网络已变化");
                    ui(()->message(m));
                };
                if(test&&!target.thermal())testFile=TestPage.pdf(getCacheDir(),paper,color);
                result=target.thermal()?BluetoothLabels.print(this,file,layout,target,options,pages,copies,cancelDirect,report,testLabel,changes)
                        :PrintRoute.print(test?testFile:file,target,options,pages,copies,paper,duplex,color,report,test,changes);
            }catch(Exception e){
                boolean canceled=e instanceof CancellationException;
                result=new DirectPrinter.Result(canceled?"canceled":"failed_before_submission",
                        canceled?error(e)+"，尚未发送文档。":error(e));
            }finally{if(testFile!=null)testFile.delete();}
            final DirectPrinter.Result finished=result;
            updateJob(id,finished.state,finished.message);
            runningId="";
            ui(()->{
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                reviewed=false;
                busy(false,finished.message);showTab(1);
                if(options.resultDialog&&hasWindowFocus()&&!isFinishing()){
                    new AlertDialog.Builder(this).setTitle(stateName(finished.state))
                            .setMessage(target.model+"\n"+finished.message).setPositiveButton("知道了",null).show();
                }
            });
        });
    }
    private JSONArray array(String key){try{return new JSONArray(prefs.getString(key,"[]"));}catch(Exception e){return new JSONArray();}}
    private synchronized boolean addJob(JSONObject j){JSONArray all=new JSONArray().put(j),old=array("direct_jobs");for(int i=0;i<old.length()&&i<99;i++)all.put(old.opt(i));return prefs.edit().putString("direct_jobs",all.toString()).commit();}
    private synchronized void updateJob(String id,String state,String detail){JSONArray all=array("direct_jobs");for(int i=0;i<all.length();i++){JSONObject j=all.optJSONObject(i);if(j!=null&&id.equals(j.optString("id")))try{j.put("state",state).put("message",detail);}catch(Exception ignored){}}prefs.edit().putString("direct_jobs",all.toString()).commit();}
    private void recoverJobs(){JSONArray all=array("direct_jobs");boolean changed=false;for(int i=0;i<all.length();i++){JSONObject j=all.optJSONObject(i);if(j!=null&&"submitting".equals(j.optString("state"))&&!runningId.equals(j.optString("id")))try{j.put("state","result_unknown").put("message","上次应用在发送过程中中断。请检查实际出纸，不会自动重打。");changed=true;}catch(Exception ignored){}}if(changed)prefs.edit().putString("direct_jobs",all.toString()).commit();}
    private String stateName(String s){switch(s){case"rejected":return"打印机拒绝了任务";case"queued":return"等待处理";case"preparing":return"正在接收排版后的文档";case"submitting":return"正在渲染或发送";case"submitted_unconfirmed":return"数据已发送 · 出纸待确认";case"result_unknown":return"结果不明 · 请检查打印机";case"failed_before_submission":return"发送前失败 · 未开始打印";case"canceled":return"已取消";case"cancel_requested":return"已申请取消 · 仍需核对出纸";case"confirmed_by_user":return"用户已确认出纸";default:return"状态待核对";}}
    private void jobsPage(){
        LinearLayout c=card("");
        c.addView(text("发送成功后仍需核对出纸。结果不明时不会自动重打，已发出的数据无法撤回。",13,MUTED,false));
        gap(c,12);full(c,"刷新记录",true,v->showTab(1));
        JSONArray direct=array("direct_jobs"),system=array("service_jobs");
        if(direct.length()==0&&system.length()==0){
            LinearLayout empty=card("");
            empty.addView(text("还没有记录。应用内打印和系统打印的记录都会显示在这里。",14,MUTED,false));
        }
        jobCards(direct,false);jobCards(system,true);
    }
    private void jobCards(JSONArray all,boolean system){for(int i=0;i<all.length();i++){JSONObject j=all.optJSONObject(i);if(j==null)continue;String id=j.optString("id"),s=j.optString("state");LinearLayout c=card(j.optString("name",j.optString("document_name","打印任务")));c.addView(text(stateName(s),16,s.equals("result_unknown")?0xffa45b10:TEAL,true));gap(c,5);c.addView(text(j.optString("message",""),13,MUTED,false));if(j.has("destination")){gap(c,5);c.addView(text(j.optString("destination"),12,MUTED,false));}gap(c,5);Object created=j.opt("created_at");String date=created instanceof Number?new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT).format(new Date(((Number)created).longValue())):j.optString("created_at","");c.addView(text((system?"系统打印":"应用内直连")+" · "+date+"\n编号 "+id,11,MUTED,false));if(!system&&s.equals("submitting")&&id.equals(runningId)){gap(c,12);full(c,"停止发送",false,v->cancelSending(id));}if(s.equals("submitted_unconfirmed")||s.equals("result_unknown")||s.equals("cancel_requested")){gap(c,12);full(c,"我已确认实际出纸",false,v->confirmOutput(id,system));}}}
    private void cancelSending(String id){new AlertDialog.Builder(this).setTitle("停止这次发送？").setMessage("会停止后续处理和发送。已经发送的数据仍可能打印，停止不代表没有出纸，请检查打印机。").setNegativeButton("继续",null).setPositiveButton("停止发送",(d,w)->{if(id.equals(runningId)){cancelDirect.set(true);message("已申请停止，请等待当前处理结束并核对出纸。");}else toast("任务已结束，请刷新记录");}).show();}
    private void confirmOutput(String id,boolean system){new AlertDialog.Builder(this).setTitle("确认已经实际出纸？").setMessage("仅在你已看到并检查这笔任务的纸张后确认。此操作只更新记录，不会再次打印。").setNegativeButton("返回",null).setPositiveButton("确认已出纸",(d,w)->{if(system){if(!persistSystemConfirmation(id)){toast("无法保存确认，请重试");return;}prefs.edit().putString("confirm_system_job",id+":"+System.currentTimeMillis()).commit();}else updateJob(id,"confirmed_by_user","用户已检查并确认实际出纸。");message("已记录人工出纸确认");showTab(1);if(system)content.postDelayed(()->{if(!destroyed&&tab==1)showTab(1);},300);}).show();}
    private boolean persistSystemConfirmation(String id){synchronized(LanPrintService.class){JSONArray records=array("service_jobs");boolean found=false;for(int i=0;i<records.length();i++){JSONObject item=records.optJSONObject(i);if(item!=null&&id.equals(item.optString("id")))try{item.put("state","confirmed_by_user").put("message","用户已检查并确认实际出纸。");found=true;}catch(Exception e){return false;}}return found&&prefs.edit().putString("system_job_"+id,"confirmed_by_user").putString("service_jobs",records.toString()).commit();}}
    private void settingsPage(){
        LinearLayout c=card("");
        printers.card(c);gap(c,13);
        full(c,"打印偏好与超时",false,v->printers.advanced());
        gap(c,8);full(c,"清理文档与任务记录",false,v->clearLocalData());
        updates.bind(card("GitHub 自动更新"));
        LinearLayout o=card("系统打印与驱动");
        o.addView(text("在预览页选“使用系统打印”，可使用手机自带或厂商提供的打印服务。请在系统打印界面再次核对目标设备。",13,MUTED,false));
        gap(o,12);full(o,"用系统打印测试页",false,v->testPage(true));
        gap(o,12);full(o,"打开系统打印设置",false,v->printSettings());
        gap(o,14);o.addView(text("其他应用使用“局域网打印助手（HP）”时，会固定发送到下面设置的 HP 1320N，不随上方选择切换。",13,MUTED,false));
        gap(o,10);full(o,"HP 1320N 专用连接",false,v->printers.legacyDialog());
        LinearLayout info=card("本机版说明");
        info.addView(text("版本 "+updates.version+"  ·  Android 8.0 及以上\n\n文件总计限 100 MiB。TXT、代码、Markdown、CSV 和 TSV 各限 2 MiB。纯文本和分隔表格最多 500 页。支持 RTF 和多页 TIFF。DXF 限 20 MiB，仅供看图，暂不支持 DWG 和加密文件。\n\n照片可多选 12 张，支持 JPG、PNG、BMP、GIF、WebP、JFIF、HEIC、AVIF 等，动态图片取首帧。部分格式取决于手机解码能力。\n\nOffice 的字体和复杂版式可能与原应用不同。请用全屏预览检查中文、分页和 Excel 打印区域。\n\n自动搜索依赖同一局域网的服务广播。部分老机型或厂商专用语言需要手动设置或系统打印服务。",13,MUTED,false));
        gap(info,12);full(info,"开源软件与许可",false,v->showNotices());
    }
    private void clearLocalData(){
        if(!idle())return;
        if(LanPrintService.hasActiveJob() || SystemPrint.active()){toast("请先完成或取消系统打印任务");return;}
        new AlertDialog.Builder(this).setTitle("清理本机打印数据？")
                .setMessage("删除助手内的预览、导入副本和任务列表。保留手机原件、常用打印机和偏好。系统队列及已发送的任务不受影响。")
                .setNegativeButton("取消",null).setPositiveButton("清理",(d,w)->{
                    if(!idle()||LanPrintService.hasActiveJob()||SystemPrint.active())return;
                    documentVersion++;clearPreview();
                    source=null;photos=null;name="";office=false;
                    busy(true,"正在清理本机打印数据…");
                    worker.execute(()->{
                        int failures=0;
                        File[] files=getCacheDir().listFiles();
                        if(files!=null)for(File f:files){
                            if(f.isFile()&&f.getName().matches("(import-|office-|lanprint-(image|text|direct|pages|raster|system|test)-)[a-zA-Z0-9_-]+\\.[a-zA-Z0-9]+")
                                    &&!f.delete()&&f.exists())failures++;
                        }
                        boolean cleared;
                        synchronized(LanPrintService.class){
                            // Keep opaque system job id/state pairs to prevent repeat submissions after reconnection.
                            cleared=prefs.edit().remove("direct_jobs").remove("service_jobs").remove("pages").commit();
                        }
                        try{
                            for(android.content.UriPermission permission:getContentResolver().getPersistedUriPermissions())
                                if(permission.isReadPermission())getContentResolver().releasePersistableUriPermission(
                                        permission.getUri(),Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        }catch(RuntimeException e){failures++;}
                        boolean success=cleared&&files!=null&&failures==0;
                        ui(()->{busy(false,success?"已清理文档副本和任务列表":"部分数据未能清理，请稍后再试");showTab(2);});
                    });
                }).show();
    }

    private void showNotices(){
        try (BufferedReader in=new BufferedReader(new InputStreamReader(getAssets().open("licenses/NOTICE.txt"),"UTF-8"))){
            StringBuilder notes=new StringBuilder();String line;
            while((line=in.readLine())!=null)notes.append(line).append('\n');
            new AlertDialog.Builder(this).setTitle("开源软件与许可").setMessage(notes.toString()).setPositiveButton("关闭",null).show();
        }catch(IOException e){toast("无法打开许可说明");}
    }
}
