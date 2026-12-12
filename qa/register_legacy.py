from check_office import root, run, json, re
import hashlib
registry = root / "emulator-fixtures.json"
data = json.loads(registry.read_text(encoding="utf-8-sig"))
for ext, mime in (("doc","application/msword"),("xls","application/vnd.ms-excel"),("ppt","application/vnd.ms-powerpoint")):
    local = next((root/"legacy").glob("*."+ext))
    device = "/storage/emulated/0/Download/lanprint-qa/"+local.name
    run("push",str(local),device)
    run("shell","am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE","-d","file://"+device)
    query = run("shell","content","query","--uri","content://media/external/file","--projection","_id:_display_name")
    match = re.search(r"_id=(\d+), _display_name="+re.escape(local.name)+r"(?:,|$)",query,re.M)
    if match:
        uri = "content://media/external/file/"+match[1]
    else:
        created = run("shell","content","insert","--uri","content://media/external/file","--bind","_data:s:"+device,
                      "--bind","_display_name:s:"+local.name,"--bind","mime_type:s:"+mime)
        uri = re.search(r"content://media/external/file/\d+",created)[0]
    assert run("exec-out","content","read","--uri",uri,binary=True)==local.read_bytes()
    data["fixtures"] = [f for f in data["fixtures"] if f["filename"]!=local.name]
    data["fixtures"].append(dict(filename=local.name,mime=mime,uri=uri,device_path=device,sha256=hashlib.sha256(local.read_bytes()).hexdigest()))
    print(ext,uri)
registry.write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding="utf-8")
