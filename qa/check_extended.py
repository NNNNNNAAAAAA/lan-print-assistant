"""Import generated, non-sensitive samples on the isolated emulator. No physical printing."""
import sys
import unicodedata
import pypdfium2 as pdfium
from PIL import Image, ImageDraw
from check_formats import assert_emulator, show, cached, ready
from check_office import app, nodes, out, run, screen
from check_printers import tap, find

def inspect(name, mime, body, prefix="office-"):
    f = out / name
    f.write_bytes(body if isinstance(body,bytes) else body.encode("utf-8"))
    show(f,mime)
    raw = cached(prefix)
    (out / (name+".pdf")).write_bytes(raw)
    doc = pdfium.PdfDocument(raw)
    text = [unicodedata.normalize("NFKC",p.get_textpage().get_text_range()).replace("\r","") for p in doc]
    if name.endswith((".md",".markdown")):
        assert all(abs(page.get_width()-595)<1 and abs(page.get_height()-842)<1 for page in doc)
    print(name,len(doc),repr(text[0][:80]),flush=True)
    doc.close()
    return text

def markdown():
    example = """# 会议记录
## Tasks
- 项目计划
- **重点** 与 *斜体*

> 引用文字

![图例](https://example.invalid/sketch.png)

~~~python
print("HELLO")
""" + "X"*250 + """ENDCODE
~~~

| ID | 项目 |
|---|---|
""" + "".join("| %03d | item %d |\n"%(i,i) for i in range(1,111)) + "\n**THEEND**\n"
    pages=inspect("layout.md","text/markdown",example)
    text="".join(pages)
    assert "会议记录" in text and "THEEND" in text and "HELLO" in text and "ENDCODE" in text
    assert text.count("X")==250 and "~~~" not in text and "##" not in text and "**" not in text and "example.invalid" not in text
    assert len(pages)>2 and text.count("ID")>=2 and "110" in text
    screen("layout-md")
    assert "编码" in inspect("layout.markdown","application/octet-stream","# 编码\n".encode("gb18030"))[0]
    run("shell","am","start","-W","-n",app+"/.MainActivity","-a","android.intent.action.SEND",
        "-t","text/markdown","--es","android.intent.extra.TEXT","shared-markdown")
    ready("分享的文字.md")

def tables():
    body = '编号,名字,内容\n001,"A,B","line1\nline2"\n002,"a""b",=1+1\n'
    body += "".join(f"{i:03d},测试,Row-{i:03d}\r\n" for i in range(3,110))
    pages=inspect("quotes.csv","text/csv",body,"lanprint-text-")
    text="".join(pages)
    assert all("编号" in page for page in pages) and len(pages)>1
    assert all(t in text for t in ["001","A,B","line1","line2",'a"b',"=1+1","Row-109"])
    body = '\t'.join("Col%d"%i for i in range(12))+'\n'+'\t'.join("Val%d"%i for i in range(12))
    pages=inspect("wide.tsv","text/tab-separated-values",body.encode('utf-16'),"lanprint-text-")
    assert len(pages)==2 and "Val0" in "".join(pages[0].split()) and "Val11" in "".join(pages[1].split())
    assert "中文" in inspect("config.json","application/json",'{"title": "中文"}',"lanprint-text-")[0]
    assert "first" in inspect("test.log","application/octet-stream","first\nlast","lanprint-text-")[0]
    assert "literal" in inspect("code.py","text/plain","print('literal')","lanprint-text-")[0]
    assert "Hello" in inspect("text.rtf","application/rtf",r'{\rtf1\ansi\fs44 Hello \b world\b0\par sample}')[0]

def graphics():
    im=Image.new("RGB",(480,300),"red")
    ImageDraw.Draw(im).rectangle((250,0,480,300),fill="blue")
    for ext,mime in [("tiff","image/tiff"),("gif","image/gif"),("jfif","image/jpeg")]:
        f=out/("format."+ext)
        if ext=="jfif":
            im.save(f,"JPEG")
        else:
            im.save(f,save_all=True,append_images=[Image.new("RGB",im.size,"lime")])
        show(f,mime)
        pdf=pdfium.PdfDocument(cached("office-" if ext=="tiff" else "lanprint-image-"))
        assert len(pdf)==(2 if ext=="tiff" else 1)
        for i,page in enumerate(pdf):
            view=page.render(scale=0.6).to_pil()
            pixels=view.convert("RGB").getcolors(1000000)
            assert sum(n for n,p in pixels if p[i]>170 and p[2]<80 and p[1-i]<80)>300
        print("PASS",ext,len(pdf),flush=True)
        pdf.close()
    tap(find("裁剪、旋转与拼版  ·  每页 1 张"))
    tap(find("旋转"))
    screen("photo-rotate")
    tap(find("应用并预览"))
    ready("format.jfif")
    pdf=pdfium.PdfDocument(cached("lanprint-image-"))
    assert pdf[0].get_height()>pdf[0].get_width()
    pdf.close()
    tap(find("裁剪、旋转与拼版  ·  每页 1 张"))
    # On this fixed 720 x 1600 AVD, drag the lower-right corner above the blue half.
    find("应用并预览")
    run("shell","input","swipe","607","1071","590","560","600")
    screen("photo-cropped")
    tap(find("应用并预览"))
    ready("format.jfif")
    pdf=pdfium.PdfDocument(cached("lanprint-image-"))
    image=pdf[0].render(scale=.6).to_pil().convert("RGB")
    assert image.width>image.height
    assert sum(n for n,p in image.getcolors(1000000) if p[2]>180 and p[0]<50)<100
    pdf.close()
    print("PASS rotate and crop")
    d=[0,"SECTION",2,"HEADER",9,"$ACADVER",1,"AC1009",0,"ENDSEC",0,"SECTION",2,"ENTITIES"]
    d += [0,"LINE",8,0,10,0,20,0,30,0,11,120,21,80,31,0,0,"CIRCLE",8,0,10,60,20,40,30,0,40,18]
    d += [0,"TEXT",8,0,10,4,20,68,30,0,40,5,1,"PLATE",0,"ENDSEC",0,"EOF"]
    pages=inspect("drawing.dxf","application/dxf","\n".join(map(str,d))+"\n")
    assert "PLATE" in pages[0]
    assert any("不能按比例" in n.get("text","") for n in nodes())

if __name__=="__main__":
    assert_emulator()
    for test in (markdown,tables,graphics):
        if len(sys.argv)==1 or test.__name__ in sys.argv[1:]:
            test()
            print("PASS",test.__name__,flush=True)
