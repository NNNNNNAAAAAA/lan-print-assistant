"""Include the verified Android LibreOfficeKit runtime and the selected CPU libraries."""
from pathlib import Path
import hashlib
import sys
import tarfile
import zipfile
import shutil

root = Path(__file__).resolve().parent
archive = root.parent / ".lanprint-deps" / "android_lok.tar.gz"
digest = "7491b8de5ed3a9b5c01d7812fe869612559342bd6c5355a219666f30ac3a1f4e"
with archive.open("rb") as file:
    if hashlib.file_digest(file, "sha256").hexdigest() != digest:
        raise SystemExit("Unexpected Android LibreOfficeKit archive")
apk, flavor = sys.argv[1:]
abis = {"arm64": ["arm64-v8a"], "mobile": ["arm64-v8a", "armeabi-v7a"],
        "qa": ["x86_64"], "all": ["arm64-v8a", "armeabi-v7a", "x86_64"]}[flavor]
with tarfile.open(archive, "r|gz") as src, zipfile.ZipFile(
        apk, "a", compression=zipfile.ZIP_DEFLATED, compresslevel=2 if flavor == "qa" else 9) as out:
    names = set(out.namelist())
    for member in src:
        parts = member.name.split("/")
        if not member.isfile() or any(not p or p.startswith(".") or "\\" in p for p in parts):
            continue
        if parts[0] in ("assets", "assets_strippedUI"):
            target = "assets/" + "/".join(parts[1:])
        elif len(parts) == 5 and parts[:3] == ["src", "main", "jni"] and parts[3] in abis and parts[4].endswith(".so"):
            target = "lib/" + "/".join(parts[3:])
        else:
            continue
        if target in names:
            raise SystemExit("Duplicate resource: " + target)
        names.add(target)
        with src.extractfile(member) as stream, out.open(target, "w") as dest:
            if target == "assets/share/registry/main.xcd":
                # Set defaults in the mobile registry, without changing source documents.
                data = stream.read()
                for key, old, new in (
                    (b"DisableMacrosExecution", b"<value>false</value>", b"<value>true</value>"),
                    (b"BlockUntrustedRefererLinks", b"<value>false</value>", b"<value>true</value>"),
                ):
                    marker = b'ns0:name="' + key + b'"'
                    if data.count(marker) != 1:
                        raise SystemExit("Unexpected Office registry entry")
                    start = data.index(marker)
                    stop = data.index(b"</prop>", start)
                    pos = data.index(old, start, stop)
                    data = data[:pos] + new + data[pos + len(old):]
                dest.write(data)
            else:
                shutil.copyfileobj(stream, dest, length=1024*1024)
    for path in ["assets/share/registry/main.xcd", "assets/unpack/program/offapi.rdb"] + ["lib/"+a+"/liblo-native-code.so" for a in abis]:
        if path not in names:
            raise SystemExit("Missing runtime dependency: " + path)
    license_path = "assets/licenses/LAN-Print-Assistant-MIT.txt"
    if license_path in names:
        raise SystemExit("Duplicate resource: " + license_path)
    out.writestr(license_path, (root / "LICENSE").read_bytes())
    for file in (root/"android/src/org/libreoffice/kit").glob("*.java"):
        out.write(file, "assets/licenses/sources/org/libreoffice/kit/" + file.name)
