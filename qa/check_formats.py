"""Offline local preview tests with generated plain text, photos and a reference PDF."""
import unicodedata
import re
import time
from PIL import Image, ImageDraw
from reportlab.pdfgen import canvas
import pypdfium2 as pdfium
from check_office import app, nodes, out, run, screen

def assert_emulator():
    assert run("shell","getprop","ro.kernel.qemu") == "1"
    assert run("shell","settings","get","global","airplane_mode_on") == "1"
    assert run("shell","settings","get","global","wifi_on") == "0"

def register(path, mime):
    prefix = "content://media/external/file"
    remote = "/storage/emulated/0/Download/lanprint-qa/" + path.name
    run("shell","mkdir","-p",remote.rpartition("/")[0])
    run("push",str(path),remote)
    items = run("shell","content","query","--uri",prefix,"--projection","_id:_display_name")
    found = re.search(r"_id=(\d+), _display_name=" + re.escape(path.name) + r"(?:,|\s*$)",items,re.M)
    if found:
        addr = prefix + "/" + found.group(1)
    else:
        response = run("shell","content","insert","--uri",prefix,"--bind","_data:s:"+remote,
                       "--bind","_display_name:s:"+path.name,"--bind","mime_type:s:"+mime)
        registered = re.search(prefix+r"/\d+",response)
        if registered:
            addr = registered.group()
        else:
            items = run("shell","content","query","--uri",prefix,"--projection","_id:_display_name")
            found = re.search(r"_id=(\d+), _display_name=" + re.escape(path.name) + r"(?:,|\s*$)",items,re.M)
            assert found, "Failed to register " + path.name
            addr = prefix + "/" + found.group(1)
    run("shell","content","update","--uri",addr,"--bind","_size:l:"+str(path.stat().st_size))
    return addr

def show(path, mime):
    uri = register(path,mime)
    run("shell","am","start","-W","-n",app+"/.MainActivity","-a","android.intent.action.VIEW",
        "-d",uri,"-t",mime,"--grant-read-uri-permission")
    ready(path.name)

def ready(name):
    for _ in range(14):
        texts = [n.get("text") for n in nodes() if n.get("text")]
        if name in texts and any("本机预览已生成" in t for t in texts):
            return
        if any("本机预览已生成" in t for t in texts) and name not in texts:
            run("shell","input","swipe","500","370","500","1320","270")
        if any("失败" in t for t in texts):
            raise AssertionError(texts[:12])
        time.sleep(.5)
    raise AssertionError((name,texts[:12]))

def cached(prefix):
    files = run("shell","run-as",app,"ls","-t","cache").splitlines()
    result = next(n for n in files if n.startswith(prefix) and n.endswith(".pdf"))
    return run("exec-out","run-as",app,"cat","cache/"+result,binary=True)

def fixtures():
    src = out/"qa-reference.pdf"
    doc = canvas.Canvas(str(src),pagesize=(595,842))
    for i,channel in enumerate(["red","green","blue"]):
        doc.setFillColorRGB(i==0,i==1,i==2)
        doc.rect(70,80,440,650,fill=1,stroke=0)
        doc.setFillColorRGB(0,0,0)
        doc.drawString(40,760,"QA " + channel + " " + str(i+1))
        doc.showPage()
    doc.save()
    return src

def photos():
    img = Image.new("RGB",(800,400),"red")
    ImageDraw.Draw(img).rectangle([400,0,800,400],fill="blue")
    for ext,mime in [("png","image/png"),("jpg","image/jpeg"),("webp","image/webp"),("bmp","image/bmp")]:
        filename = out/("qa-orientation."+ext)
        if ext == "jpg":
            exif = Image.Exif()
            exif[274] = 6
            img.save(filename,exif=exif)
        else:
            img.save(filename)
        show(filename,mime)
        pdf = pdfium.PdfDocument(cached("lanprint-image-"))
        assert len(pdf)==1
        view = pdf[0].render(scale=0.6).to_pil()
        w,h = view.size
        assert (w < h) == (ext == "jpg")
        left = view.getpixel((w//2,h//4) if w<h else (w//4,h//2))
        right = view.getpixel((w//2,3*h//4) if w<h else (3*w//4,h//2))
        assert left[0]>210 and left[2]<30 and right[2]>210 and right[0]<30, (left,right)
        view.save(out/("photo-"+ext+".png"))
        pdf.close()
        print("PASS",ext,w,h)

def txt():
    for enc in ["utf-8-sig","gb18030","utf-16"]:
        filename = out/("qa-"+enc+".txt")
        body = "中文换行测试\r\n" + ("局域网打印助手" * 22) + "\r\n"
        body += "\n".join(f"Item-{i:03d} 中文测试" for i in range(145)) + "\fLAST-PAGE"
        filename.write_bytes(body.encode(enc))
        show(filename,"text/plain")
        raw = cached("lanprint-text-")
        (out/(enc+".pdf")).write_bytes(raw)
        pdf = pdfium.PdfDocument(raw)
        text = "".join(pdf[i].get_textpage().get_text_range() for i in range(len(pdf)))
        text = unicodedata.normalize("NFKC", text)
        assert "中文换行测试" in text and "LAST-PAGE" in text, repr(text[:40])
        assert all(text.count(f"Item-{i:03d}")==1 for i in range(145)), (enc,len(pdf),repr(text[-280:]))
        assert len(pdf) >= 4
        print("PASS",enc,len(pdf),"pages, all 145 lines and manual page break")
        pdf.close()
    run("shell","am","start","-W","-n",app+"/.MainActivity","-a","android.intent.action.SEND",
        "-t","text/plain","--es","android.intent.extra.TEXT","shared-plain-text")
    ready("分享的文字.txt")
    assert b"%PDF" in cached("lanprint-text-")[:20]
    print("PASS shared text")

if __name__ == "__main__":
    assert_emulator()
    txt()
    photos()
    src = fixtures()
    show(src,"application/pdf")
    assert cached("import-") == src.read_bytes()
    print("PASS reviewed three-page PDF")
    screen("reference-app")
