# -*- coding: utf-8 -*-
"""
数据继承端到端回归测试。

用工程里真实的 PageInjector + assets 生成注入后页面，再用 Chromium 模拟
「首次安装 / 覆盖安装 / WebView 存储丢失后从镜像恢复 / 双写 / 特殊字符」。

运行：python3 tests/verify.py
"""
import functools
import http.server
import json
import socketserver
import subprocess
import sys
import threading
from pathlib import Path

from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "assets"
WORK = ROOT / "build" / "verify"
FAIL = []


def check(name, cond, extra=""):
    print(("  PASS " if cond else "  FAIL ") + name + (("  " + str(extra)) if extra else ""))
    if not cond:
        FAIL.append(name)


def make_state(starts, note="", ends=None, days=None):
    return {
        "version": 3,
        "profile": {"cycleLength": 28, "periodLength": 5, "remindDays": 3, "luteal": 14},
        "starts": starts,
        "ends": ends if ends is not None else [],
        "days": days if days is not None else {},
        "onboarded": True,
        "ai": {"key": "", "model": "deepseek-flash", "scope": "standard", "result": None},
    }


V1 = json.dumps(make_state(["2026-08-03", "2026-09-01"]), ensure_ascii=False)
V2 = json.dumps(make_state(["2026-07-01"]), ensure_ascii=False)  # 故意与 V1 不同
EVIL = "</script><img src=x onerror=window.__xss=1> 中文备注 '单引号' \"双引号\" \\反斜杠\n换行\t制表"
SPECIAL = json.dumps(
    make_state(["2026-08-03"], days={"2026-08-03": {"note": EVIL}}),
    ensure_ascii=False,
)


def prepare():
    WORK.mkdir(parents=True, exist_ok=True)
    (WORK / "cls").mkdir(exist_ok=True)
    for name, data in (("empty", ""), ("normal", V1), ("special", SPECIAL)):
        (WORK / ("mirror_%s.txt" % name)).write_text(data, encoding="utf-8")
    subprocess.run(
        ["javac", "-encoding", "UTF-8", "-d", str(WORK / "cls"),
         str(ROOT / "app/java/com/xinle/care/PageInjector.java"),
         str(ROOT / "tests/TestGen.java")], check=True)
    subprocess.run(["java", "-cp", str(WORK / "cls"), "TestGen",
                    str(ASSETS), str(WORK)], check=True,
                   stdout=subprocess.DEVNULL)


def static_checks():
    print("\n[0] 静态检查（注入位置与转义）")
    page = (WORK / "page_normal.html").read_text(encoding="utf-8")
    p_charset = page.find('charset="utf-8"')
    p_boot = page.find("data-yueji-boot")
    p_head_end = page.find("</head>")
    p_main = page.find('data-page-node-id="FmYO40kufk1JT0TsGi73ak"')
    check("charset 在注入脚本之前", 0 <= p_charset < p_boot)
    check("注入脚本在 </head> 之前", p_boot < p_head_end)
    check("注入脚本早于页面业务脚本", p_head_end < p_main)
    check("镜像数据已内联", "2026-08-03" in page[p_boot:p_boot + 2000])

    literal = (WORK / "literal_special.txt").read_text(encoding="utf-8")
    check("尖括号已转义，无 </script> 字面量", "</script>" not in literal and "\\u003C" in literal)
    check("引号与反斜杠已转义", "\\'" in literal and '\\"' in literal and "\\\\" in literal)
    check("换行/制表已转义", "\\n" in literal and "\\t" in literal)


BRIDGE = r"""
window.__mirrorWrites = [];
window.__backupSaves = [];
window.YuejiBridge = {
  readMirror: function(){ return ''; },
  writeMirror: function(v){ window.__mirrorWrites.push(String(v)); },
  saveBackup: function(v){ window.__backupSaves.push(String(v)); }
};
"""


