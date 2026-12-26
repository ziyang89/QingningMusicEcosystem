#!/usr/bin/env python3
"""青柠音乐 · 网络发现与多地址选路（0.3.0）端到端测试（仅标准库，自带服务端进程）

覆盖：
  GET  /api/v1/ping / /api/v1/network / /api/v1/network/settings
  UDP  局域网发现（QN_DISCOVER_V1 单播应答 / 乱码不答 / 关闭开关）
  CORS 预检与实际跨域请求（Bearer 鉴权）
  serverId 与网络设置在重启后保持

用法：python scripts/network_test.py [--bin path/to/qingning-music(.exe)]
默认二进制：server/target/debug/qingning-music.exe（Windows）或 server/target/debug/qingning-music
"""
import argparse
import http.client as httpclient
import json
import os
import shutil
import socket
import statistics
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _testkit import Checker, http_json  # noqa: E402

_C = Checker()
check = _C.check


def http(base, method, path, token=None, body=None, headers=None, timeout=10):
    return http_json(base, method, path, token=token, body=body, headers=headers, timeout=timeout)


def udp_discover(port, magic=b"QN_DISCOVER_V1", timeout=1.2):
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.settimeout(timeout)
    try:
        s.sendto(magic, ("127.0.0.1", port))
        data, _peer = s.recvfrom(4096)
        return json.loads(data.decode("utf-8"))
    except (socket.timeout, ConnectionResetError):
        return None
    finally:
        s.close()


class Server:
    def __init__(self, bin_path, data_dir, port, disc_port, extra=None, env=None, admin_password="test1234"):
        self.bin = bin_path
        self.data_dir = data_dir
        self.port = port
        self.disc_port = disc_port
        self.extra = extra or []
        self.env = env or {}
        self.admin_password = admin_password
        self.proc = None

    def start(self):
        args = [
            self.bin,
            "--bind", f"127.0.0.1:{self.port}",
            "--data-dir", self.data_dir,
            "--admin-user", "admin",
            "--discover-port", str(self.disc_port),
        ] + (["--admin-password", self.admin_password] if self.admin_password is not None else []) + self.extra
        env = None
        if self.env:
            env = dict(os.environ)
            env.update(self.env)
        self.proc = subprocess.Popen(args, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, env=env)
        base = f"http://127.0.0.1:{self.port}"
        for _ in range(80):
            try:
                st, _, d = http(base, "GET", "/api/v1/ping", timeout=0.5)
                if st == 200:
                    return True
            except Exception:
                pass
            time.sleep(0.15)
        return False

    def stop(self):
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()
            try:
                self.proc.wait(timeout=5)
            except Exception:
                self.proc.kill()


