"""Exercise page editing with synthetic files on the isolated 720 x 1600 AVD."""
import re
from check_formats import assert_emulator, cached, fixtures, show
from check_office import nodes, run, screen
from check_printers import approve, find, tap

REVIEW = "已检查预览，确认排版和打印范围"


def selection():
    return next(n for n in nodes() if n.get("content-desc", "").startswith("裁切选区"))


def drag_crop(width, height, start, end):
    """Use normalized coordinates inside the unzoomed page, independent of the toolbar."""
    x, y, r, b = map(int, re.findall(r"\d+", selection().get("bounds")))
    scale = min((r - x - 144) / width, (b - y - 80) / height)  # 36 dp sides, 20 dp vertical
    def point(fx, fy):
        return [str(round((x+r)/2 + (fx-.5)*scale*width)),
                str(round((y+b)/2 + (fy-.5)*scale*height))]
    run("shell", "input", "swipe", *point(*start), *point(*end), "500")


def check():
    assert_emulator()
    source = fixtures()
    original = source.read_bytes()
    show(source, "application/pdf")
    approve()
    tap(find("裁切与旋转"))
    tap(find("右转"))
    tap(find("取消编辑"))
    assert find(REVIEW).get("checked") == "true"

    tap(find("裁切与旋转"))
    find("左转")
    drag_crop(595, 842, (0, 0), (.1, .2))
    drag_crop(595, 842, (1, .6), (.9, .6))
    drag_crop(595, 842, (.5, .6), (.55, .51))
    assert "保留宽度 80%，高度 80%" in selection().get("content-desc")
    tap(find("右转"))
    find("第 1 页  ·  90°")
    screen("edit-document")
    tap(find("应用并预览"))
    assert find(REVIEW).get("checked") == "false"
    find("第 1 页 · 已裁切 · 旋转 90°")
    assert not any(n.get("enabled") == "true" and n.get("text") in ("确认并打印", "使用系统打印")
                   for n in nodes())
    tap(find("下一页"))
    find("2 / 3")
    assert not any("已裁切" in n.get("text", "") for n in nodes())
    tap(find("上一页"))
    tap(find("裁切与旋转"))
    find("还原")
    assert "旋转 90 度，保留宽度 80%，高度 80%" in selection().get("content-desc")
    tap(find("左转"))
    tap(find("应用到全部 3 页"))
    tap(find("应用并预览"))
    tap(find("下一页"))
    find("第 2 页 · 已裁切")
    tap(find("裁切与旋转"))
    tap(find("还原"))
    tap(find("应用并预览"))
    assert not any("已裁切" in n.get("text", "") for n in nodes())
    tap(find("下一页"))
    find("第 3 页 · 已裁切")
    tap(find("裁切与旋转"))
    tap(find("还原"))
    tap(find("应用到全部 3 页"))
    tap(find("应用并预览"))
    tap(find("上一页"))
    tap(find("上一页"))
    assert not any("已裁切" in n.get("text", "") for n in nodes())
    assert cached("import-") == original and source.read_bytes() == original
    print("PASS draft cancel, corner, edge, move, rotation, review gate, current/all, undo, original PDF")


if __name__ == "__main__":
    check()
