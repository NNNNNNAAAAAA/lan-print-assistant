"""Emulator UI: add a verified IPP printer, print one page, check the system chooser."""
import io
import re
import struct
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pypdfium2 as pdfium
from check_formats import assert_emulator, cached, fixtures, show
from check_office import app, nodes, run, screen, out

PORT = 19187
LOCAL = "127.0.0.1"
ADDRESS = f"{LOCAL}:{PORT}"
CAPTURES = []
queries = []

def attr(tag, name, value):
    if isinstance(value, str):
        value = value.encode()
    return bytes([tag])+struct.pack(">H",len(name))+name.encode()+struct.pack(">H",len(value))+value

class Receiver(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass
    def do_POST(self):
        assert self.path == "/ipp/print"
        data = self.rfile.read(int(self.headers["Content-Length"]))
        assert not self.headers.get("Authorization")
        op = struct.unpack_from(">H",data,2)[0]
        body = b"\x01\x01\0\0"+data[4:8]+b"\x01"+attr(0x47,"attributes-charset","utf-8")
        if op == 11:
            assert b"%PDF" not in data
            queries.append(op)
            body += b"\x04"+attr(0x41,"printer-make-and-model","QA IPP Color")
            body += attr(0x45,"printer-uuid","urn:uuid:qa-device")
            body += attr(0x49,"document-format-supported","application/pdf")
            body += attr(0x44,"media-supported","iso_a4_210x297mm")
            body += attr(0x44,"sides-supported","one-sided")+attr(0x44,"","two-sided-long-edge")
            body += attr(0x44,"print-color-mode-supported","monochrome")+attr(0x44,"","color")
            body += attr(0x33,"copies-supported",struct.pack(">ii",1,5))
        else:
            assert op == 2 and b"%PDF" in data
            CAPTURES.append(data)
            body += b"\x02"+attr(0x21,"job-id",struct.pack(">i",425))
        self.send_response(200)
        self.send_header("Content-Type","application/ipp")
        self.send_header("Content-Length",str(len(body)+1))
        self.end_headers()
        self.wfile.write(body+b"\x03")

def tap(node):
    x,y,r,b = [int(x) for x in re.findall(r"\d+", node.get("bounds"))]
    assert 0<=x<r<=720 and 0<=y<b<=1600
    run("shell","input","tap",str((x+r)//2),str((y+b)//2))
    time.sleep(.25)

def swipe():
    run("shell","input","swipe","490","1290","490","595","350")

def find(text, scroll=False, wait=2):
    for _ in range(9 if scroll else wait):
        ui=nodes()
        for n in ui:
            if text in (n.get("text"), n.get("content-desc")) and n.get("enabled")=="true":
                return n
        if scroll:
            swipe()
    screen("missing-ui")
    raise AssertionError((text,[n.get("text") for n in ui if n.get("text")][:18]))

def field(index, text):
    fields = [n for n in nodes() if n.get("class")=="android.widget.EditText"]
    if not fields or int(re.findall(r"\d+", fields[index].get("bounds"))[1]) > 1200:
        swipe()
        fields = [n for n in nodes() if n.get("class")=="android.widget.EditText"]
    tap(fields[index])
    run("shell","input","keyevent","KEYCODE_MOVE_END")
    run("shell","input","keyevent",*(["KEYCODE_DEL"]*32))
    run("shell","input","text",text)
    run("shell","input","keyevent","KEYCODE_BACK")

def approve():
    checkbox = find("已检查预览，确认排版和打印范围", True)
    if checkbox.get("checked")!="true":
        tap(checkbox)

def main():
    assert_emulator()
    with ThreadingHTTPServer((LOCAL,PORT),Receiver) as server:
        threading.Thread(target=server.serve_forever,daemon=True).start()
        run("reverse",f"tcp:{PORT}",f"tcp:{PORT}")
        try:
            run("shell","am","force-stop",app)
            run("shell","am","start","-W","-n",app+"/.MainActivity")
            tap(find("管理打印机"))
            screen("manage")
            tap(find("手动添加"))
            field(0,ADDRESS)
            screen("manual")
            tap(find("识别并保存"))
            find("QA IPP Color",wait=5)
            assert queries and not CAPTURES
            show(fixtures(),"application/pdf")
            approve()
            tap(find("打印设置",True))
            find("页码（留空打印全部）",True)
            field(0,"2")
            # Saved color and duplex choices persist between emulator runs.
            find("确认并打印",True)
            if not any(n.get("text")=="彩色" for n in nodes()):
                tap(find("黑白"))
                tap(find("彩色"))
            if not any(n.get("text")=="双面 · 长边翻转" for n in nodes()):
                tap(find("单面"))
                tap(find("双面 · 长边翻转"))
            screen("settings-ipp")
            tap(find("确认并打印",True))
            ui = nodes()
            message = next(n.get("text") for n in ui if "页码：" in n.get("text",""))
            assert "QA IPP Color" in message and ADDRESS+"/ipp/print" in message and "页码：2" in message
            assert "双面 · 长边翻转 · 彩色" in message and not CAPTURES, message
            screen("ipp-confirm")
            button = next(n for n in ui if n.get("resource-id")=="android:id/button1" and n.get("text")=="打印")
            tap(button)
            find("知道了",wait=6)
            assert len(CAPTURES)==1 and len(queries)==2
            data=CAPTURES[0]
            assert b"two-sided-long-edge" in data and attr(0x44,"print-color-mode","color") in data
            pdf=pdfium.PdfDocument(data[data.index(b"%PDF"):])
            assert len(pdf)==1
            color=pdf[0].render(scale=.5).to_pil().getpixel((140,180))
            assert color[1]>200 and color[0]<20 and color[2]<20
            screen("ipp-result")
            tap(find("知道了"))
            print("PASS IPP manual detection, selection, approval, only green page 2 and one job")
            # Use all pages so a shortcut copying the unedited PDF would be detected.
            show(fixtures(),"application/pdf")
            tap(find("下一页"))
            tap(find("裁切与旋转"))
            tap(find("右转"))
            tap(find("应用并预览"))
            find("第 2 页 · 旋转 90°")
            approve()
            tap(find("使用系统打印",True))
            for _ in range(6):
                ui = nodes()
                if any("printspooler" in n.get("package","") for n in ui):
                    break
            else:
                raise AssertionError("Android print spooler did not open")
            screen("system-chooser")
            snapshot=pdfium.PdfDocument(cached("lanprint-pages-"))
            assert len(snapshot)==3
            assert [snapshot[i].get_size() for i in range(3)]==[(595,842),(842,595),(595,842)]
            for i in range(3):
                color=snapshot[i].render().to_pil().getpixel((290,280))
                assert color[i]>220 and sum(color)<300
            snapshot.close()
            run("shell","input","keyevent","KEYCODE_BACK")
            assert len(CAPTURES)==1
            print("PASS Android print chooser received all three pages with only page 2 rotated, canceled without another submission")
        finally:
            run("reverse","--remove",f"tcp:{PORT}")
            server.shutdown()

if __name__=="__main__":
    main()
