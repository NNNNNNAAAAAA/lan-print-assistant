"""Open synthetic samples on the offline QA emulator. Never submits a job."""
import json, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET
from pathlib import Path
from pypdf import PdfReader
from qa_paths import adb_path

root = Path(__file__).resolve().parent
os.environ["ANDROID_USER_HOME"] = str(root/"android-home")
adb = [adb_path(), "-s", "emulator-5584"]
app = "cn.lanprint.assistant"
out = root/"proof"
out.mkdir(exist_ok=True)
sys.stdout.reconfigure(encoding='utf-8')
def run(*args, binary=False):
    p = subprocess.run(adb+list(args),capture_output=True,timeout=40,check=True)
    return p.stdout if binary else p.stdout.decode("utf-8", errors="replace").strip()
def screen(name):
    (out/(name+".png")).write_bytes(run("exec-out","screencap","-p",binary=True))
def nodes():
    run("shell","uiautomator","dump","/sdcard/lanprint-check.xml")
    return list(ET.fromstring(run("shell","cat","/sdcard/lanprint-check.xml")).iter("node"))
def inspect(kind):
    index = json.loads((root/"emulator-fixtures.json").read_text(encoding="utf-8-sig"))
    fixture = next(f for f in index["fixtures"] if f["filename"].lower().endswith("."+kind))
    print(run("shell","am","start","-W","-n",app+"/.MainActivity","-a","android.intent.action.VIEW",
              "-d",fixture["uri"],"-t",fixture["mime"],"--grant-read-uri-permission"))
    start = time.monotonic()
    while True:
        ui = nodes()
        texts = [n.get("text") for n in ui if n.get("text")]
        if any("本机预览已生成" in t for t in texts) and fixture["filename"] in texts: break
        if time.monotonic()-start > 45 or any("失败" in t for t in texts): raise RuntimeError(texts[:12])
        time.sleep(.8)
    print(texts[:6])
    screen(kind+"-app")
    files = run("shell","run-as",app,"ls","-t","cache").splitlines()
    pdf = next(n for n in files if re.fullmatch(r"office-[a-zA-Z0-9_-]+\.pdf",n))
    raw = run("exec-out","run-as",app,"cat","cache/"+pdf,binary=True)
    path = out/(kind+".pdf")
    path.write_bytes(raw)
    pages = PdfReader(path).pages
    if kind in ["doc","xls","ppt"]:
        assert len(pages)>0
        print(kind,len(pages),repr(pages[0].extract_text()[:100]))
        subprocess.run(["pdftoppm","-scale-to","720","-f","1","-singlefile","-png",str(path),str(out/kind)],check=True)
        return
    assert len(pages)==2, len(pages)
    for i,p in enumerate(pages):
        body = p.extract_text()
        print(kind,i+1,p.mediabox.width,p.mediabox.height,repr(body[:150]))
        assert re.search(r"[\u4e00-\u9fff]",body), "Missing Chinese characters"
        assert "NOT_FOR_PRINT" not in body
        if kind=="xlsx" and i==0: assert "90" in body and "A1:F18" in body
        assert (p.mediabox.width > p.mediabox.height)==(kind=="pptx" or kind=="xlsx" and i==0)
    subprocess.run(["pdftoppm","-scale-to","820","-png",str(path),str(out/kind)],check=True)
    print("PASS",kind)
if __name__=="__main__":
    for kind in sys.argv[1:]: inspect(kind)
