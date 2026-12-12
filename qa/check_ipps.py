"""Check manual IPPS trust with fresh test certificates on the isolated emulator only."""
import datetime
import ipaddress
import json
import re
import ssl
import tempfile
import threading
import xml.etree.ElementTree as ET
from pathlib import Path

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID

from check_office import run, app, nodes, out, screen
from check_printers import (
    Receiver, ThreadingHTTPServer, assert_emulator, CAPTURES, queries, approve, tap, field, find,
)
from check_formats import show, fixtures

HOST = "127.0.0.1"
PORT = 19191
URL = f"ipps://{HOST}:{PORT}/ipp/print"


class EncryptedReceiver(ThreadingHTTPServer):
    context = None

    def get_request(self):
        connection, address = super().get_request()
        connection.settimeout(8)
        try:
            return self.context.wrap_socket(connection, server_side=True), address
        except Exception:
            connection.close()
            raise


def certificates(path, now, label, expired):
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, label)])
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
            .public_key(key.public_key()).serial_number(x509.random_serial_number())
            .not_valid_before(now - datetime.timedelta(days=2))
            .not_valid_after(now + datetime.timedelta(days=-1 if expired else 1))
            .add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address(HOST))]), critical=False)
            .sign(key, hashes.SHA256()))
    file = path / (label + ".pem")
    file.write_bytes(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                       serialization.NoEncryption()) + cert.public_bytes(serialization.Encoding.PEM))
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(file)
    return context, cert.fingerprint(hashes.SHA256()).hex().upper()


def saved():
    prefs = ET.fromstring(run("shell", "run-as", app, "cat", "shared_prefs/lan_print.xml"))
    collection = json.loads(prefs.find("string[@name='printers_v4']").text)
    entry = next((p for p in collection if p["protocol"] == "ipps" and p["host"] == HOST and p["port"] == PORT), None)
    return entry.get("certificateSha256", "") if entry else ""


def restart():
    run("shell", "am", "force-stop", app)
    run("shell", "am", "start", "-W", "-n", app + "/.MainActivity")


def manual():
    tap(find("管理打印机"))
    tap(find("手动添加"))
    field(0, URL)
    tap(find("识别并保存"))


def review(pin, changed=False):
    find("打印机证书已变更" if changed else "核对打印机证书", wait=6)
    ui = nodes()
    assert any(re.sub(r"\s+", "", n.get("text", "")) == pin for n in ui)
    if not changed:
        assert any("已过期" in n.get("text", "") for n in ui)
    accept = next(n for n in ui if n.get("text") == "仅信任这台打印机")
    assert accept.get("enabled") == "false"
    screen("ipps-changed" if changed else "ipps-review")


def accept():
    tap(find("我已核对完整指纹", True))
    tap(find("仅信任这台打印机"))


def submit():
    src = fixtures()
    show(src, "application/pdf")
    approve()
    tap(find("确认并打印", True))
    ui = nodes()
    assert any(URL.split("://")[1] in n.get("text", "") and "已保存的证书指纹" in n.get("text", "") for n in ui)
    button = next(n for n in ui if n.get("resource-id") == "android:id/button1" and n.get("text") == "打印")
    tap(button)
    for _ in range(8):
        ui = nodes()
        close = next((n for n in ui if n.get("text") == "知道了"), None)
        if close is not None:
            tap(close)
            break
        if any(n.get("text") == "打印任务" for n in ui):
            break
    find("打印任务")
    return src.read_bytes()


def main():
    assert_emulator()
    now = datetime.datetime.fromtimestamp(int(run("shell", "date", "+%s")), tz=datetime.timezone.utc)
    if saved():
        restart()
        tap(find("管理打印机"))
        tap(find("管理证书", True))
        find(URL)
        tap(find("取消信任"))
        assert not saved()
    with tempfile.TemporaryDirectory(dir=out) as folder, EncryptedReceiver((HOST, PORT), Receiver) as server:
        first, pin1 = certificates(Path(folder), now, "qa-first", True)
        second, pin2 = certificates(Path(folder), now, "qa-second", False)
        server.context = first
        threading.Thread(target=server.serve_forever, daemon=True).start()
        run("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
        try:
            restart()
            manual()
            review(pin1)
            tap(find("取消"))
            find("手动添加打印机")
            assert not saved() and not queries and not CAPTURES
            print("PASS untrusted IPPS inspection and cancellation send no IPP data")
            tap(find("识别并保存"))
            review(pin1)
            accept()
            find("QA IPP Color", wait=6)
            assert saved() == pin1 and len(queries) == 1 and not CAPTURES
            print("PASS expired self-signed certificate, exact local pin, capability query only")
            restart()
            original = submit()
            assert len(queries) == 2 and len(CAPTURES) == 1 and CAPTURES[0].endswith(original)
            assert URL.encode() in CAPTURES[0]
            print("PASS pinned IPPS after restart, exactly one verified PDF")
            server.context = second
            submit()
            assert len(queries) == 2 and len(CAPTURES) == 1 and saved() == pin1
            assert any("证书已更换" in n.get("text", "") for n in nodes())
            print("PASS rotation stopped before querying or submitting")
            tap(find("设置"))
            tap(find("管理打印机"))
            tap(find("管理证书", True))
            tap(find("重新核对"))
            tap(find("识别并保存"))
            review(pin2, True)
            accept()
            find("已选择 QA IPP Color", wait=6)
            assert len(queries) == 3 and saved() == pin2 and len(CAPTURES) == 1
            tap(find("管理打印机"))
            tap(find("管理证书", True))
            tap(find("取消信任"))
            find("管理打印机")
            assert not saved()
            tap(find("关闭"))
            restart()
            manual()
            find("核对打印机证书", wait=5)
            tap(find("取消"))
            assert len(queries) == 3 and len(CAPTURES) == 1 and not saved()
            print("PASS explicit reapproval and revocation without another submission")
        finally:
            run("reverse", "--remove", f"tcp:{PORT}")
            server.shutdown()


if __name__ == "__main__":
    main()
