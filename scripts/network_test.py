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
PASS = 0
FAIL = 0
FAILS = []


def check(name, cond, detail=""):
    global PASS, FAIL
    if cond:
        PASS += 1
        print(f"  PASS  {name}")
    else:
        FAIL += 1
        FAILS.append(name)
        print(f"  FAIL  {name}  {detail}")


def http(base, method, path, token=None, body=None, headers=None, timeout=10):
    h = dict(headers or {})
    data = None
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        h.setdefault("Content-Type", "application/json")
    if token:
        h["Authorization"] = "Bearer " + token
    req = urllib.request.Request(base + path, data=data, headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            b = resp.read()
            hd = {k.lower(): v for k, v in resp.headers.items()}
            try:
                return resp.status, hd, json.loads(b.decode("utf-8")) if b else None
            except Exception:
                return resp.status, hd, b
    except urllib.error.HTTPError as e:
        b = e.read()
        hd = {k.lower(): v for k, v in e.headers.items()}
        try:
            return e.code, hd, json.loads(b.decode("utf-8")) if b else None
        except Exception:
            return e.code, hd, b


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
    def __init__(self, bin_path, data_dir, port, disc_port, extra=None):
        self.bin = bin_path
        self.data_dir = data_dir
        self.port = port
        self.disc_port = disc_port
        self.extra = extra or []
        self.proc = None

    def start(self):
        args = [
            self.bin,
            "--bind", f"127.0.0.1:{self.port}",
            "--data-dir", self.data_dir,
            "--admin-user", "admin",
            "--admin-password", "test1234",
            "--discover-port", str(self.disc_port),
        ] + self.extra
        self.proc = subprocess.Popen(args, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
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


def main():
    ap = argparse.ArgumentParser()
    default_bin = os.path.join(ROOT, "server", "target", "debug", "qingning-music.exe" if os.name == "nt" else "qingning-music")
    ap.add_argument("--bin", default=default_bin)
    ap.add_argument("--port", type=int, default=58330)
    ap.add_argument("--disc-port", type=int, default=58329)
    a = ap.parse_args()
    assert os.path.isfile(a.bin), f"找不到服务端二进制：{a.bin}"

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
        check("network.version = 0.3.0", net.get("version") == "0.3.0", str(net.get("version")))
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
    finally:
        srv.stop()
        shutil.rmtree(data_dir, ignore_errors=True)

    print(f"\n结果：{PASS} 通过，{FAIL} 失败")
    if FAILS:
        print("失败项：", FAILS)
    sys.exit(0 if FAIL == 0 else 1)


if __name__ == "__main__":
    main()
