"""Verify navigation, preview and review reset against the synthetic slide deck."""
from check_office import run, nodes, screen, re, time

def tap(element):
    a,b,c,d = [int(x) for x in re.findall(r"\d+",element.get("bounds"))]
    run("shell","input","tap",str((a+c)//2),str((b+d)//2))
    time.sleep(.5)

def find(text):
    for node in nodes():
        if node.get("text")==text and node.get("enabled")=="true":
            return node
    raise AssertionError("Missing or unavailable "+text)

assert run("shell","settings","get","global","airplane_mode_on")=="1"
assert find("qa-two-slides.pptx") is not None
run("shell","input","swipe","400","1310","400","352","425")
review = "已检查预览，确认排版和打印范围"
assert find(review).get("checked")=="false"
tap(find(review))
assert find(review).get("checked")=="true"
tap(find("下一页"))
assert find("2 / 2") is not None
assert find(review).get("checked")=="false"
tap(find("全屏放大"))
assert find("可双指缩放到 6 倍，拖动查看细节") is not None
screen("pptx-fullscreen")
tap(find("关闭"))
assert find(review).get("checked")=="false"
print("PASS: preview ready, page change clears approval, fullscreen and close work; no print action")
