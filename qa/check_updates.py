"""Confirm public update checks require no credential, even without connectivity."""
from check_office import app, nodes, re, run, screen, time

def tap(node):
    a,b,c,d = [int(x) for x in re.findall(r"\d+", node.get("bounds"))]
    assert 0 <= a < c <= 720 and 0 <= b < d <= 1600
    run("shell","input","tap",str((a+c)//2),str((b+d)//2))
    time.sleep(.5)

def find(name, scroll=False):
    for _ in range(5 if scroll else 1):
        ui = nodes()
        for node in ui:
            if name in node.get("text", "") and node.get("enabled") == "true":
                return node
        if scroll:
            run("shell","input","swipe","505","1280","505","650","435")
    raise AssertionError("Missing " + name)

assert run("shell","getprop","ro.kernel.qemu") == "1"
assert run("shell","settings","get","global","airplane_mode_on") == "1"
assert run("shell","settings","get","global","wifi_on") == "0"
run("shell","am","start","-W","-n",app+"/.MainActivity")
tap(next(n for n in nodes() if n.get("text") == "设置"))
button = find("立即检查更新", True)
assert not any("令牌" in (n.get("text") or "") for n in nodes())
tap(button)
find("无法连接 GitHub", True)
state = run("shell","run-as",app,"cat","shared_prefs/github_releases.xml")
assert '"sealed"' not in state and '"iv"' not in state
screen("updates")
print("PASS: public update UI, offline error, no stored token")