def fallback_tests(bin_path, base_port):
    """客户端版本检查：clients.json 缺失时从 GitHub Release versions.json 兜底（1.0.0 起）。

    - 正常：按平台/渠道映射到 versions.json 的键（tv/tvLegacy/hd/car/phone/windows），带 asset / sha256 / source=github
    - clients.json 始终优先（可覆盖版本、强制更新等），删除后自动回到 github
    - 多个请求只拉一次 versions.json（内存缓存）
    - 所有源失败 → 快速返回 available=false（不报错）
    - QN_VERSIONS_FALLBACK=off 关闭兜底
    """
    from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
    import threading

    versions = {
        "tv": {"versionCode": 44, "versionName": "1.8.4", "asset": "QingNingMusic-TV-1.8.4-release.apk", "size": 16482880},
        "tvLegacy": {"versionCode": 41, "versionName": "1.7.4", "asset": "QingNingMusic-TV-1.7.4-legacy-release.apk", "size": 16219750},
        "car": {"versionCode": 49, "versionName": "0.9.33", "asset": "QingNingMusic-Car-0.9.33-release.apk", "size": 16025886},
        "hd": {"versionCode": 13, "versionName": "1.0.12", "asset": "QingNingMusic-HD-1.0.12-release.apk", "size": 16074926},
        "phone": {"versionCode": 18, "versionName": "1.1.8", "asset": "QingNingMusic-Phone-1.1.8-release.apk", "size": 17588366},
        "windows": {
            "versionCode": 102, "versionName": "0.1.2", "asset": "QingNingMusic-Windows-0.1.2-x64.msi",
            "sha256": "3328d78b5e15091435d0a4d946531b4da57e94e01f7d51646d111e7e2be68008", "size": 5156864,
        },
        "server": {"versionName": "1.0.0", "asset": "QingNingMusic_1.0.0_x86.fpk", "size": 7192518},
    }
    hits = {"n": 0}

    class H(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path.split("?")[0] != "/versions.json":
                self.send_response(404)
                self.end_headers()
                return
            hits["n"] += 1
            body = json.dumps(versions).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *args):
            pass

    mock = ThreadingHTTPServer(("127.0.0.1", 0), H)
    mock_port = mock.server_address[1]
    threading.Thread(target=mock.serve_forever, daemon=True).start()

    print("== /api/v1/client/version GitHub versions.json 兜底（1.0.0） ==")
    data_dir = tempfile.mkdtemp(prefix="qn_fb_")
    port = base_port + 21
    disc_port = base_port + 22
    base = f"http://127.0.0.1:{port}"
    url = f"http://127.0.0.1:{mock_port}/versions.json"
    srv = Server(bin_path, data_dir, port, disc_port, env={"QN_VERSIONS_FALLBACK": "on", "QN_VERSIONS_URLS": url})
    srv_off = None
    srv_bad = None
    try:
        check("兜底测试服务端启动", srv.start())
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=windows")
        d = (cv or {}).get("data") or {}
        check(
            "windows：从 versions.json 兜底（0.1.2 / 102 / url / sha256 / source=github）",
            st == 200 and d.get("available") is True and d.get("version") == "0.1.2" and d.get("versionCode") == 102
            and d.get("asset") == "QingNingMusic-Windows-0.1.2-x64.msi"
            and d.get("url", "").endswith("/releases/latest/download/QingNingMusic-Windows-0.1.2-x64.msi")
            and d.get("sha256") == "3328d78b5e15091435d0a4d946531b4da57e94e01f7d51646d111e7e2be68008"
            and d.get("source") == "github" and d.get("mandatory") is False,
            str(d),
        )
        for q, ver, code in [("platform=pad", "1.0.12", 13), ("platform=hd", "1.0.12", 13), ("platform=tv", "1.8.4", 44),
                             ("platform=car", "0.9.33", 49), ("platform=phone", "1.1.8", 18)]:
            st, _, cv = http(base, "GET", "/api/v1/client/version?" + q)
            d = (cv or {}).get("data") or {}
            check(f"{q} → {ver}/{code}（source=github）", d.get("available") is True and d.get("version") == ver and d.get("versionCode") == code and d.get("source") == "github" and d.get("url", "").startswith("https://github.com/"), str(d))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=tv&channel=legacy")
        d = (cv or {}).get("data") or {}
        check("tv + channel=legacy → tvLegacy 通道（1.7.4/41）", d.get("version") == "1.7.4" and d.get("versionCode") == 41 and d.get("asset", "").endswith("legacy-release.apk"), str(d))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=tvlegacy")
        d = (cv or {}).get("data") or {}
        check("platform=tvlegacy → tvLegacy 通道", d.get("version") == "1.7.4" and d.get("versionCode") == 41, str(d))
        check("platform=tvlegacy 回显规范名 tv + legacy", d.get("platform") == "tv" and d.get("channel") == "legacy", str(d))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=hd")
        d = (cv or {}).get("data") or {}
        check("platform=hd 兼容映射并回显规范名 pad", d.get("version") == "1.0.12" and d.get("versionCode") == 13 and d.get("platform") == "pad" and d.get("source") == "github", str(d))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=macos")
        d = (cv or {}).get("data") or {}
        check("未知平台 → available=false（不报错）", st == 200 and d.get("available") is False and d.get("source") == "", str(d))
        check("多个请求只拉一次 versions.json（内存缓存）", hits["n"] == 1, f"hits={hits['n']}")

        # ---- /api/v1/client/downloads（Web 设置页「客户端下载」卡片数据源，1.0.0）----
        st, hd, dl = http(base, "GET", "/api/v1/client/downloads")
        dd = (dl or {}).get("data") or {}
        its = dd.get("items") or []
        check("downloads 免登录 200 + no-store", st == 200 and "no-store" in hd.get("cache-control", ""), f"{st} {hd.get('cache-control','')}")
        check("downloads 返回 6 个客户端（顺序固定）", [x.get("platform") for x in its] == ["windows", "phone", "pad", "tv", "tvLegacy", "car"], str([x.get("platform") for x in its]))
        w0 = its[0] if its else {}
        check(
            "downloads windows 条目（名称/类型/版本/大小/直链/sha256）",
            w0.get("name") == "Windows 桌面端" and w0.get("hint") == "MSI 安装包" and w0.get("version") == "0.1.2" and w0.get("versionCode") == 102
            and w0.get("size") == 5156864 and w0.get("available") is True
            and w0.get("url", "").endswith("/releases/latest/download/QingNingMusic-Windows-0.1.2-x64.msi")
            and w0.get("sha256") == "3328d78b5e15091435d0a4d946531b4da57e94e01f7d51646d111e7e2be68008",
            str(w0),
        )
        by = {x.get("platform"): x for x in its}
        check("downloads 手机/平板/车机条目版本与大小", by["phone"].get("version") == "1.1.8" and by["phone"].get("size") == 17588366 and by["pad"].get("version") == "1.0.12" and by["pad"].get("size") == 16074926 and by["car"].get("version") == "0.9.33", str({k: (v.get("version"), v.get("size")) for k, v in by.items()}))
        check("downloads TV 兼容版带老电视标签 + legacy 直链", by["tvLegacy"].get("tag") == "Android 5/6 老电视" and by["tvLegacy"].get("version") == "1.7.4" and by["tvLegacy"].get("url", "").endswith("QingNingMusic-TV-1.7.4-legacy-release.apk"), str(by["tvLegacy"]))
        check("downloads 所有条目链接均为 GitHub latest/download", all(x.get("url", "").startswith("https://github.com/ziyang89/QingningMusicEcosystem/releases/latest/download/") for x in its), str([x.get("url") for x in its]))
        sv = dd.get("server") or {}
        check("downloads server 条目取 versions.json 的 server（fpk 1.0.0 + 大小）", sv.get("version") == "1.0.0" and sv.get("size") == 7192518 and sv.get("url", "").endswith("/releases/latest/download/QingNingMusic_1.0.0_x86.fpk"), str(sv))
        check("downloads releaseUrl 指向 releases/latest", (dd.get("releaseUrl") or "").endswith("/releases/latest"), str(dd.get("releaseUrl")))
        check("downloads siteUrl 指向项目介绍页", dd.get("siteUrl") == "https://ziyang89.github.io/QingningMusicEcosystem/", str(dd.get("siteUrl")))
        check("downloads backupUrl 为百度网盘备用下载", dd.get("backupUrl") == "https://pan.baidu.com/s/5EntiWanq04YJPX-UEcZxBA?", str(dd.get("backupUrl")))

        # clients.json 始终优先
        cpath = os.path.join(data_dir, "clients.json")
        with open(cpath, "w", encoding="utf-8") as f:
            json.dump({"windows": {"release": {"version": "9.9.9", "versionCode": 999, "url": "https://example.com/w.msi", "notes": "override", "mandatory": True, "sha256": "AA" * 32}}}, f)
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=windows")
        d = (cv or {}).get("data") or {}
        check("clients.json 覆盖优先于 github（9.9.9 / mandatory / sha256 小写）", d.get("available") is True and d.get("version") == "9.9.9" and d.get("versionCode") == 999 and d.get("mandatory") is True and d.get("source") == "clients.json" and d.get("sha256") == "aa" * 32, str(d))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=car")
        d = (cv or {}).get("data") or {}
        check("clients.json 没配的平台仍走 github 兜底", d.get("version") == "0.9.33" and d.get("source") == "github", str(d))
        os.remove(cpath)
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=windows")
        d = (cv or {}).get("data") or {}
        check("删除 clients.json 后自动回到 github（0.1.2）", d.get("version") == "0.1.2" and d.get("source") == "github", str(d))

        # 所有源失败：快速返回 available=false
        d2 = tempfile.mkdtemp(prefix="qn_fb2_")
        srv_bad = Server(bin_path, d2, port + 2, disc_port + 2, env={"QN_VERSIONS_FALLBACK": "on", "QN_VERSIONS_URLS": "http://127.0.0.1:1/versions.json"})
        check("兜底失败测试服务端启动", srv_bad.start())
        t0 = time.time()
        st, _, cv = http(f"http://127.0.0.1:{port + 2}", "GET", "/api/v1/client/version?platform=windows", timeout=15)
        dt = time.time() - t0
        d = (cv or {}).get("data") or {}
        check("兜底源全部失败 → available=false（不报错）", st == 200 and d.get("available") is False and d.get("version") == "", str(d))
        check(f"失败快速返回（{dt:.2f}s < 8s）", dt < 8.0, f"{dt:.2f}s")
        shutil.rmtree(d2, ignore_errors=True)

        # 关闭兜底：只认 clients.json
        d3 = tempfile.mkdtemp(prefix="qn_fb3_")
        srv_off = Server(bin_path, d3, port + 4, disc_port + 4, env={"QN_VERSIONS_FALLBACK": "off", "QN_VERSIONS_URLS": url})
        check("关闭兜底测试服务端启动", srv_off.start())
        st, _, cv = http(f"http://127.0.0.1:{port + 4}", "GET", "/api/v1/client/version?platform=windows")
        d = (cv or {}).get("data") or {}
        check("QN_VERSIONS_FALLBACK=off → available=false", st == 200 and d.get("available") is False and d.get("source") == "", str(d))
        # downloads：无 clients.json 且关闭兜底 → 客户端条目均 available=false；server 用本进程版本拼约定附件名
        st, _, dl = http(f"http://127.0.0.1:{port + 4}", "GET", "/api/v1/client/downloads")
        dd = (dl or {}).get("data") or {}
        its = dd.get("items") or []
        check("downloads（关闭兜底、无 clients.json）→ 6 条目均 available=false 且无链接", st == 200 and len(its) == 6 and all(x.get("available") is False and x.get("url") == "" for x in its), str([(x.get("platform"), x.get("available")) for x in its]))
        sv = dd.get("server") or {}
        check("downloads server 兜底用本进程版本拼 fpk 地址", sv.get("version") not in ("", None) and sv.get("url", "").endswith("QingNingMusic_{}_x86.fpk".format(sv.get("version"))), str(sv))
        # clients.json 覆盖：windows 用自定义条目，downloads 立即反映
        cpath3 = os.path.join(d3, "clients.json")
        with open(cpath3, "w", encoding="utf-8") as f:
            json.dump({"windows": {"release": {"version": "9.9.9", "versionCode": 999, "url": "https://example.com/w.msi", "size": 123456789, "notes": "n"}}}, f)
        st, _, dl = http(f"http://127.0.0.1:{port + 4}", "GET", "/api/v1/client/downloads")
        w0 = ((dl or {}).get("data") or {}).get("items", [{}])[0]
        check("downloads 优先用 clients.json 覆盖条目", w0.get("version") == "9.9.9" and w0.get("size") == 123456789 and w0.get("url") == "https://example.com/w.msi" and w0.get("source") == "clients.json", str(w0))
        shutil.rmtree(d3, ignore_errors=True)
    finally:
        srv.stop()
        if srv_off:
            srv_off.stop()
        if srv_bad:
            srv_bad.stop()
        mock.shutdown()
        mock.server_close()
        shutil.rmtree(data_dir, ignore_errors=True)


