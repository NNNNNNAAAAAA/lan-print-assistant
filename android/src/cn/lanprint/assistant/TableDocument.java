package cn.lanprint.assistant;

import android.content.Context;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import java.io.*;
import java.nio.file.Files;
import java.util.*;

/** Literal spreadsheet values. Never run formulas or infer dates/numbers. */
final class TableDocument {
    static List<List<String>> parse(String body, char separator) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false, closed = false;
        int count = 0;
        for (int i=0; i<=body.length(); i++) {
            boolean end = i == body.length();
            char c = end ? '\n' : body.charAt(i);
            if (quoted) {
                if (end) throw new IOException("表格有未闭合的引号，请检查第 "+(rows.size()+1)+" 行。");
                if (c != '"') field.append(c);
                else if (i+1<body.length() && body.charAt(i+1)=='"') { field.append('"'); i++; }
                else { quoted = false; closed = true; }
            } else if (c == separator || c == '\n') {
                if (end && row.isEmpty() && field.length()==0 && !closed) break;
                if (++count>50000 || row.size()>=128 || rows.size()>=10000)
                    throw new IOException("表格过大，请拆分为 1 万行、128 列且 5 万个单元格以内。");
                row.add(field.toString().replace("\t","    "));
                field.setLength(0);
                closed = false;
                if (c == '\n') { rows.add(row); row = new ArrayList<>(); }
            } else if (closed) {
                if (c!=' ' && c!='\t') throw new IOException("表格引号后有其他内容，请检查分隔符。");
            } else if (c=='"' && field.length()==0) quoted = true;
            else field.append(c);
        }
        if (rows.isEmpty()) throw new IOException("表格没有内容。");
        return rows;
    }
    private final PdfDocument pdf = new PdfDocument();
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint plain = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint bold = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final List<List<String>> rows;
    private static final int PAD=5, EDGE=30;
    private final int width, height, columns;
    private int number;
    private int[] sizes;

    private TableDocument(List<List<String>> data) {
        rows = data;
        plain.setTextSize(10);
        bold.setTextSize(10);
        bold.setTypeface(Typeface.DEFAULT_BOLD);
        int n = 1;
        for (List<String> r : rows) n = Math.max(n,r.size());
        columns = n;
        width = columns > 5 ? 842 : 595;
        height = columns > 5 ? 595 : 842;
        pen.setStrokeWidth(.6f);
    }

    private class Row {
        final StaticLayout[] cells;
        int h=0;
        Row(List<String> values,int start, boolean header) throws IOException {
            cells=new StaticLayout[sizes.length];
            for(int i=0;i<cells.length;i++) {
                String s=start+i<values.size()?values.get(start+i):"";
                cells[i]=StaticLayout.Builder.obtain(s,0,s.length(),header?bold:plain,sizes[i]-2*PAD)
                      .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(true).build();
                h=Math.max(h,cells[i].getHeight()+PAD*2);
            }
            if(h>height-2*EDGE-24) throw new IOException("有单元格超过一页，请缩短内容后再打印。");
        }
        int draw(Canvas canvas,int top,boolean header) {
            int x=EDGE;
            for(int i=0;i<cells.length;i++) {
                if(header) {
                    pen.setStyle(Paint.Style.FILL); pen.setColor(0xffe6eeee);
                    canvas.drawRect(x,top,x+sizes[i],top+h,pen);
                }
                pen.setStyle(Paint.Style.STROKE); pen.setColor(0xff778488);
                canvas.drawRect(x,top,x+sizes[i],top+h,pen);
                canvas.save(); canvas.translate(x+PAD,top+PAD);
                cells[i].draw(canvas); canvas.restore();
                x+=sizes[i];
            }
            return top+h;
        }
    }

    private void render() throws IOException {
        int perPage = width==842 ? 9 : 5;
        int[] preferred = new int[columns];
        Arrays.fill(preferred,55);
        for(List<String> row:rows) for(int i=0;i<row.size();i++)
            preferred[i]=Math.max(preferred[i],(int)Math.min(360,Math.ceil(bold.measureText(row.get(i))) + 2*PAD+2));
        for(int start=0;start<columns;start+=perPage) {
            int n=Math.min(perPage,columns-start), usable=width-2*EDGE;
            int extra=0;
            for (int i=0;i<n;i++) extra+=preferred[start+i]-52;
            sizes=new int[n];
            int taken=0;
            for(int i=0;i<n;i++) {
                sizes[i]=i==n-1 ? usable-taken : 52+(usable-52*n)*(preferred[start+i]-52)/extra;
                taken+=sizes[i];
            }
            Row head=new Row(rows.get(0),start,true);
            int next=1;
            do {
                if (++number>500) throw new IOException("表格超过 500 页，请拆分。");
                PdfDocument.Page page=pdf.startPage(new PdfDocument.PageInfo.Builder(width,height,number).create());
                try {
                    Canvas c=page.getCanvas();
                    c.drawColor(Color.WHITE);
                    c.drawText("第 "+number+" 页     第 "+(start+1)+"–"+(start+n)+" 列 / 共 "+columns+" 列",EDGE,EDGE+8,plain);
                    int y=head.draw(c,EDGE+18,true);
                    int before=next;
                    while(next<rows.size()) {
                        Row r=new Row(rows.get(next),start,false);
                        if(y+r.h>height-EDGE) {
                            if(next==before) throw new IOException("表头和第 "+(next+1)+" 行合计超过一页，请缩短内容。");
                            break;
                        }
                        y=r.draw(c,y,false);
                        next++;
                    }
                } finally { pdf.finishPage(page); }
            } while(next<rows.size());
        }
    }

    static File prepare(Context context,File file,String ext) throws IOException {
        if(file.length()>TextDocument.LIMIT) throw new IOException("表格超过 2 MiB，请分段打印。");
        String body=TextDocument.decodeRaw(Files.readAllBytes(file.toPath()));
        TableDocument doc=new TableDocument(parse(body,ext.equals("tsv")?'\t':','));
        File output=null;
        boolean done=false;
        try {
            doc.render();
            output=File.createTempFile("lanprint-text-", ".pdf", context.getCacheDir());
            try(FileOutputStream out=new FileOutputStream(output)) { doc.pdf.writeTo(out); }
            done=true;
            return output;
        } finally { doc.pdf.close(); if(!done && output!=null) output.delete(); }
    }
}
