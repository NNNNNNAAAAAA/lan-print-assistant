"""One-shot no-paper UI QA: emulator-5584 -> adb reverse -> 127.0.0.1 sink."""
import hashlib
import json
import os
import re
import socket
import subprocess
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from qa_paths import adb_path

ROOT = Path(__file__).resolve().parent
ADB = adb_path()
PORT = 19186
TARGET = "127.0.0.1:19186"
ENV = dict(os.environ, ANDROID_USER_HOME=str(ROOT / "android-home"))
REPORT = {"synthetic_only": True, "serial": "emulator-5584", "target": TARGET,
          "real_printer_contacted": False, "physical_output_claimed": False}


def adb(*args):
    result = subprocess.run([ADB, "-s", "emulator-5584", *map(str, args)],
                            capture_output=True, timeout=30, env=ENV)
    if result.returncode:
        raise RuntimeError(result.stderr.decode("utf-8", "replace"))
    return result.stdout.decode("utf-8", "replace").strip()


def ui():
    adb("shell", "uiautomator", "dump", "/sdcard/lanprint-mock-ui.xml")
    text = adb("shell", "cat", "/sdcard/lanprint-mock-ui.xml")
    return text, list(ET.fromstring(text).iter("node"))


def tap(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
    assert 0 <= x1 < x2 <= 720 and 0 <= y1 < y2 <= 1600
    adb("shell", "input", "tap", (x1 + x2) // 2, (y1 + y2) // 2)


def find(text, scroll=False):
    for attempt in range(10 if scroll else 1):
        xml, nodes = ui()
        found = [n for n in nodes if n.get("text") == text and n.get("enabled") == "true"]
        if found:
            return found[0]
        if scroll:
            adb("shell", "input", "swipe", 360, 1270, 360, 450, 300)
    raise AssertionError("UI element missing: " + text)


def set_field(node, value):
    current = node.get("text", "")
    tap(node)
    adb("shell", "input", "keyevent", "KEYCODE_MOVE_END")
    if current:
        adb("shell", "input", "keyevent", *(["KEYCODE_DEL"] * len(current)))
    adb("shell", "input", "text", value)


def main():
    assert adb("shell", "settings", "get", "global", "airplane_mode_on") == "1"
    assert adb("shell", "settings", "get", "global", "wifi_on") == "0"
    assert adb("shell", "getprop", "ro.kernel.qemu") == "1"
    listener = socket.socket()
    listener.bind(("127.0.0.1", PORT))
    listener.listen(4)
    listener.settimeout(1)
    stop = threading.Event()
    received = threading.Event()
    captured = []
    empty_connections = []
    failures = []

    def receive():
        try:
            while not stop.is_set():
                try:
                    connection, peer = listener.accept()
                except socket.timeout:
                    continue
                with connection:
                    connection.settimeout(30)
                    chunks, size = [], 0
                    while True:
                        chunk = connection.recv(65536)
                        if not chunk:
                            break
                        chunks.append(chunk)
                        size += len(chunk)
                        if size > 64 * 1024 * 1024:
                            raise AssertionError("Unexpected oversized synthetic job")
                if size:
                    captured.append(b"".join(chunks))
                    received.set()
                    return
                empty_connections.append(peer[0])
        except Exception as error:
            if not stop.is_set():
                failures.append(str(error))
                received.set()

    receiver = threading.Thread(target=receive, daemon=True)
    receiver.start()
    try:
        adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
        tap(find("设置"))
        tap(find("HP 1320N 专用连接", scroll=True))
        _, nodes = ui()
        fields = [n for n in nodes if n.get("class") == "android.widget.EditText"]
        assert len(fields) == 2
        set_field(fields[0], "127.0.0.1")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        _, nodes = ui()
        fields = [n for n in nodes if n.get("class") == "android.widget.EditText"]
        set_field(fields[1], str(PORT))
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        xml, nodes = ui()
        inputs = [n.get("text") for n in nodes if n.get("class") == "android.widget.EditText"]
        assert inputs == ["127.0.0.1", str(PORT)], inputs
        (ROOT / "mock-loopback-settings.xml").write_text(xml, encoding="utf-8")
        tap(find("保存并测试连接"))
        time.sleep(1)
        tap(find("打印"))
        checkbox = find("已检查预览，确认排版和打印范围", scroll=True)
        if checkbox.get("checked") != "true":
            tap(checkbox)
        tap(find("确认并打印", scroll=True))
        xml, nodes = ui()
        assert any(n.get("text") == "直连打印？" for n in nodes)
        messages = [n.get("text", "") for n in nodes]
        details = next(text for text in messages if "qa-two-slides.pptx" in text and "页码：" in text)
        assert "\n127.0.0.1:19186\n" in details, details
        assert "全部 2 页" in details and "份数：1" in details, details
        assert not captured, "A print job was received before final confirmation"
        (ROOT / "mock-final-confirmation.xml").write_text(xml, encoding="utf-8")
        REPORT["exact_loopback_confirmed_before_submission"] = True
        REPORT["pre_submission_ui_message"] = details
        buttons = [n for n in nodes if n.get("resource-id") == "android:id/button1"]
        assert len(buttons) == 1 and buttons[0].get("text") == "打印"
        tap(buttons[0])
        assert received.wait(120), "No mock job received within 120s"
        assert not failures, failures
        assert len(captured) == 1
        payload = captured[0]
        (ROOT / "mock-captured-job.ps").write_bytes(payload)
        assert payload.startswith(b"\x1b%-12345X@PJL JOB")
        assert b"@PJL ENTER LANGUAGE = POSTSCRIPT\r\n%!PS-Adobe-3.0\n" in payload
        assert re.search(rb"(?m)^%%Pages: 2$", payload)
        assert payload.endswith(b"\x1b%-12345X") and b"@PJL EOJ" in payload
        images = re.findall(rb"/Width (\d+) /Height (\d+).*? >> image\n([0-9a-f\n]+)>\ngrestore\nshowpage\n", payload, re.S)
        assert len(images) == 2
        raster_reports = []
        for width, height, encoded in images:
            width, height = int(width), int(height)
            decoded = bytes.fromhex(encoded.decode("ascii"))
            assert len(decoded) == width * height
            assert min(decoded) < 200 and max(decoded) == 255
            raster_reports.append({"width": width, "height": height, "samples": len(decoded),
                                   "gray_min": min(decoded), "gray_max": max(decoded)})
        state_xml = ""
        for attempt in range(12):
            state_xml, nodes = ui()
            dismissed = next((n for n in nodes if n.get("text") == "知道了"), None)
            if dismissed is not None:
                tap(dismissed)
                continue
            if any(n.get("text") == "数据已发送 · 出纸待确认" for n in nodes):
                break
            time.sleep(.5)
        else:
            raise AssertionError("Missing submitted_unconfirmed UI state")
        assert not any(n.get("text") == "用户已确认出纸" for n in nodes)
        (ROOT / "mock-post-send-state.xml").write_text(state_xml, encoding="utf-8")
        REPORT.update({"state": "submitted_unconfirmed", "bytes": len(payload),
                       "sha256": hashlib.sha256(payload).hexdigest(), "pages": 2,
                       "rasters": raster_reports, "port_probe_connections_without_bytes": len(empty_connections),
                       "airplane_mode_still_on": adb("shell", "settings", "get", "global", "airplane_mode_on") == "1",
                       "wifi_still_off": adb("shell", "settings", "get", "global", "wifi_on") == "0",
                       "passed": True})
    finally:
        try:
            adb("reverse", "--remove", f"tcp:{PORT}")
            REPORT["adb_reverse_removed"] = True
        finally:
            stop.set()
            listener.close()
            receiver.join(3)
    (ROOT / "mock-print-report.json").write_text(json.dumps(REPORT, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(REPORT, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