def setup_tests(bin_path, base_port):
    """首次安装引导（1.0.2 起）：无账号时打开 Web 端先设置管理员账号密码，再可选绑定小爱音箱（可跳过）。"""
    print("== 首次安装引导 /api/v1/setup/* ==")
    data_dir = tempfile.mkdtemp(prefix="qn_setup_")
    port = base_port + 30
    disc_port = base_port + 31
    base = f"http://127.0.0.1:{port}"
    # 不传 --admin-password：模拟飞牛首次安装，不自动建号
    srv = Server(bin_path, data_dir, port, disc_port, admin_password=None)
    srv2 = None
    d2 = None
    try:
        check("引导测试服务端启动（无 --admin-password）", srv.start())
        st, hd, r = http(base, "GET", "/api/v1/setup/status")
        d = (r or {}).get("data") or {}
        check(
            "首次启动：needsAccount=true / needsCast=false / defaultUsername=admin",
            st == 200 and d.get("needsAccount") is True and d.get("needsCast") is False and d.get("defaultUsername") == "admin",
            str(d),
        )
        check("setup/status 免登录 + no-store", st == 200 and "no-store" in hd.get("cache-control", ""), hd.get("cache-control", ""))
        st, _, r = http(base, "POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234"})
        check("未初始化时用默认密码登录失败（401）", st == 401, f"{st} {r}")
        st, _, r = http(base, "GET", "/api/v1/me")
        check("未初始化时 /me 未登录 401", st == 401, f"{st}")

        # 参数校验
        st, _, r = http(base, "POST", "/api/v1/setup/account", body={"username": "a", "password": "test1234"})
        check("setup/account 用户名过短 → 400", st == 400 and "用户名" in ((r or {}).get("msg") or ""), f"{st} {r}")
        st, _, r = http(base, "POST", "/api/v1/setup/account", body={"username": "admin", "password": "123"})
        check("setup/account 密码过短 → 400", st == 400 and "密码" in ((r or {}).get("msg") or ""), f"{st} {r}")
        st, _, r = http(base, "GET", "/api/v1/setup/status")
        check("校验失败不会建号（仍 needsAccount）", ((r or {}).get("data") or {}).get("needsAccount") is True, str(r))

        # 第 1 步：创建管理员账号（返回 token，自动登录）
        st, _, r = http(base, "POST", "/api/v1/setup/account", body={"username": "owner", "password": "Owner#2026", "deviceId": "web-test"})
        d = (r or {}).get("data") or {}
        tok = d.get("token") or ""
        u = d.get("user") or {}
        check(
            "setup/account 创建管理员并返回 token（isAdmin + isOwner）",
            st == 200 and len(tok) > 20 and u.get("username") == "owner" and u.get("isAdmin") is True and u.get("isOwner") is True,
            str(d)[:200],
        )
        st, _, r = http(base, "GET", "/api/v1/me", token=tok)
        check("setup/account 返回的 token 可直接用（/me 200）", st == 200 and ((r or {}).get("data") or {}).get("user", {}).get("username") == "owner", str(r)[:160])
        st, _, r = http(base, "GET", "/api/v1/setup/status")
        d = (r or {}).get("data") or {}
        check("建号后：needsAccount=false / needsCast=true", d.get("needsAccount") is False and d.get("needsCast") is True, str(d))

        # 再次调用 setup/account 被拒
        st, _, r = http(base, "POST", "/api/v1/setup/account", body={"username": "hacker", "password": "Hacker#2026"})
        check("已有账号后 setup/account → 400 已完成初始化", st == 400 and "初始化" in ((r or {}).get("msg") or ""), f"{st} {r}")

        # 第 2 步：需要管理员登录；未登录 401
        st, _, r = http(base, "POST", "/api/v1/setup/complete", body={"skipped": True})
        check("setup/complete 未登录 → 401", st == 401, f"{st} {r}")
        st, _, r = http(base, "POST", "/api/v1/setup/complete", token=tok, body={"skipped": True})
        d = (r or {}).get("data") or {}
        check("setup/complete（跳过小爱音箱）→ 200 skipped=true", st == 200 and d.get("ok") is True and d.get("skipped") is True, str(d))
        st, _, r = http(base, "GET", "/api/v1/setup/status")
        d = (r or {}).get("data") or {}
        check("跳过后：needsAccount=false / needsCast=false", d.get("needsAccount") is False and d.get("needsCast") is False, str(d))
        st, _, r = http(base, "POST", "/api/v1/setup/complete", token=tok, body={"skipped": False})
        check("setup/complete 可重复调用（幂等 200）", st == 200, f"{st} {r}")
        sjson = open(os.path.join(data_dir, "setup.json"), encoding="utf-8").read() if os.path.isfile(os.path.join(data_dir, "setup.json")) else ""
        check("setup.json 已落盘（pendingCast=false）", '"pendingCast": false' in sjson, sjson[:120])

        # 用新账号密码登录
        st, _, r = http(base, "POST", "/api/v1/auth/login", body={"username": "owner", "password": "Owner#2026"})
        check("用新设置的管理员账号密码登录成功", st == 200 and bool(((r or {}).get("data") or {}).get("token")), f"{st} {r}")
        st, _, r = http(base, "POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234"})
        check("默认 admin / 1234 登录失败（不再有默认密码）", st == 401, f"{st}")

        # 重启后引导状态保持（不会再弹引导）
        srv.stop()
        srv = Server(bin_path, data_dir, port, disc_port, admin_password=None)
        check("引导完成后重启服务端", srv.start())
        st, _, r = http(base, "GET", "/api/v1/setup/status")
        d = (r or {}).get("data") or {}
        check("重启后 needsAccount=false / needsCast=false（不再弹引导）", d.get("needsAccount") is False and d.get("needsCast") is False, str(d))

        # 显式给了管理员密码的老行为：直接建号且无需引导
        d2 = tempfile.mkdtemp(prefix="qn_setup2_")
        srv2 = Server(bin_path, d2, port + 2, disc_port + 2, admin_password="test1234")
        check("预设管理员密码的服务端启动", srv2.start())
        st, _, r = http(f"http://127.0.0.1:{port + 2}", "GET", "/api/v1/setup/status")
        d = (r or {}).get("data") or {}
        check("预设密码（脚本/测试）：needsAccount=false / needsCast=false", d.get("needsAccount") is False and d.get("needsCast") is False, str(d))
        st, _, r = http(f"http://127.0.0.1:{port + 2}", "POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234"})
        check("预设密码：admin / test1234 可直接登录", st == 200 and bool(((r or {}).get("data") or {}).get("token")), f"{st}")
    finally:
        srv.stop()
        if srv2:
            srv2.stop()
        shutil.rmtree(data_dir, ignore_errors=True)
        if d2:
            shutil.rmtree(d2, ignore_errors=True)


