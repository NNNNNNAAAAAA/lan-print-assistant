package cn.lanprint.assistant;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Debug-only instrumentation, compiled separately from the shipping app. Synthetic input only. */
public class ProtocolProbe extends Instrumentation {
    private static final String LOCAL = "127.0.0.1";
    private File dir, pdf;
    private PrintOptions options;
    private Context context;
    private boolean testNsd;
    private boolean testPhotos;
    private boolean onlyEdits;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        testNsd = "true".equals(args.getString("nsd"));
        testPhotos = "true".equals(args.getString("photos"));
        onlyEdits = "true".equals(args.getString("edits"));
        start();
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            context = getTargetContext();
            dir = new File(context.getCacheDir(),"protocol-qa");
            dir.mkdirs();
            options = new PrintOptions(context.getSharedPreferences("probe",Context.MODE_PRIVATE));
            if (testPhotos) {
                photoSelection();
                report.putString("result","PASS photos");
            } else if (testNsd) {
                exerciseNsd();
                report.putString("result","PASS NSD");
            } else {
                pageEdits();
                report.putString("edits","PASS page crops, rotations, clipping, state, labels and edited jobs");
                if(onlyEdits) { finish(-1,report);return; }
                pdf = sample();
                testPages();
                report.putString("testPages","PASS 6 paper sizes, 6 labels and 7 IPP formats");
                thermal();
                report.putString("labels","PASS TSPL, profiles, rotation, preview, sizes and cancellation");
                catalogue();
                releases();
                ipp();
                lpd();
                raw();
                report.putString("result","PASS protocols");
            }
            finish(-1,report);
        } catch (Throwable t) {
            report.putString("failure",android.util.Log.getStackTraceString(t));
            finish(0,report);
        }
    }

    private void pageEdits() throws Exception {
        File original=new File(dir,"edit-source.pdf");
        PdfDocument doc=new PdfDocument();
        try(FileOutputStream file=new FileOutputStream(original)) {
            PdfDocument.Page first=doc.startPage(new PdfDocument.PageInfo.Builder(400,600,1).create());
            // Discard the black border and right half. The retained left strip has two colors.
            first.getCanvas().drawColor(Color.BLACK);
            Paint paint=new Paint();
            paint.setColor(Color.RED);
            first.getCanvas().drawRect(20,60,180,300,paint);
            paint.setColor(Color.CYAN);
            first.getCanvas().drawRect(20,300,180,540,paint);
            doc.finishPage(first);
            PdfDocument.Page second=doc.startPage(new PdfDocument.PageInfo.Builder(500,400,2).create());
            second.getCanvas().drawColor(Color.GREEN);
            doc.finishPage(second);
            doc.writeTo(file);
        } finally {doc.close();}
        byte[] source=Files.readAllBytes(original.toPath());
        PageEdits.Frame crop=new PageEdits.Frame(0,new RectF(.05f,.1f,.45f,.9f));
        PageEdits.Frame right=crop.turn(true);
        require(right.turn(false).same(crop)&&right.turn(true).turn(true).turn(true).same(crop),"rotation inverse");
        PageEdits all=PageEdits.NONE.with(0,right,true);
        PageEdits edits=PageEdits.load(all.with(1,PageEdits.Frame.ORIGINAL,false).save());
        require(all.at(1).same(right)&&edits.at(0).same(right)&&!edits.at(1).edited(),"saved overrides");
        require(!edits.includesEdits(new int[]{1})&&edits.includesEdits(new int[]{0,1}),"selected edits");
        require(!edits.with(0,PageEdits.Frame.ORIGINAL,true).any(),"reset all");
        try(ParcelFileDescriptor fd=ParcelFileDescriptor.open(original,ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer renderer=new PdfRenderer(fd);PdfRenderer.Page page=renderer.openPage(0)) {
            PhotoLayout photo=new PhotoLayout(original);
            photo.turns[0]=1;
            PageEdits snapshot=PageEdits.NONE.forPrint(photo);
            photo.turns[0]=0;
            PageEdits.Page oriented=snapshot.bind(page);
            require(oriented.manualRotation&&oriented.width==400&&oriented.height==600
                    &&!snapshot.any(),"retain existing photo orientation without a second rotation");
            for(int i=0;i<4;i++) {
                PageEdits.Page placed=PageEdits.NONE.with(0,crop,false).bind(page);
                boolean side=(i%2)==1;
                require(placed.width==(side?600:200)&&placed.height==(side?200:600),"cropped page size");
                Bitmap image=Bitmap.createBitmap(placed.width+100,placed.height+100,Bitmap.Config.ARGB_8888);
                try {
                    Matrix offset=new Matrix();
                    offset.setTranslate(50,50);
                    image.eraseColor(Color.WHITE);
                    placed.render(image,null,offset,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    int a=image.getPixel(50+placed.width/4,50+placed.height/4);
                    int b=image.getPixel(50+3*placed.width/4,50+3*placed.height/4);
                    boolean redFirst=i==0||i==3;
                    require(a==(redFirst?Color.RED:Color.CYAN)&&b==(redFirst?Color.CYAN:Color.RED),"rotation "+i);
                    require(image.getPixel(40,100)==Color.WHITE&&image.getPixel(60,40)==Color.WHITE
                            &&image.getPixel(placed.width+60,100)==Color.WHITE
                            &&image.getPixel(60,placed.height+60)==Color.WHITE,"clipping "+i);
                } finally {image.recycle();}
                crop=crop.turn(true);
            }
        }
        LabelSpec spec=new LabelSpec(LabelSpec.MOBILE,500,300,0,10,0,false);
        Bitmap label=ThermalRaster.render(original,0,spec,null,null,edits).preview();
        try {
            int w=label.getWidth(),h=label.getHeight();
            require(label.getPixel(w/4,h/2)==Color.WHITE && label.getPixel(3*w/4,h/2)==Color.BLACK
                    &&label.getPixel(w/2,h/8)==Color.WHITE,"label clipping");
        } finally {label.recycle();}
        for(String format:new String[]{Printer.PDF,Printer.JPEG,Printer.PWG,Printer.URF,Printer.PS,Printer.PCL5,Printer.PCL6}) {
            try(Fake printer=new Fake(format,"ok",false)) {
                Printer target=printer.identify();
                String range=Printer.JPEG.equals(format)?"1":"";
                DirectPrinter.Result result=PrintRoute.print(original,target,options,range,2,"A4","long-edge",
                        target.color(),m->{},false,edits);
                require(result.state.equals("submitted_unconfirmed")&&printer.jobs==1&&printer.problem==null
                        &&printer.last!=null&&!Arrays.equals(printer.last,source),"edited job "+format);
                Files.write(new File(dir,"edited-"+Printer.language(format).replaceAll("[^A-Za-z0-9]","")+".bin")
                        .toPath(),printer.last);
            }
        }
        require(Arrays.equals(source,Files.readAllBytes(original.toPath())),"unchanged source");
    }

    private void photoSelection() throws Exception {
        android.content.Intent data = new android.content.Intent();
        android.content.ClipData clip = null;
        int[] colors = {Color.RED,Color.GREEN,Color.BLUE,Color.YELLOW,Color.MAGENTA};
        for (int i=0;i<colors.length;i++) {
            File src = new File(context.getExternalFilesDir(null),"synthetic-"+i+".png");
            android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(320,240,android.graphics.Bitmap.Config.ARGB_8888);
            image.eraseColor(colors[i]);
            try(FileOutputStream output=new FileOutputStream(src)){
                image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output);
            } finally {image.recycle();}
            android.net.Uri uri=android.net.Uri.fromFile(src);
            if (clip==null) clip=android.content.ClipData.newRawUri("QA",uri);
            else clip.addItem(new android.content.ClipData.Item(uri));
        }
        data.setClipData(clip);
        MainActivity activity=(MainActivity)startActivitySync(new android.content.Intent(context,MainActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        runOnMainSync(()->activity.onActivityResult(MainActivity.PICK,android.app.Activity.RESULT_OK,data));
        for(int i=0;i<100;i++){
            File[] files=context.getCacheDir().listFiles((dir,name)->name.startsWith("lanprint-image-") && name.endsWith(".pdf"));
            if(files!=null)for(File file:files) if(file.length()>0 && DirectPrinter.pageCount(file)==2) {
                Files.copy(file.toPath(),new File(dir,"collage.pdf").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return;
            }
            Thread.sleep(150);
        }
        throw new AssertionError("Expected five photos on two pages");
    }

    private File sample() throws Exception {
        File src = new File(dir,"sample.pdf");
        PdfDocument doc = new PdfDocument();
        Paint paint = new Paint();
        try (FileOutputStream stream = new FileOutputStream(src)) {
            int i=0;
            for (int color : new int[]{Color.RED,Color.GREEN,Color.BLUE}) {
                PdfDocument.Page page=doc.startPage(new PdfDocument.PageInfo.Builder(595,842,++i).create());
                paint.setColor(color);
                page.getCanvas().drawRect(80,100,515,735,paint);
                paint.setColor(Color.BLACK);
                page.getCanvas().drawRect(80,70,130,100,paint);
                doc.finishPage(page);
            }
            doc.writeTo(stream);
        } finally { doc.close(); }
        return src;
    }

    private void testPages() throws Exception {
        android.print.PrintAttributes.MediaSize a5=android.print.PrintAttributes.MediaSize.ISO_A5;
        require(SystemPrint.testTitle(a5).equals(TestPage.title("A5")),"system A5 nominal size");
        require(SystemPrint.testTitle(a5.asLandscape()).contains("210 × 148 mm"),"landscape A5");
        int[][] points={{595,842},{420,595},{612,792},{842,1191},{612,1008},{288,432}};
        String[] mm={"210 × 297","148 × 210","215.9 × 279.4","297 × 420","215.9 × 355.6","101.6 × 152.4"};
        for(int i=0;i<points.length;i++){
            String paper=Printer.PAPERS[i];
            require(TestPage.dimensions(paper).equals(mm[i]+" mm"),"paper units");
            File file=TestPage.pdf(dir,paper,i%2==0);
            try(android.os.ParcelFileDescriptor fd=android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                    android.graphics.pdf.PdfRenderer reader=new android.graphics.pdf.PdfRenderer(fd);
                    android.graphics.pdf.PdfRenderer.Page page=reader.openPage(0)){
                require(reader.getPageCount()==1&&page.getWidth()==points[i][0]&&page.getHeight()==points[i][1],"media box "+paper);
                Files.copy(file.toPath(),new File(dir,"test-"+paper+".pdf").toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }finally{file.delete();}
        }
        for(LabelSpec s:new LabelSpec[]{LabelSpec.defaults(LabelSpec.DESKTOP),LabelSpec.defaults(LabelSpec.MOBILE),
                new LabelSpec(LabelSpec.MOBILE,500,300,0,10,4,true),new LabelSpec(LabelSpec.MOBILE,605,401,25,11,0,false),
                new LabelSpec(LabelSpec.MOBILE,200,100,20,45,2,true),new LabelSpec(LabelSpec.DESKTOP,1160,17780,20,0,0,false)}){
            ThermalRaster r=ThermalRaster.testPage(s);
            int w=s.printDots(),h=s.rows(),m=LabelSpec.dots(s.margin);
            for(int y=0;y<h;y++)for(int x=0;x<r.stride*8;x++){
                boolean black=(r.bits[y*r.stride+x/8]&(128>>(x%8)))==0;
                if(x<m||y<m||x>=w-m||y>=h-m)require(!black,"margins and padding");
                else if(x==m||y==m||x==w-m-1||y==h-m-1||x==w/2&&y==h/2)require(black,"frame and cross");
            }
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            r.write(out,1,msg->{});
            String data=new String(out.toByteArray(),StandardCharsets.ISO_8859_1);
            require(data.startsWith("SIZE "+LabelSpec.mm(s.width)+" mm,"+LabelSpec.mm(s.height)+" mm\r\nGAP "
                    +LabelSpec.mm(s.gap)+" mm,0 mm\r\n")&&data.endsWith("\r\nPRINT 1,1\r\n"),"test framing");
        }
        for(String format:new String[]{Printer.PDF,Printer.PWG,Printer.URF,Printer.JPEG,Printer.PCL5,Printer.PCL6,Printer.PS}){
            try(Fake printer=new Fake(format,"testPage",false)){
                Printer target=printer.identify();
                File file=TestPage.pdf(dir,"A5",target.color());
                try{
                    DirectPrinter.Result result=PrintRoute.print(file,target,options,"1",1,"A5","simplex",target.color(),m->{},true);
                    require(printer.problem==null&&printer.jobs==1&&printer.last.length>200&&result.state.equals("submitted_unconfirmed"),"single test "+format);
                    if(Printer.PS.equals(format)){
                        String ps=new String(printer.last,StandardCharsets.US_ASCII);
                        require(ps.contains("/PageSize [420 595]")&&ps.contains("%%Pages: 1"),"A5 PostScript");
                        Files.write(new File(dir,"test-A5.ps").toPath(),printer.last);
                    }
                }finally{file.delete();}
            }
        }
    }

    private void thermal() throws Exception {
        require(LabelDialog.detect("XP420B")==0 && LabelDialog.detect("XP P326B")==1,"device names");
        require(LabelSpec.parse("25,4")==254 && LabelSpec.parse("72")==720,"millimetres");
        for(String invalid:new String[]{"-1","1.11","1e4","1\r\nPRINT 2",""}){
            try{LabelSpec.parse(invalid);throw new AssertionError("reject bad dimensions");}
            catch(IllegalArgumentException expected){}
        }
        LabelSpec first=LabelSpec.defaults(LabelSpec.DESKTOP);
        LabelSpec second=new LabelSpec(LabelSpec.MOBILE,605,401,0,10,1,false);
        for(LabelSpec s:new LabelSpec[]{first,second}){
            String fake=String.join(":",Collections.nCopies(6,s.large()?"AB":"CD"));
            Printer p=new Printer(fake,s),loaded=Printer.load(p.json());
            require(loaded.key().equals(p.key())&&loaded.label.summary().equals(s.summary())&&!loaded.side(1),"saved label");
            ThermalRaster r=ThermalRaster.render(pdf,0,s,null,null);
            require(r.stride==(s.large()?100:61)&&r.spec.rows()==(s.large()?1200:321),"hardware dimensions");
            android.graphics.Bitmap image=r.preview();
            require(image.getWidth()==s.paperDots()&&image.getHeight()==s.rows(),"preview size");
            require(image.getPixel(0,0)==Color.WHITE&&image.getPixel(image.getWidth()/2,image.getHeight()/2)==Color.BLACK,"polarity");
            image.recycle();
            ByteArrayOutputStream stream=new ByteArrayOutputStream();
            r.write(stream,3,m->{});
            String header="SIZE "+(s.large()?"100 mm,150 mm":"60.5 mm,40.1 mm")+"\r\nGAP "+(s.large()?"2":"0")
                    +" mm,0 mm\r\nDIRECTION 1,0\r\nREFERENCE 0,0\r\nCLS\r\nBITMAP 0,0,"+r.stride+","+s.rows()+",0,";
            String packet=new String(stream.toByteArray(),StandardCharsets.ISO_8859_1);
            require(packet.equals(header+new String(r.bits,StandardCharsets.ISO_8859_1)+"\r\nPRINT 1,3\r\n"),"TSPL framing");
            if(!s.large())for(int y=0;y<s.rows();y++)require((r.bits[y*r.stride+60]&15)==15,"white padding");
            stream.reset();
            try{r.write(stream,1,m->{throw new java.util.concurrent.CancellationException();});throw new AssertionError("cancel");}
            catch(java.util.concurrent.CancellationException expected){require(stream.size()==header.length(),"stop before PRINT");}
            try{new LabelSpec(s.model,s.maxWidth()+1,300,0,0,0,false);throw new AssertionError("width");}
            catch(IllegalArgumentException expected){}
            try{new LabelSpec(s.model,500,s.maxHeight()+1,0,0,0,false);throw new AssertionError("height");}
            catch(IllegalArgumentException expected){}
            LabelSpec wide=new LabelSpec(s.model,s.maxWidth(),s.maxHeight(),0,0,2,true);
            ThermalRaster extreme=ThermalRaster.render(pdf,0,wide,null,null);
            require(extreme.stride==(s.large()?108:72)&&extreme.bits.length==extreme.stride*wide.rows(),"print head limit");
        }
        android.graphics.Bitmap src=android.graphics.Bitmap.createBitmap(120,80,android.graphics.Bitmap.Config.ARGB_8888);
        src.eraseColor(Color.WHITE);
        Paint black=new Paint();
        new android.graphics.Canvas(src).drawRect(0,0,60,80,black);
        File photo=new File(dir,"label.png");
        try(FileOutputStream file=new FileOutputStream(photo)){src.compress(android.graphics.Bitmap.CompressFormat.PNG,100,file);}
        src.recycle();
        PhotoLayout layout=new PhotoLayout(photo);
        layout.crops.get(0).set(0,0,.5f,1);
        LabelSpec fill=new LabelSpec(second.model,500,300,0,0,1,true);
        android.graphics.Bitmap result=ThermalRaster.render(pdf,0,fill,layout,null).preview();
        require(result.getWidth()==400&&result.getHeight()==240&&result.getPixel(5,5)==Color.BLACK
                && result.getPixel(394,234)==Color.BLACK,"label photo crop without document margins");
        result.recycle();
        LabelSpec rotated=new LabelSpec(second.model,605,401,0,10,2,false);
        require(!Arrays.equals(ThermalRaster.render(pdf,0,rotated,null,null).bits,
                ThermalRaster.render(pdf,0,second,null,null).bits),"rotation");
    }

    private void catalogue() throws Exception {
        Map<String,String> txt = new HashMap<>();
        txt.put("ty","QA Printer"); txt.put("rp","custom/queue");
        for (String t : new String[]{"_ipp._tcp.","_ipps._tcp."}) {
            Printer p = PrinterSearch.advertised(t,"Device",LOCAL,631,txt);
            require(p.isIpp() && p.path.equals("/custom/queue") && !p.usable(),"queue");
        }
        txt.put("rp","print");
        txt.put("pdl","application/pdf, application/vnd.hp-pclxl");
        Printer p = PrinterSearch.advertised("_pdl-datastream._tcp.","Device",LOCAL,9100,txt);
        require(Printer.PCL6.equals(p.format) && Printer.load(p.json()).key().equals(p.key()),"saved PCL6");
        require(PrinterSearch.advertised("_printer._tcp","Device",LOCAL,515,txt).path.equals("print"),"LPD name");
        require(!PrinterSearch.advertised("_pdl-datastream._tcp","Unknown",LOCAL,9100,
                Collections.emptyMap()).usable(),"unknown language");
        require(!PrinterSearch.local(InetAddress.getByName(LOCAL)),"loopback advertisement rejected");
        String pin = new String(new char[64]).replace('\0','A');
        Printer secure = Printer.parseIpp("ipps://printer.local:631/ipp/print");
        Printer pinned = Printer.load(secure.trust(pin).json());
        require(pinned.certificate.equals(pin) && pinned.key().equals(secure.key()),"saved IPPS pin");
        require(Printer.load(pinned.trust("").json()).certificate.isEmpty(),"revoked IPPS pin");
        require(PrinterCertificate.readable(pin).replaceAll("\\s","").equals(pin),"full fingerprint shown");
        try { p.trust(pin); throw new AssertionError("RAW pin"); } catch (IllegalArgumentException expected) { }
        try { secure.trust("AAA"); throw new AssertionError("partial pin"); } catch (IllegalArgumentException expected) { }
        JSONObject legacy = secure.json();
        legacy.remove("certificateSha256");
        require(Printer.load(legacy).certificate.isEmpty(),"legacy queue uses system trust");
        for (String bad : new String[]{"ipp://example@printer.local/","ipp://printer.local:9100/",
                "ipp://printer.local/%0d%0a","ipps://printer.local/../print","ipp://p.local:65536/"}) {
            try { Printer.parseIpp(bad); throw new AssertionError("Invalid address accepted"); } catch (IllegalArgumentException expected) { }
        }
        for (String invalid : new String[]{"HTTP/1.1 302 Found\r\nLocation: http://example.invalid/\r\n\r\n",
                "HTTP/1.1 200 OK\r\nContent-Type: application/ipp\r\nContent-Length: 1073741824\r\n\r\n",
                "HTTP/1.1 200 OK\r\nContent-Type: application/ipp\r\nContent-Length: 5\r\n\r\n123"}) {
            try { IppClient.response(new ByteArrayInputStream(invalid.getBytes())); throw new AssertionError("invalid HTTP"); }
            catch (java.io.IOException expected) { }
        }
        require(Arrays.equals(DirectPrinter.parsePages("3,1-2,1",3),new int[]{0,1,2}),"page set");
        try { DirectPrinter.parsePages("4",3); throw new AssertionError("page overflow"); }
        catch (IllegalArgumentException expected) { }
        try { TextDocument.decode(new byte[]{1,0,1}); throw new AssertionError("binary text"); }
        catch (java.io.IOException expected) { }
    }

    private void releases() throws Exception {
        String digest = "sha256:" + new String(new char[64]).replace('\0','a');
        JSONObject mobile = new JSONObject().put("name","LAN-Print-Assistant-0.6.1-mobile.apk")
                .put("state","uploaded").put("digest",digest).put("size",2048).put("id",9);
        JSONObject compact = new JSONObject(mobile.toString()).put("id",10).put("name","LAN-Print-Assistant-0.6.1-arm64.apk");
        JSONArray assets = new JSONArray().put(mobile);
        JSONObject release = new JSONObject().put("draft",false).put("prerelease",false).put("tag_name","v0.6.1").put("assets",assets);
        require(GitHubReleases.parseRelease(release,true).assetId == 9,"fallback");
        assets.put(compact);
        require(GitHubReleases.parseRelease(release,true).assetId == 10,"compact preference");
        require(GitHubReleases.parseRelease(release,false).assetId == 9,"mobile preference");
        require(!GitHubReleases.parseRelease(release).newerThan("0.6.1"),"same version");
        require(GitHubReleases.parseRelease(release).newerThan("0.6.0"),"public upgrade");
        require(GitHubReleases.parseRelease(release).newerThan("0.3.0"),"upgrade");
        compact.put("digest","invalid");
        try { GitHubReleases.parseRelease(release,true); throw new AssertionError("invalid hash"); }
        catch (GitHubReleases.UpdateException expected) { }
        compact.put("digest",digest);
        assets.put(compact);
        try { GitHubReleases.parseRelease(release,true); throw new AssertionError("duplicate"); }
        catch (GitHubReleases.UpdateException expected) { }
    }

    private void ipp() throws Exception {
        for (String format : new String[]{Printer.PDF,Printer.PWG,Printer.URF,Printer.JPEG,Printer.PCL5,Printer.PCL6,Printer.PS}) {
            try (Fake printer = new Fake(format,"ok",false)) {
                boolean jpeg = Printer.JPEG.equals(format);
                String range = jpeg ? "2" : "1,3";
                Printer target = printer.identify();
                require(printer.jobs == 0 && target.color()==(!target.isPcl()&&!format.equals(Printer.PS))
                        && target.paper(0) && !target.paper(1) && target.side(1),"capabilities " + format);
                DirectPrinter.Result result = PrintRoute.print(pdf,target,options,range,2,"A4","long-edge",target.color(),m->{});
                require(result.state.equals("submitted_unconfirmed") && result.message.contains("123"),"submission " + format);
                require(printer.jobs == 1 && printer.queries == 2,"query vs print");
                require(printer.last != null && printer.last.length > 200 && printer.problem == null,"data");
                if (Printer.PS.equals(format)) require(printer.last[0]=='%',"IPP PostScript must not include PJL");
                Files.write(new File(dir,"job-"+Printer.language(format).replaceAll("[^A-Za-z0-9]","")+".bin").toPath(),printer.last);
            }
        }
        for (String action : new String[]{"lost","reject","swap","wrong-id","stopped","cancel","full","mono","binary"}) {
            String format = action.equals("binary") ? Printer.PWG : Printer.PDF;
            try (Fake printer = new Fake(format,action,false)) {
                Printer target = printer.identify();
                if (action.equals("stopped")) { require(!target.usable(),"offline advertised"); continue; }
                try {
                    DirectPrinter.Result result = PrintRoute.print(pdf,target,options,"",2,"A4","long-edge",
                            !action.equals("mono")&&!action.equals("binary"),msg->{
                                if (action.equals("cancel")) throw new java.util.concurrent.CancellationException();
                            });
                    if ("lost".equals(action) || "wrong-id".equals(action))
                        require(result.state.equals("result_unknown"),"unsafe retry");
                    else if ("reject".equals(action)) require(result.state.equals("rejected"),"rejection");
                    else if ("binary".equals(action)) Files.write(new File(dir,"mono.pwg").toPath(),printer.last);
                    else require(Arrays.equals(printer.last,Files.readAllBytes(pdf.toPath())),"unchanged complete content");
                    require(printer.jobs == 1,"one submission");
                } catch (Exception e) {
                    if (!"swap".equals(action) && !"cancel".equals(action)) throw e;
                    require(printer.jobs == 0,"changed/canceled target");
                }
            }
        }
    }

    private void raw() throws Exception {
        for (String format : Printer.RAW_FORMATS) {
            try (ServerSocket server = new ServerSocket(0,1,InetAddress.getByName(LOCAL))) {
                Printer p = new Printer(Printer.RAW,LOCAL,server.getLocalPort(),"","raw","",format,null,"");
                File output = new File(dir,Printer.PS.equals(format)?"raw.ps":Printer.PCL5.equals(format)?"raw5.pcl":"raw6.pcl");
                Thread thread = new Thread(() -> {
                    try (Socket s=server.accept()) { Files.copy(s.getInputStream(),output.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
                    catch (Exception e) { throw new RuntimeException(e); }
                });
                thread.start();
                DirectPrinter.Result result=PrintRoute.print(pdf,p,options,"2",2,"A4","long-edge",false,msg->{});
                thread.join(5000);
                require(result.state.equals("submitted_unconfirmed")&&output.length()>5000,"raw " + format);
            }
        }
    }

    private void lpd() throws Exception {
        try (ServerSocket server = new ServerSocket(0,1,InetAddress.getByName(LOCAL))) {
            Printer p = new Printer(Printer.LPD,LOCAL,server.getLocalPort(),"queue","LPD","",Printer.PCL5,null,"");
            AtomicInteger jobs = new AtomicInteger();
            Thread thread = new Thread(() -> {
                try (Socket s=server.accept()) {
                    InputStream in = s.getInputStream();
                    OutputStream out = s.getOutputStream();
                    require(readLine(in).equals("\002queue"),"queue");
                    out.write(0);
                    for (int i=0; i<2; i++) {
                        String cmd = readLine(in);
                        require(cmd.charAt(0)==2+i,"LPD order");
                        int n = Integer.parseInt(cmd.substring(1,cmd.indexOf(" ")));
                        out.write(0);
                        byte[] block = new byte[n];
                        new DataInputStream(in).readFully(block);
                        require(in.read()==0,"LPD data end");
                        if (i==1) { require(block[0]==27 && n>1000,"LPD content"); jobs.incrementAndGet(); }
                        out.write(0);
                    }
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            thread.start();
            DirectPrinter.Result result=PrintRoute.print(pdf,p,options,"1",1,"A4","simplex",false,msg->{});
            thread.join(5000);
            require(jobs.get()==1 && result.state.equals("submitted_unconfirmed"),"LPD");
        }
    }

    private static String readLine(InputStream input) throws Exception {
        StringBuilder s = new StringBuilder();
        for (;;) {
            int v=input.read();
            if (v < 0 || s.length() > 4096) throw new java.io.EOFException();
            if (v == 10) return s.toString();
            if (v != 13) s.append((char)v);
        }
    }

    private static void string(DataOutputStream d, int tag, String key, String value) throws Exception {
        d.write(tag); d.writeUTF(key); d.writeUTF(value);
    }

    private static void number(DataOutputStream d, int tag, String name, int value) throws Exception {
        d.write(tag); d.writeUTF(name); d.writeShort(4); d.writeInt(value);
    }

    private final class Fake implements AutoCloseable {
        final ServerSocket server;
        final Thread thread;
        final String format, action;
        volatile int queries, jobs;
        volatile byte[] last;
        volatile Throwable problem;
        Fake(String format,String action,boolean advertise) throws Exception {
            this.format=format;
            this.action=action;
            server=new ServerSocket(0,4,advertise ? null : InetAddress.getByName(LOCAL));
            thread = new Thread(() -> {
                while(!server.isClosed()) {
                    try (Socket client = server.accept()) { client.setSoTimeout(8000); serve(client); }
                    catch (Throwable t) { if (!server.isClosed()) { problem=t; break; } }
                }
            });
            thread.start();
        }

        Printer identify() throws Exception {
            return IppClient.identify(Printer.parseIpp("ipp://" + LOCAL + ":" + server.getLocalPort() + "/test"),options);
        }

        void serve(Socket s) throws Exception {
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            require(readLine(in).equals("POST /test HTTP/1.1"),"advertised queue");
            int len=0;
            for (String line; !(line=readLine(in)).isEmpty();) {
                if (line.startsWith("Content-Length: ")) len=Integer.parseInt(line.substring(16));
                require(!line.toLowerCase(java.util.Locale.ROOT).startsWith("authorization:"),"no authorization");
            }
            require(len>8 && len<40_000_000,"request length");
            byte[] data=new byte[len];
            new DataInputStream(in).readFully(data);
            ByteBuffer b=ByteBuffer.wrap(data);
            b.getShort();
            int op=b.getShort(), id=b.getInt();
            require(op==11 || op==2,"operation");
            boolean query=op==11;
            if (query) queries++; else jobs++;
            Map<String,String> headers=new HashMap<>();
            while (true) {
                int type=b.get() & 255;
                if (type==3) break;
                if (type<16) continue;
                byte[] key=new byte[b.getShort() & 65535];
                b.get(key);
                byte[] v=new byte[b.getShort() & 65535];
                b.get(v);
                if (key.length>0) headers.put(new String(key),type==0x21?String.valueOf(ByteBuffer.wrap(v).getInt()):new String(v));
            }
            if (query) require(!b.hasRemaining(),"unexpected document on query");
            else {
                require(format.equals(headers.get("document-format")),"format");
                boolean test="testPage".equals(action);
                require(test?!headers.containsKey("copies"):"2".equals(headers.get("copies")),"copies");
                require((test?"one-sided":"two-sided-long-edge").equals(headers.get("sides")),"sides");
                require(Printer.MEDIA[test?1:0].equals(headers.get("media")),"media");
                require("LAN Print".equals(headers.get("job-name")),"private filename");
                last=Arrays.copyOfRange(data,b.position(),len);
                if ("lost".equals(action)) return;
            }
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            DataOutputStream d=new DataOutputStream(body);
            d.writeShort(0x101);
            d.writeShort(!query && action.equals("reject")?0x040a:0);
            d.writeInt(!query && action.equals("wrong-id") ? id+1 : id);
            d.write(1);string(d,0x47,"attributes-charset","utf-8");
            if (query) {
                d.write(4);
                string(d,0x41,"printer-make-and-model","QA Network Model");
                string(d,0x45,"printer-uuid",queries>1 && action.equals("swap")?"urn:uuid:changed":"urn:uuid:synthetic");
                string(d,0x49,"document-format-supported",format);
                string(d,0x44,"media-supported",Printer.MEDIA["testPage".equals(action)?1:0]);
                string(d,0x44,"sides-supported","one-sided");
                string(d,0x44,"","two-sided-long-edge");
                string(d,0x44,"print-color-mode-supported","monochrome");
                string(d,0x44,"","color");
                d.write(0x22); d.writeUTF("color-supported"); d.writeShort(1); d.writeByte(1);
                d.write(0x33); d.writeUTF("copies-supported"); d.writeShort(8); d.writeInt(1); d.writeInt(9);
                number(d,0x23,"printer-state",action.equals("stopped")?5:3);
                number(d,0x23,"operations-supported",11);
                number(d,0x23,"",2);
                string(d,0x44,"pwg-raster-document-type-supported",action.equals("binary")?"black_1":"srgb_8");
                string(d,0x44,"pwg-raster-document-sheet-back","rotated");
                d.write(0x32);d.writeUTF("pwg-raster-document-resolution-supported");d.writeShort(9);
                d.writeInt(300);d.writeInt(300);d.write(3);
                string(d,0x44,"urf-supported","SRGB24");string(d,0x44,"","RS300");string(d,0x44,"","DM1");
            } else {
                d.write(2);number(d,0x21,"job-id",123);
            }
            d.write(3);
            byte[] result=body.toByteArray();
            if (query) {
                out.write(("HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 200 OK\r\nContent-Type: application/ipp\r\n"
                        + "Transfer-Encoding: chunked\r\n\r\n" + Integer.toHexString(result.length)+"\r\n").getBytes());
                out.write(result); out.write("\r\n0\r\n\r\n".getBytes());
            } else {
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/ipp\r\nContent-Length: " + result.length + "\r\n\r\n").getBytes());
                out.write(result);
            }
            out.flush();
        }

        @Override public void close() throws Exception {
            server.close();thread.join(5000);
            if (problem!=null) throw new AssertionError(problem);
        }
    }

    private void exerciseNsd() throws Exception {
        NsdManager nsd=context.getSystemService(NsdManager.class);
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch found = new CountDownLatch(1);
        final PrinterSearch[] watch = new PrinterSearch[1];
        try (Fake printer=new Fake(Printer.PDF,"ok",true)) {
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceType("_ipp._tcp.");
            info.setServiceName("Offline QA");
            info.setPort(printer.server.getLocalPort());
            info.setAttribute("rp","test");
            info.setAttribute("ty","QA Network Model");
            NsdManager.RegistrationListener reg = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo i) { registered.countDown(); }
                @Override public void onRegistrationFailed(NsdServiceInfo i,int e) { }
                @Override public void onServiceUnregistered(NsdServiceInfo i) { }
                @Override public void onUnregistrationFailed(NsdServiceInfo i,int e) { }
            };
            nsd.registerService(info,NsdManager.PROTOCOL_DNS_SD,reg);
            try {
                require(registered.await(12,TimeUnit.SECONDS),"No registration");
                runOnMainSync(()->{
                    watch[0]=new PrinterSearch(context,context.getSharedPreferences("probe",Context.MODE_PRIVATE),
                            new PrinterSearch.Listener() {
                                @Override public void networkChanged() { }
                                @Override public void changed() {
                                    for (Printer p:watch[0].list()) if (p.usable() && p.model.equals("QA Network Model")
                                            && p.port == printer.server.getLocalPort() && p.color() && p.side(1)) found.countDown();
                                }
                            });
                    watch[0].start();
                });
                require(found.await(20,TimeUnit.SECONDS),"Not found, " + watch[0].status() + ", queries " + printer.queries);
                require(printer.jobs==0 && printer.queries>=1,"no unsolicited printing");
            } finally {
                if (watch[0]!=null) runOnMainSync(()->watch[0].close());
                nsd.unregisterService(reg);
            }
        }
    }
}
