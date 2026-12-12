"""Verify cache cleanup on the disposable offline emulator after check_printers.py."""
import re
import xml.etree.ElementTree as ET

from check_formats import assert_emulator
from check_office import app, out, run, screen
from check_printers import find, tap


def settings():
    data = run("shell", "run-as", app, "cat", "shared_prefs/lan_print.xml")
    return {entry.get("name"): entry.get("value", entry.text) for entry in ET.fromstring(data)}


def copies():
    files = run("shell", "run-as", app, "ls", "cache").splitlines()
    return {f for f in files if re.match(r"^(import-|office-|lanprint-(image|text|direct|pages|raster|system)-)", f)}


def main():
    assert_emulator()
    source = "/sdcard/Download/lanprint-qa/qa-reference.pdf"
    original = (out / "qa-reference.pdf").read_bytes()
    assert run("exec-out", "cat", source, binary=True) == original
    before = settings()
    assert "QA IPP Color" in before["printers_v4"]
    assert before.get("direct_jobs") and copies()
    run("shell", "am", "force-stop", app)
    run("shell", "am", "start", "-W", "-n", app + "/.MainActivity")
    tap(find("设置"))
    tap(find("打印偏好与超时", True))
    find("打印时保持屏幕亮起")
    screen("preferences")
    tap(find("恢复默认"))
    tap(find("保存"))
    find("已保存打印偏好")
    saved = settings()
    assert [saved[k] for k in ("scan_sec", "connect_sec", "query_sec", "transfer_sec")] == ["15", "5", "8", "120"]
    assert (saved["stay_lit"], saved["result_dialog"], saved["small_bands"]) == ("true", "true", "false")
    tap(find("清理文档与任务记录", True))
    find("清理本机打印数据？")
    screen("cleanup-confirm")
    tap(find("取消"))
    assert settings()["direct_jobs"] == before["direct_jobs"] and copies()
    tap(find("清理文档与任务记录", True))
    tap(find("清理"))
    find("已清理文档副本和任务列表", wait=5)
    after = settings()
    assert not copies()
    assert {"service_jobs", "direct_jobs", "pages"}.isdisjoint(after)
    for k in ("active_v4", "printers_v4", "use_color", "duplex", "scan_sec", "stay_lit"):
        assert after[k] == saved[k]
    assert run("exec-out", "cat", source, binary=True) == original
    tap(find("任务"))
    find("还没有记录。应用内打印和系统打印的记录都会显示在这里。")
    screen("cleanup-complete")
    print("PASS preferences, cancellation, local cleanup, preserved printers and original PDF")


if __name__ == "__main__":
    main()
