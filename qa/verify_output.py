"""Inspect the actual synthetic jobs captured by ProtocolProbe, without a printer."""
import io
import re
import struct
import sys
import subprocess
from pathlib import Path
from PIL import Image, ImageOps
import pypdfium2 as pdfium
from check_office import run, out, app

def get(name):
    data = run("exec-out","run-as",app,"cat","cache/protocol-qa/"+name,binary=True)
    (out/name).write_bytes(data)
    return data

def raster(data, apple, binary, n_pages, edited=False):
    f = io.BytesIO(data)
    if apple:
        assert f.read(8)==b"UNIRAST\0"
        assert int.from_bytes(f.read(4),"big")==n_pages
    else:
        assert f.read(4)==b"RaS2"
    for p in range(n_pages):
        if apple:
            h = f.read(32)
            w,ht,dpi = struct.unpack_from(">3I",h,12)
            assert h[:3] == bytes([24,1,3]) and dpi==300
        else:
            h = f.read(1796)
            assert h[:9] == b"PwgRaster"
            w,ht = struct.unpack_from(">2I",h,372)
            assert struct.unpack_from(">3I",h,272)==(1,300,300)
            assert struct.unpack_from(">I",h,400)==(3 if binary else 19,)
            transform = -1 if p%2 else 1
            assert struct.unpack_from(">Iii",h,452)==(n_pages,transform,transform)
            assert h[1732:].startswith(b"iso_a4_210x297mm")
        assert w==2480 and ht==3508
        channels = 1 if binary else 3
        total = (w+7)//8 if binary else w*3
        y = 0
        center = None
        while y<ht:
            repeats = f.read(1)[0]+1
            line = bytearray()
            while len(line)<total:
                op = f.read(1)[0]
                if op <= 127:
                    line += f.read(channels) * (op+1)
                else:
                    line += f.read(channels * (257-op))
            assert len(line)==total
            if y<=ht//2<y+repeats:
                center = line[3*(w//2):3*(w//2+1)] if not binary else line
                if edited and p==0:
                    assert line[3*(w//4):3*(w//4+1)] == b"\0\xff\xff"
                    assert line[3*(3*w//4):3*(3*w//4+1)] == b"\xff\0\0"
            if edited and p==0 and (y<=ht//3<y+repeats or y<=ht*2//3<y+repeats):
                assert line == b"\xff" * total, "cropped margin leaked into raster"
            y += repeats
        assert y==ht
        if binary:
            assert any(center) and center[0]==0, "black_1 expected on white background"
        elif edited:
            if p==1:
                assert center == b"\0\xff\0", "unmodified page 2"
        else:
            assert center == (b"\xff\0\0" if p==0 else b"\0\0\xff"), (p, center)
    assert f.read()==b""

def legacy(interpreter,name):
    get(name)
    prefix=out/(name+"-decoded")
    subprocess.run([str(interpreter),"-dNOPAUSE","-dBATCH","-sDEVICE=png16m","-r72",
                    "-sOutputFile="+str(prefix)+"-%d.png",str(out/name)],check=True)
    boxes=[]
    for i in [1,2,3]:
        img = Image.open(str(prefix)+f"-{i}.png").convert("L")
        rect = ImageOps.invert(img).getbbox()
        assert bool(rect)==(i!=2), (name,i,rect)
        if rect:
            x,y,r,b = rect
            assert abs((x+r)/2-img.width/2)<4, (name,rect,img.width)
            assert y>=30 and b<img.height-30
        boxes.append(rect)
    print("PASS",name,"duplex copies, centered content and blank separator",boxes)

def check_legacy_edit(img):
    w,h=img.size
    def avg(fx,fy):
        x,y=int(w*fx),int(h*fy)
        patch=img.crop((x-15,y-15,x+15,y+15))
        return sum(i*n for i,n in enumerate(patch.histogram()))/900
    left,right=avg(.25,.5),avg(.75,.5)
    assert left>right+40 and left<230 and right>15, (left,right)
    assert avg(.5,.3)>250 and avg(.5,.7)>250, "discarded black margins"


def edited_jobs(interpreter=None):
    pdf=pdfium.PdfDocument(get("edited-PDF.bin"))
    assert len(pdf)==2
    assert pdf[0].get_size()==(600,200) and pdf[1].get_size()==(500,400)
    assert pdf[1].render().to_pil().getpixel((100,100))[1]>240
    for img in (pdf[0].render().to_pil(), Image.open(io.BytesIO(get("edited-JPEG.bin")))):
        assert img.width==3*img.height
        left=img.getpixel((img.width//4,img.height//2))
        right=img.getpixel((3*img.width//4,img.height//2))
        assert left[0]<10 and min(left[1:])>245 and right[0]>245 and max(right[1:])<10
    pdf.close()
    raster(get("edited-PWGRaster.bin"),False,False,2,True)
    raster(get("edited-AirPrint.bin"),True,False,2,True)
    print("PASS edited PDF, JPEG, PWG and Apple Raster color order, white margins and unchanged second page")
    ps=get("edited-PostScript.bin")
    assert ps.count(b"\nshowpage\n")==2
    w,h=map(int,re.search(rb"/Width (\d+) /Height (\d+)",ps).groups())
    gray=ps.split(b">> image\n",1)[1].split(b">",1)[0]
    check_legacy_edit(Image.frombytes("L",(w,h),bytes.fromhex(gray.decode("ascii"))))
    print("PASS edited PostScript orientation and white margins")
    if interpreter:
        for language in ("PCL5","PCL6XL"):
            name="edited-"+language+".bin"
            get(name)
            path=out/("edited-"+language+".png")
            subprocess.run([str(interpreter),"-dNOPAUSE","-dBATCH","-sDEVICE=png16m","-r144",
                            "-dLastPage=1","-sOutputFile="+str(path),str(out/name)],check=True)
            check_legacy_edit(Image.open(path).convert("L"))
            print("PASS edited",language,"orientation and white margins")


def main():
    assert run("shell","getprop","ro.kernel.qemu")=="1"
    edited_jobs(Path(sys.argv[1]) if len(sys.argv)>1 else None)
    pdf=pdfium.PdfDocument(get("job-PDF.bin"))
    assert len(pdf)==2
    for i,channel in enumerate([0,2]):
        img=pdf[i].render(scale=0.5).to_pil()
        color=img.getpixel((140,180))
        assert color[channel]>220 and sum(color)<300
    pdf.close()
    img=Image.open(io.BytesIO(get("job-JPEG.bin")))
    assert img.getpixel((img.width//2,img.height//2))[1]>220
    print("PASS only pages 1,3 in PDF, page 2 in JPEG")
    raster(get("job-PWGRaster.bin"),False,False,2)
    raster(get("job-AirPrint.bin"),True,False,2)
    raster(get("mono.pwg"),False,True,3)
    print("PASS PWG sRGB, black_1 and Apple Raster headers, pixels, duplex and decoded page lengths")
    ps=get("raw.ps")
    assert ps.count(b"\nshowpage\n")==3 and b"%%Page: blank 2" in ps
    if len(sys.argv)>1:
        for name in ["raw5.pcl","raw6.pcl"]:
            legacy(Path(sys.argv[1]),name)

if __name__=="__main__":
    main()