def main():
    ap = argparse.ArgumentParser()
    default_bin = os.path.join(ROOT, "server", "target", "debug", "qingning-music.exe" if os.name == "nt" else "qingning-music")
    ap.add_argument("--bin", default=default_bin)
    ap.add_argument("--port", type=int, default=58330)
    ap.add_argument("--disc-port", type=int, default=58329)
    a = ap.parse_args()
    assert os.path.isfile(a.bin), f"找不到服务端二进制：{a.bin}"

    # 主体用例验证「只认 clients.json」的行为（兜底另有独立服务端实例专门测试）
    os.environ["QN_VERSIONS_FALLBACK"] = "off"
    data_dir = tempfile.mkdtemp(prefix="qn_net_")
    port, disc_port = a.port, a.disc_port
    base = f"http://127.0.0.1:{port}"
    srv = Server(a.bin, data_dir, port, disc_port, ["--public-url", "https://nas.zhutihome.cn:58300", "--server-name", "测试NAS"])

    print("== 启动 ==")
    ok_started = srv.start()
    check("服务端启动 /api/v1/ping 可用", ok_started)
    if not ok_started:
        srv.stop()
        sys.exit(1)
    try:
        # ---------------- ping ----------------
        print("== /api/v1/ping ==")
        st, hd, ping = http(base, "GET", "/api/v1/ping")
        check("ping 免登录 200", st == 200, f"{st}")
        check("ping ok=true", isinstance(ping, dict) and ping.get("ok") is True, str(ping))
        sid = (ping or {}).get("serverId", "")
        check("ping 返回 32 位 serverId", isinstance(sid, str) and len(sid) == 32 and all(c in "0123456789abcdef" for c in sid), sid)
        check("ping Cache-Control: no-store", "no-store" in hd.get("cache-control", ""), hd.get("cache-control", ""))
        check("ping 响应体很小（<200 字节）", len(json.dumps(ping)) < 200, str(len(json.dumps(ping))))
        check("ping 带 CORS 头 ACAO *", hd.get("access-control-allow-origin") == "*", str(hd.get("access-control-allow-origin")))

        # RTT 探测（客户端选路依据）
        rtts = []
        for _ in range(7):
            t0 = time.perf_counter()
            st, _, _ = http(base, "GET", "/api/v1/ping", timeout=3)
            rtts.append((time.perf_counter() - t0) * 1000)
        med = statistics.median(rtts)
        print(f"  INFO  ping 往返中位数 {med:.1f} ms（本机回环）")
        check("ping 连续探测稳定成功", all(r > 0 for r in rtts))

        # ---------------- network ----------------
        print("== /api/v1/network ==")
        st, hd, net = http(base, "GET", "/api/v1/network")
        check("network 免登录 200", st == 200, f"{st}")
        net = net or {}
        check("network.serverId 与 ping 一致", net.get("serverId") == sid)
        check("network.name 来自 --server-name", net.get("name") == "测试NAS", str(net.get("name")))
        exp_ver = ""
        try:
            with open(os.path.join(ROOT, "server", "Cargo.toml"), encoding="utf-8") as f:
                for line in f:
                    if line.strip().startswith("version") and "=" in line:
                        exp_ver = line.split("=", 1)[1].strip().strip('"')
                        break
        except OSError:
            pass
        check(f"network.version = {exp_ver}", net.get("version") == exp_ver, str(net.get("version")))
        check("network.protocol = 1", net.get("protocol") == 1)
        check("network.port = 监听端口", net.get("port") == port, str(net.get("port")))
        check("network.tls 默认 false", net.get("tls") is False)
        check("network.discoverPort = 启动参数", net.get("discoverPort") == disc_port, str(net.get("discoverPort")))
        check("network.ping 指向 /api/v1/ping", net.get("ping") == "/api/v1/ping")
        eps = net.get("endpoints") or []
        lans = [e for e in eps if e.get("kind") == "lan"]
        wans = [e for e in eps if e.get("kind") == "wan"]
        check("endpoints 含公网端点且为 --public-url", any(e.get("url") == "https://nas.zhutihome.cn:58300" for e in wans), str(wans))
        check("endpoints 含至少一个局域网端点（本机有物理网卡）", len(lans) >= 1, str(eps))
        check("局域网端点均为 http:// 且端口正确", all(e["url"].startswith("http://") and e["url"].endswith(f":{port}") for e in lans), str(lans))
        check("局域网端点不含回环/链路本地地址", all("127.0.0.1" not in e["url"] and "169.254." not in e["url"] and "fe80" not in e["url"] for e in lans), str(lans))
        check("局域网端点 id 唯一", len({e["id"] for e in eps}) == len(eps), str([e["id"] for e in eps]))
        check("端点顺序：LAN 在前 WAN 在后", [e["kind"] for e in eps] == ["lan"] * len(lans) + ["wan"] * len(wans))
        check("network 带 Cache-Control: no-store", "no-store" in hd.get("cache-control", ""))
        check("network 带 CORS 头 ACAO *", hd.get("access-control-allow-origin") == "*")
        print("  INFO  endpoints:", [e["url"] for e in eps])

        # ---------------- 客户端版本检查（0.3.6） ----------------
        print("== /api/v1/client/version ==")
        st, _, cv = http(base, "GET", "/api/v1/client/version")
        check("缺 platform → 400", st == 400, str(st))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=tv")
        d = (cv or {}).get("data") or {}
        check("无 clients.json 时 available=false（不报错）", st == 200 and d.get("available") is False and d.get("version") == "" and d.get("versionCode") == 0, str(cv)[:160])
        cpath = os.path.join(data_dir, "clients.json")
        with open(cpath, "w", encoding="utf-8") as f:
            json.dump({
                "tv": {
                    "release": {"version": "2.0.0", "versionCode": 20000, "url": "https://example.com/tv-2.0.0.apk", "notes": "TV 2.0", "mandatory": False},
                    "beta": {"version": "2.1.0-beta1", "versionCode": 20101, "url": "https://example.com/tv-2.1.0.apk", "notes": "beta", "mandatory": True},
                },
                "phone": {"release": {"version": "1.0.0", "versionCode": 10000, "url": "", "notes": "", "mandatory": False}},
                # 旧键名兼容：pad 客户端按规范名询问时能命中旧的 hd 键；tv+legacy 能命中旧的 tvLegacy 键
                "hd": {"release": {"version": "1.2.3", "versionCode": 123, "url": "https://example.com/hd.apk", "notes": "", "mandatory": False}},
                "tvLegacy": {"release": {"version": "1.7.4", "versionCode": 41, "url": "https://example.com/tv-legacy.apk", "notes": "", "mandatory": False}},
            }, f)
        st, hd, cv = http(base, "GET", "/api/v1/client/version?platform=tv")
        d = (cv or {}).get("data") or {}
        check(
            "tv/release 免登录可读（字段齐全）",
            st == 200 and d.get("available") is True and d.get("version") == "2.0.0" and d.get("versionCode") == 20000
            and d.get("url") == "https://example.com/tv-2.0.0.apk" and d.get("notes") == "TV 2.0" and d.get("mandatory") is False,
            str(d),
        )
        check("client/version Cache-Control: no-store", "no-store" in hd.get("cache-control", ""), hd.get("cache-control", ""))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=pad")
        d_pad = (cv or {}).get("data") or {}
        check("clients.json 旧键 hd 可被规范名 pad 命中（回显 pad）", d_pad.get("available") is True and d_pad.get("version") == "1.2.3" and d_pad.get("platform") == "pad" and d_pad.get("source") == "clients.json", str(d_pad))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=tv&channel=legacy")
        d_leg = (cv or {}).get("data") or {}
        check("clients.json 旧键 tvLegacy 可被 tv+legacy 命中（回显 tv/legacy）", d_leg.get("available") is True and d_leg.get("version") == "1.7.4" and d_leg.get("platform") == "tv" and d_leg.get("channel") == "legacy" and d_leg.get("source") == "clients.json", str(d_leg))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=TV&channel=beta")
        d = (cv or {}).get("data") or {}
        check("platform 大小写无关 + channel=beta", d.get("version") == "2.1.0-beta1" and d.get("mandatory") is True and d.get("channel") == "beta", str(d))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=tv&channel=nightly")
        d = (cv or {}).get("data") or {}
        check("未知 channel 回落 release", d.get("available") is True and d.get("version") == "2.0.0", str(d))
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=car")
        d = (cv or {}).get("data") or {}
        check("未配置的平台 available=false", st == 200 and d.get("available") is False and d.get("platform") == "car", str(cv)[:160])
        # 热更新：改文件后无需重启即生效
        with open(cpath, "w", encoding="utf-8") as f:
            json.dump({"tv": {"release": {"version": "2.0.1", "versionCode": 20001, "url": "https://example.com/tv-2.0.1.apk", "notes": "hot", "mandatory": True}}}, f)
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=tv")
        d = (cv or {}).get("data") or {}
        check("clients.json 热更新即时生效（2.0.1 / mandatory）", d.get("version") == "2.0.1" and d.get("versionCode") == 20001 and d.get("mandatory") is True, str(d))
        with open(cpath, "w", encoding="utf-8") as f:
            f.write("{not json")
        st, _, cv = http(base, "GET", "/api/v1/client/version?platform=tv")
        d = (cv or {}).get("data") or {}
        check("clients.json 损坏时安全回落 available=false", st == 200 and d.get("available") is False, str(cv)[:120])

        # ---------------- settings 权限 ----------------
        print("== /api/v1/network/settings 权限与校验 ==")
        st, _, _ = http(base, "GET", "/api/v1/network/settings")
        check("未登录读设置 → 401", st == 401, str(st))
        st, _, _ = http(base, "PUT", "/api/v1/network/settings", body={"name": "x"})
        check("未登录改设置 → 401", st == 401, str(st))
        st, _, login = http(base, "POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234"})
        admin_tok = ((login or {}).get("data") or {}).get("token", "")
        check("管理员登录拿到 token", st == 200 and len(admin_tok) > 16, str(st))
        st, _, _ = http(base, "POST", "/api/v1/users", token=admin_tok, body={"username": "bob", "password": "bobpass123", "displayName": "鲍勃"})
        check("管理员创建普通用户 bob", st == 200, str(st))
        st, _, login2 = http(base, "POST", "/api/v1/auth/login", body={"username": "bob", "password": "bobpass123"})
        bob_tok = ((login2 or {}).get("data") or {}).get("token", "")
        check("普通用户 bob 登录", st == 200 and len(bob_tok) > 16, str(st))
        st, _, _ = http(base, "PUT", "/api/v1/network/settings", token=bob_tok, body={"name": "bobnas"})
        check("普通用户改设置 → 403", st == 403, str(st))

        st, _, g = http(base, "GET", "/api/v1/network/settings", token=admin_tok)
        gd = (g or {}).get("data") or {}
        check("登录用户读设置 200", st == 200, str(st))
        check("默认显示名 = 测试NAS（启动参数）", gd.get("name") == "测试NAS" and gd.get("defaultName") == "测试NAS", str(gd))
        check("默认公网地址 = 启动参数", gd.get("publicUrl") == "https://nas.zhutihome.cn:58300" and gd.get("defaultPublicUrl") == "https://nas.zhutihome.cn:58300", str(gd))
        check("设置含 serverId", gd.get("serverId") == sid)
        check("discover 默认 true", gd.get("discover") is True)

        st, _, bad = http(base, "PUT", "/api/v1/network/settings", token=admin_tok, body={"publicUrl": "https://bad.example.com/path"})
        check("公网地址带路径 → 400", st == 400 and "公网地址" in ((bad or {}).get("msg") or ""), f"{st} {bad}")
        st, _, bad = http(base, "PUT", "/api/v1/network/settings", token=admin_tok, body={"name": "长" * 41})
        check("显示名超 40 字 → 400", st == 400, str(st))

        st, _, u = http(base, "PUT", "/api/v1/network/settings", token=admin_tok, body={"name": "书房NAS", "publicUrl": "http://nas.example.com:9999/"})
        ud = (u or {}).get("data") or {}
        check("管理员改显示名/公网地址 200", st == 200 and ud.get("name") == "书房NAS", str(u))
        check("公网地址规范化（去尾斜杠、补协议）", ud.get("publicUrl") == "http://nas.example.com:9999", str(ud.get("publicUrl")))
        check("customPublicUrl 落盘值同步", ud.get("customPublicUrl") == "http://nas.example.com:9999", str(ud.get("customPublicUrl")))
        st, _, net2 = http(base, "GET", "/api/v1/network")
        check("修改立即反映到 /api/v1/network（无需重启）", net2.get("name") == "书房NAS" and any(e.get("url") == "http://nas.example.com:9999" for e in net2.get("endpoints", [])), str(net2.get("name")))
        check("wan 端点 id 随 host 变化", any(e.get("id") == "wan:nas.example.com:9999" for e in net2.get("endpoints", [])), str([e.get("id") for e in net2.get("endpoints", [])]))
        check("data/net.json 已写入", os.path.isfile(os.path.join(data_dir, "net.json")))
        with open(os.path.join(data_dir, "net.json"), encoding="utf-8") as f:
            saved = json.load(f)
        check("net.json 内容正确", saved.get("name") == "书房NAS" and saved.get("publicUrl") == "http://nas.example.com:9999", str(saved))
        st, _, empty = http(base, "PUT", "/api/v1/network/settings", token=admin_tok, body={"publicUrl": ""})
        ed = (empty or {}).get("data") or {}
        check("公网地址清空 → 回落到启动参数默认值", st == 200 and ed.get("publicUrl") == "https://nas.zhutihome.cn:58300" and ed.get("customPublicUrl") == "", str(ed))
        st, _, u2 = http(base, "PUT", "/api/v1/network/settings", token=admin_tok, body={"publicUrl": "http://nas.example.com:9999"})
        check("恢复自定义公网地址", st == 200)

        # ---------------- UDP 发现 ----------------
        print("== UDP 局域网发现 ==")
        rp = udp_discover(disc_port)
        check("单播 QN_DISCOVER_V1 收到应答", isinstance(rp, dict), str(rp))
        rp = rp or {}
        check("应答 qn=1 type=reply", rp.get("qn") == 1 and rp.get("type") == "reply")
        check("应答 serverId 一致", rp.get("serverId") == sid)
        check("应答含端点（含刚改的公网地址）", any(e.get("url") == "http://nas.example.com:9999" for e in rp.get("endpoints", [])), str(rp))
        check("应答 name 为当前显示名", rp.get("name") == "书房NAS", str(rp.get("name")))
        check("应答体积 < 1200 字节", len(json.dumps(rp).encode("utf-8")) <= 1200, str(len(json.dumps(rp))))
        check("乱码请求不回复", udp_discover(disc_port, b"HELLO_WORLD", timeout=0.6) is None)
        check("前缀 QN_DISCOVER_V1 带附加内容仍应答", isinstance(udp_discover(disc_port, b"QN_DISCOVER_V1 qn=1", timeout=0.8), dict))

        st, _, off = http(base, "PUT", "/api/v1/network/settings", token=admin_tok, body={"discover": False})
        check("关闭发现 200 且 discover=false", st == 200 and ((off or {}).get("data") or {}).get("discover") is False, str(off))
        st, _, net3 = http(base, "GET", "/api/v1/network")
        check("关闭后 network.discoverPort=0", net3.get("discoverPort") == 0, str(net3.get("discoverPort")))
        check("关闭后 UDP 不再应答", udp_discover(disc_port, timeout=0.6) is None)
        st, _, _ = http(base, "PUT", "/api/v1/network/settings", token=admin_tok, body={"discover": True})
        time.sleep(0.2)
        check("重新开启后 UDP 恢复应答", isinstance(udp_discover(disc_port), dict))

        # ---------------- CORS ----------------
        print("== CORS（跨地址回退用） ==")
        origin = {"Origin": "http://192.168.5.6:58300"}
        st, hd, _ = http(base, "OPTIONS", "/api/v1/tracks", headers={**origin, "Access-Control-Request-Method": "GET", "Access-Control-Request-Headers": "authorization"})
        check("OPTIONS 预检 → 204", st == 204, str(st))
        check("预检 ACAO *", hd.get("access-control-allow-origin") == "*", str(hd))
        check("预检允许 Authorization 头", "authorization" in hd.get("access-control-allow-headers", "").lower(), str(hd.get("access-control-allow-headers")))
        check("预检允许 GET/POST/PUT/DELETE", all(m in hd.get("access-control-allow-methods", "") for m in ["GET", "POST", "PUT", "DELETE", "OPTIONS"]), str(hd.get("access-control-allow-methods")))
        st, hd, me = http(base, "GET", "/api/v1/me", token=admin_tok, headers=origin)
        check("跨域带 Bearer 请求成功 200", st == 200 and hd.get("access-control-allow-origin") == "*", str(st))
        check("跨域暴露 ETag/Content-Length", "etag" in hd.get("access-control-expose-headers", "").lower(), str(hd.get("access-control-expose-headers")))
        st, hd, _ = http(base, "GET", "/api/v1/tracks", token=admin_tok, headers={**origin, "Range": "bytes=0-1"})
        check("跨域请求列表接口成功", st == 200, str(st))
        st, hd, _ = http(base, "GET", "/healthz-not-exist", headers=origin)
        check("非 /api 路径不加 CORS 头", "access-control-allow-origin" not in hd, str(hd))

        # ---------------- 重启后持久化 ----------------
        print("== 重启与持久化 ==")
        srv.stop()
        srv2 = Server(a.bin, data_dir, port, disc_port)  # 不带 --public-url/--server-name，验证 data 里的设置优先
        check("重启成功", srv2.start())
        srv = srv2
        st, _, ping2 = http(base, "GET", "/api/v1/ping")
        check("重启后 serverId 不变", (ping2 or {}).get("serverId") == sid, f"{ping2} vs {sid}")
        st, _, net4 = http(base, "GET", "/api/v1/network")
        check("重启后显示名/公网地址沿用 net.json", net4.get("name") == "书房NAS" and any(e.get("url") == "http://nas.example.com:9999" for e in net4.get("endpoints", [])), str(net4))
        check("重启后 UDP 发现仍可用", isinstance(udp_discover(disc_port), dict))
        check("data/server_id 文件存在且内容一致", open(os.path.join(data_dir, "server_id"), encoding="utf-8").read().strip() == sid)
        st, _, login3 = http(base, "POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234"})
        tok2 = ((login3 or {}).get("data") or {}).get("token", "")
        st, _, me2 = http(base, "GET", "/api/v1/me", token=tok2)
        check("重启后原账号可登录", st == 200 and tok2 != "")

        # ---------------- 公网地址自动学习（外网 DDNS 登录 → Host 记下） ----------------
        print("== 公网地址自动学习（外网用 DDNS 域名登录 → 服务端自动记住 Host） ==")

        def raw_req(method, path, host, token=None, body=None, extra=None):
            c = httpclient.HTTPConnection("127.0.0.1", port, timeout=6)
            headers = {"Host": host}
            headers.update(extra or {})
            data = None
            if token:
                headers["Authorization"] = "Bearer " + token
            if body is not None:
                data = json.dumps(body).encode("utf-8")
                headers["Content-Type"] = "application/json"
            c.request(method, path, body=data, headers=headers)
            r = c.getresponse()
            b = r.read()
            c.close()
            try:
                j = json.loads(b.decode("utf-8"))
            except Exception:
                j = None
            return r.status, j

        st, _, _ = http(base, "PUT", "/api/v1/network/settings", token=tok2, body={"publicUrl": ""})
        check("先清掉手动公网地址", st == 200)
        st, _, n0 = http(base, "GET", "/api/v1/network")
        check("清掉手动公网地址后暂无公网端点", all(e["kind"] != "wan" for e in n0["endpoints"]), str(n0["endpoints"]))
        raw_req("GET", "/api/v1/network", "nas.zhutihome.cn:58300")
        raw_req("GET", "/api/v1/ping", "nas.zhutihome.cn:58300")
        st, _, g0 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        check("未登录请求的 Host 不被记住", (g0["data"].get("learnedPublicUrl") or "") == "" and (g0["data"].get("publicUrl") or "") == "", str(g0["data"]))
        st, _ = raw_req("GET", "/api/v1/me", "nas.zhutihome.cn:58300", token=tok2)
        check("已登录请求（Host=DDNS 域名）成功", st == 200, str(st))
        st, _, g1 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        check("学习为 http://nas.zhutihome.cn:58300（明文连接）", g1["data"].get("learnedPublicUrl") == "http://nas.zhutihome.cn:58300", str(g1["data"]))
        st, _, n1 = http(base, "GET", "/api/v1/network")
        w1 = [e for e in n1["endpoints"] if e["kind"] == "wan"]
        check("/api/v1/network 出现自动学习的公网端点", bool(w1) and w1[0]["url"] == "http://nas.zhutihome.cn:58300" and w1[0]["id"] == "wan:nas.zhutihome.cn:58300", str(w1))
        check("端点顺序仍为 LAN 在前 WAN 在后", n1["endpoints"][-1]["kind"] == "wan")

        # 客户端伪造 x-qn-tls 不能把明文连接伪装成 https
        raw_req("GET", "/api/v1/me", "spoof.example.com:58300", token=tok2, extra={"x-qn-tls": "1"})
        st, _, gs = http(base, "GET", "/api/v1/network/settings", token=tok2)
        check("伪造 x-qn-tls 头无效，仍按明文记为 http", gs["data"].get("learnedPublicUrl") == "http://spoof.example.com:58300", str(gs["data"].get("learnedPublicUrl")))

        # 私网 / 本地 / 裸 IP 不覆盖已学到的域名
        for h in ["192.168.5.6:58300", "10.1.2.3:58300", "127.0.0.1:58300", "localhost:58300", "nas.local:58300", "8.8.8.8:58300", "[fe80::1]:58300"]:
            raw_req("GET", "/api/v1/me", h, token=tok2)
        st, _, g2 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        check("私网/本地/裸 IP 的 Host 不覆盖已学到的域名", g2["data"].get("learnedPublicUrl") == "http://spoof.example.com:58300", str(g2["data"].get("learnedPublicUrl")))

        # 普通用户带新 DDNS 域名访问也可更新
        st, _ = raw_req("GET", "/api/v1/me", "music.example.com:58300", token=bob_tok)
        check("普通用户已登录请求也参与学习", st == 200, str(st))
        st, _, g3 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        check("学习到新域名 music.example.com", g3["data"].get("learnedPublicUrl") == "http://music.example.com:58300", str(g3["data"].get("learnedPublicUrl")))

        # 手动配置优先于学习值；清除后回到学习值
        http(base, "PUT", "/api/v1/network/settings", token=tok2, body={"publicUrl": "https://manual.example.com:58300"})
        st, _, n2 = http(base, "GET", "/api/v1/network")
        check("手动公网地址优先于自动学习", [e["url"] for e in n2["endpoints"] if e["kind"] == "wan"] == ["https://manual.example.com:58300"], str(n2["endpoints"]))
        http(base, "PUT", "/api/v1/network/settings", token=tok2, body={"publicUrl": ""})
        st, _, n3 = http(base, "GET", "/api/v1/network")
        check("清空手动后回落到自动学习的公网地址", [e["url"] for e in n3["endpoints"] if e["kind"] == "wan"] == ["http://music.example.com:58300"], str(n3["endpoints"]))

        # 重启后学习值保留
        srv.stop()
        srv3 = Server(a.bin, data_dir, port, disc_port)
        check("重启（验证学习持久化）", srv3.start())
        srv = srv3
        st, _, n4 = http(base, "GET", "/api/v1/network")
        check("重启后自动学习到的公网端点保留", any(e["kind"] == "wan" and e["url"] == "http://music.example.com:58300" for e in n4["endpoints"]), str(n4["endpoints"]))
        st, _, g4 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        check("重启后 learnedPublicUrl 保留", st == 200 and g4["data"].get("learnedPublicUrl") == "http://music.example.com:58300", f"{st} {g4}")
        st, _, n5 = http(base, "GET", "/api/v1/network")
        check("重启后仍只有端点列表无重复", len([e for e in n5["endpoints"] if e["kind"] == "wan"]) == 1)

        # ---------------- 域名更换 / 旧域名到期：记住最近可正常连接的网址 ----------------
        print("== 域名更换 / 旧域名到期：最新可连接地址生效、旧地址退位留档 ==")
        st, _ = raw_req("GET", "/api/v1/me", "newddns.example.org:58300", token=tok2)
        check("新域名（已登录）请求成功", st == 200, str(st))
        st, _, g5 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        d5 = g5["data"]
        check("最新公网地址立即切到新域名", d5.get("learnedPublicUrl") == "http://newddns.example.org:58300" and d5.get("publicUrl") == "http://newddns.example.org:58300", d5)
        check("旧域名退到历史（最新在前）", (d5.get("learnedHistory") or [None])[0] == "http://music.example.com:58300", d5.get("learnedHistory"))
        check("记录最近连通时间 learnedSeenAt > 0", isinstance(d5.get("learnedSeenAt"), int) and d5["learnedSeenAt"] > 0, d5.get("learnedSeenAt"))
        st, _, n6 = http(base, "GET", "/api/v1/network")
        check("端点只公布最新域名（旧域名不再出现）", [e["url"] for e in n6["endpoints"] if e["kind"] == "wan"] == ["http://newddns.example.org:58300"], n6["endpoints"])
        check("公开 /api/v1/network 不暴露历史列表", "learnedHistory" not in n6 and "observedHistory" not in n6)

        # 带 token 访问 /api/v1/network 也参与学习
        raw_req("GET", "/api/v1/network", "api-ddns.example.org:58300", token=tok2)
        st, _, g6 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        check("带 token 访问 /api/v1/network 的 Host 也被学习", g6["data"].get("learnedPublicUrl") == "http://api-ddns.example.org:58300", g6["data"].get("learnedPublicUrl"))
        raw_req("GET", "/api/v1/network", "anon.example.org:58300", None)
        st, _, g7 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        check("未登录 /api/v1/network 不覆盖已学地址", g7["data"].get("learnedPublicUrl") == "http://api-ddns.example.org:58300", g7["data"].get("learnedPublicUrl"))

        # 以最近一次成功连接为准：再通过 newddns 连通 → 最新回到 newddns，历史去重最新在前
        raw_req("GET", "/api/v1/me", "newddns.example.org:58300", token=tok2)
        st, _, g8 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        d8 = g8["data"]
        check("再次通过某域名连通后最新地址随之更新", d8.get("learnedPublicUrl") == "http://newddns.example.org:58300", d8.get("learnedPublicUrl"))
        hist = d8.get("learnedHistory") or []
        check("历史去重、最新在前、最多 5 条", bool(hist) and hist[0] == "http://api-ddns.example.org:58300" and len(hist) == len(set(hist)) and len(hist) <= 5, hist)

        # 重启后最新地址/历史/时间保留
        srv.stop()
        srv4 = Server(a.bin, data_dir, port, disc_port)
        check("重启（验证换域名记录持久化）", srv4.start())
        srv = srv4
        st, _, g9 = http(base, "GET", "/api/v1/network/settings", token=tok2)
        d9 = g9["data"]
        check(
            "重启后最新域名/历史/时间保留",
            d9.get("learnedPublicUrl") == "http://newddns.example.org:58300" and (d9.get("learnedHistory") or [None])[0] == "http://api-ddns.example.org:58300" and d9.get("learnedSeenAt", 0) > 0,
            d9,
        )
        st, _, n7 = http(base, "GET", "/api/v1/network")
        check("重启后端点仍只公布最新域名", [e["url"] for e in n7["endpoints"] if e["kind"] == "wan"] == ["http://newddns.example.org:58300"], n7["endpoints"])
    finally:
        srv.stop()
        shutil.rmtree(data_dir, ignore_errors=True)

    fallback_tests(a.bin, port)
    setup_tests(a.bin, port)

    print(f"\\n结果：{_C.ok} 通过，{_C.bad} 失败")
    if _C.fails:
        print("失败项：", _C.fails)
    sys.exit(0 if _C.bad == 0 else 1)


if __name__ == "__main__":
    main()