def run_scenarios(base):
    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True, args=["--no-sandbox"])

        def new_ctx():
            ctx = browser.new_context(viewport={"width": 390, "height": 844})
            ctx.add_init_script(BRIDGE)
            return ctx

        # A 首次安装：无镜像、无数据
        print("\n[A] 首次安装（镜像空 + localStorage 空）")
        ctx = new_ctx()
        page = ctx.new_page()
        errs, reqs = [], []
        page.on("pageerror", lambda e: errs.append(str(e)))
        page.on("request", lambda r: reqs.append(r.url))
        page.goto(base + "/page_empty.html", wait_until="load")
        page.wait_for_timeout(400)
        check("无运行时错误", not errs, errs)
        check("主界面已渲染", page.locator("#app").count() == 1)
        raw = page.evaluate("localStorage.getItem('yueji.v1')")
        check("未凭空写入数据", raw is None or raw == "", repr(raw))
        check("欢迎层可见（未 onboarded）",
              page.evaluate("!document.getElementById('welcome').classList.contains('hide')"))
        outside = [u for u in reqs if not u.startswith(base)]
        check("零外部资源请求", not outside, outside)
        ctx.close()

        # B 覆盖安装：旧数据已在 localStorage，新页面镜像里是另一份
        print("\n[B] 覆盖安装（localStorage 有旧数据，镜像是另一份）")
        ctx = new_ctx()
        page = ctx.new_page()
        errs = []
        page.on("pageerror", lambda e: errs.append(str(e)))
        page.goto(base + "/page_empty.html", wait_until="load")
        page.evaluate("v => localStorage.setItem('yueji.v1', v)", V1)
        # 模拟覆盖安装后重新加载新版本页面
        page.goto(base + "/page_normal.html", wait_until="load")
        page.wait_for_timeout(400)
        raw = page.evaluate("localStorage.getItem('yueji.v1')")
        check("旧数据完整保留，未被镜像覆盖", raw == V1)
        check("页面读到的是旧数据",
              page.evaluate("state.starts.join(',')") == "2026-08-03,2026-09-01")
        check("无运行时错误", not errs, errs)
        writes = page.evaluate("window.__mirrorWrites")
        check("启动时已双写回镜像", len(writes) > 0 and writes[-1] == V1)
        ctx.close()

        # C WebView 存储丢失：localStorage 空，镜像有数据
        print("\n[C] 极端情况：WebView 存储被清空，仅剩原生镜像")
        ctx = new_ctx()
        page = ctx.new_page()
        errs = []
        page.on("pageerror", lambda e: errs.append(str(e)))
        page.goto(base + "/page_normal.html", wait_until="load")
        page.wait_for_timeout(400)
        raw = page.evaluate("localStorage.getItem('yueji.v1')")
        check("已从镜像自动恢复", raw == V1)
        check("恢复后页面数据正确",
              page.evaluate("state.starts.join(',')") == "2026-08-03,2026-09-01")
        check("恢复后不再显示欢迎层",
              page.evaluate("document.getElementById('welcome').classList.contains('hide')"))
        check("无运行时错误", not errs, errs)
        # D 双写：用户改动后 saveState
        print("\n[D] 双写：页面保存时同步镜像")
        page.evaluate("state.profile.cycleLength=30; saveState();")
        writes = page.evaluate("window.__mirrorWrites")
        check("writeMirror 收到最新数据",
              len(writes) > 0 and json.loads(writes[-1])["profile"]["cycleLength"] == 30)
        check("localStorage 与镜像一致",
              json.loads(page.evaluate("localStorage.getItem('yueji.v1')")) == json.loads(writes[-1]))
        ctx.close()

        # F 导出备份：blob: 下载应转交原生保存，且备份不含 API Key
        print("\n[F] 导出备份（App 内保存 + 密钥不外泄）")
        ctx = new_ctx()
        page = ctx.new_page()
        errs = []
        page.on("pageerror", lambda e: errs.append(str(e)))
        page.goto(base + "/page_normal.html", wait_until="load")
        page.wait_for_timeout(300)
        page.evaluate("state.ai.key='sk-should-not-leak-123'; saveState(); exportData();")
        page.wait_for_timeout(400)
        saves = page.evaluate("window.__backupSaves")
        check("saveBackup 被调用", len(saves) == 1)
        if saves:
            check("备份是合法 JSON 且含完整记录",
                  json.loads(saves[0])["starts"] == json.loads(V1)["starts"])
            check("备份不含 API Key 与 AI 结果",
                  "sk-should-not-leak-123" not in saves[0] and '"result"' not in saves[0])
        check("无运行时错误", not errs, errs)
        ctx.close()

        # E 特殊字符 / 注入防护
        print("\n[E] 特殊字符与脚本注入防护")
        ctx = new_ctx()
        page = ctx.new_page()
        errs = []
        page.on("pageerror", lambda e: errs.append(str(e)))
        page.goto(base + "/page_special.html", wait_until="load")
        page.wait_for_timeout(400)
        check("无运行时错误", not errs, errs)
        check("未生成注入的 img 元素", page.locator("img[src='x']").count() == 0)
        check("未触发注入脚本", page.evaluate("typeof window.__xss === 'undefined'"))
        raw = page.evaluate("localStorage.getItem('yueji.v1')")
        try:
            parsed = json.loads(raw)
            note = parsed["days"]["2026-08-03"]["note"]
            check("特殊字符数据完整无损", note == EVIL)
            check("中文正常", "中文备注" in note)
        except Exception as e:
            check("特殊字符数据完整无损", False, e)
        ctx.close()

        browser.close()


def main():
    prepare()
    static_checks()
    handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(WORK))
    httpd = socketserver.TCPServer(("127.0.0.1", 0), handler)
    port = httpd.server_address[1]
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    try:
        run_scenarios("http://127.0.0.1:%d" % port)
    finally:
        httpd.shutdown()
    print("\n" + "=" * 46)
    if FAIL:
        print("失败 %d 项: %s" % (len(FAIL), ", ".join(FAIL)))
        sys.exit(1)
    print("全部通过：数据继承 / 恢复 / 双写 / 转义防护")


if __name__ == "__main__":
    main()
