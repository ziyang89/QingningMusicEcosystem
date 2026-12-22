#!/usr/bin/env python3
"""青柠音乐 · 外网访问开关端到端测试（应用过审要求，仅标准库，自带服务端进程）

覆盖：
  1. 默认外网访问关闭：GET /api/v1/network/settings 的 externalAccess=false；
     服务只监听 127.0.0.1 与局域网私有地址（不监听 0.0.0.0 / [::] 通配），局域网访问正常（127.0.0.1 可连）。
  2. 管理员 PUT { externalAccess: true } → 立即生效（无需重启）：出现通配监听（0.0.0.0 / [::]），127.0.0.1 仍可连。
  3. 再 PUT { externalAccess: false } → 立即收回通配监听，只剩回环 + 局域网私有地址。
  4. 鉴权：未登录 GET/PUT 401；普通用户 PUT 403（即使带上 externalAccess=true 也不生效）。
  5. 持久化：开启后重启仍为开启（通配监听）；关闭后重启为关闭（无通配监听）。

用法：python scripts/external_access_test.py [--bin path/to/qingning-music(.exe)]
默认二进制：server/target/release/qingning-music(.exe)，其次 server/target/debug/...
"""
import argparse
import os
import shutil
import socket
import subprocess
import sys
import tempfile
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _testkit import Checker, http_json  # noqa: E402

_C = Checker()
check = _C.check

WILDCARDS = {"0.0.0.0", "::", "*", ""}


def default_bin():
    exe = ".exe" if os.name == "nt" else ""
    for rel in (f"server/target/release/qingning-music{exe}", f"server/target/debug/qingning-music{exe}"):
        p = os.path.join(ROOT, rel)
        if os.path.isfile(p):
            return p
    return os.path.join(ROOT, f"server/target/release/qingning-music{exe}")


def listening_hosts(port):
    """返回本机正在监听指定 TCP 端口的地址主机部分集合（去括号；* / 0.0.0.0 / :: 为通配）"""
    found = set()
    suffix = f":{port}"
    if os.name == "nt":
        try:
            out = subprocess.run(
                ["netstat", "-ano", "-p", "tcp"], capture_output=True, text=True, timeout=20,
                encoding="utf-8", errors="ignore",
            ).stdout
        except Exception:
            out = ""
        for line in out.splitlines():
            parts = line.split()
            if len(parts) < 4 or parts[0].upper() != "TCP":
                continue
            local, state = parts[1], parts[3].upper()
            if not local.endswith(suffix) or "LISTEN" not in state:
                continue
            found.add(local[: -len(suffix)].strip("[]"))
        return found
    # Linux：优先 ss -ltnH，其次 /proc/net/tcp{,6}
    ss = shutil.which("ss")
    if ss:
        try:
            out = subprocess.run([ss, "-ltnH"], capture_output=True, text=True, timeout=10).stdout
            for line in out.splitlines():
                parts = line.split()
                if len(parts) < 4:
                    continue
                local = parts[3]
                if local.endswith(suffix):
                    found.add(local[: -len(suffix)].strip("[]"))
            if found:
                return found
        except Exception:
            pass
    for name, is6 in (("/proc/net/tcp", False), ("/proc/net/tcp6", True)):
        try:
            with open(name, "r", encoding="utf-8") as f:
                lines = f.readlines()[1:]
        except OSError:
            continue
        for ln in lines:
            parts = ln.split()
            if len(parts) < 4 or parts[3] != "0A":  # 0A = LISTEN
                continue
            addr_hex, port_hex = parts[1].split(":")
            if int(port_hex, 16) != port:
                continue
            if not is6:
                found.add(".".join(str(int(addr_hex[i : i + 2], 16)) for i in (6, 4, 2, 0)))
            else:
                if addr_hex == "0" * 32:
                    found.add("::")
                continue
    return found


def wildcard_listening(port):
    return any(h in WILDCARDS for h in listening_hosts(port))


class Server:
    def __init__(self, bin_path, data_dir, port, bind="0.0.0.0"):
        self.bin = bin_path
        self.data_dir = data_dir
        self.port = port
        self.bind = bind
        self.proc = None

    def start(self):
        args = [
            self.bin,
            "--bind", f"{self.bind}:{self.port}",
            "--data-dir", self.data_dir,
            "--admin-user", "admin",
            "--admin-password", "test1234",
            "--discover-port", "0",
        ]
        self.proc = subprocess.Popen(args, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        deadline = time.time() + 15
        while time.time() < deadline:
            if self.proc.poll() is not None:
                raise RuntimeError(f"服务端启动失败（exit={self.proc.returncode}）")
            try:
                st, _h, _d = http_json(self.base, "GET", "/api/v1/ping", timeout=2)
                if st == 200:
                    return
            except Exception:
                pass
            time.sleep(0.15)
        raise RuntimeError("等待服务端就绪超时")

    @property
    def base(self):
        return f"http://127.0.0.1:{self.port}"

    def stop(self):
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()
            try:
                self.proc.wait(timeout=8)
            except subprocess.TimeoutExpired:
                self.proc.kill()
                self.proc.wait(timeout=5)
        self.proc = None


def api(base, method, path, token=None, body=None):
    return http_json(base, method, path, token=token, body=body, timeout=10)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--bin", default=default_bin())
    ap.add_argument("--port", type=int, default=0)
    args = ap.parse_args()
    bin_path = args.bin
    if not os.path.isfile(bin_path):
        print(f"找不到服务端二进制：{bin_path}")
        sys.exit(2)

    port = args.port or (58361 + (os.getpid() % 300))
    data_dir = tempfile.mkdtemp(prefix="qn-ext-test-")
    srv = Server(bin_path, data_dir, port, bind="0.0.0.0")
    try:
        print(f"[启动] {bin_path}  port={port}")
        srv.start()

        # ---- 登录与设置读取 ----
        st, _h, d = api(srv.base, "POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234", "deviceId": "ext-test"})
        check("管理员登录 200", st == 200 and d.get("code") == 0, (st, d))
        tok = d["data"]["token"]

        st, _h, d = api(srv.base, "GET", "/api/v1/network/settings", token=tok)
        check("GET network/settings 200", st == 200, st)
        check("默认 externalAccess=false", d["data"].get("externalAccess") is False, d["data"].get("externalAccess"))

        # ---- 默认关闭：只监听 loopback + 局域网私有地址，无通配 ----
        hosts0 = listening_hosts(port)
        check("默认：127.0.0.1 在监听", "127.0.0.1" in hosts0, hosts0)
        check("默认：没有通配监听（0.0.0.0 / [::]）", not wildcard_listening(port), hosts0)
        check(
            "默认：有局域网私有地址监听（非仅回环）",
            any(h not in ("127.0.0.1", "::1") and h not in WILDCARDS for h in hosts0),
            hosts0,
        )
        st, _h, _d = api(srv.base, "GET", "/api/v1/ping")
        check("默认：局域网（回环）访问正常", st == 200, st)

        # ---- 开启：立即出现通配监听 ----
        st, _h, d = api(srv.base, "PUT", "/api/v1/network/settings", token=tok, body={"externalAccess": True})
        check("管理员 PUT externalAccess=true 200", st == 200 and d["data"].get("externalAccess") is True, (st, d))
        time.sleep(0.3)
        hosts1 = listening_hosts(port)
        check("开启后：出现通配监听（监听所有接口）", wildcard_listening(port), hosts1)
        check("开启后：127.0.0.1 仍可访问", "127.0.0.1" in hosts1 or wildcard_listening(port), hosts1)
        st, _h, d = api(srv.base, "GET", "/api/v1/network/settings", token=tok)
        check("开启后：GET 回读 externalAccess=true", d["data"].get("externalAccess") is True, d["data"].get("externalAccess"))

        # ---- 未登录 / 普通用户权限 ----
        st, _h, _d = api(srv.base, "GET", "/api/v1/network/settings")
        check("未登录 GET → 401", st == 401, st)
        st, _h, _d = api(srv.base, "PUT", "/api/v1/network/settings", body={"externalAccess": False})
        check("未登录 PUT → 401", st == 401, st)
        st, _h, d = api(srv.base, "POST", "/api/v1/users", token=tok, body={"username": "u_ext", "password": "user1234", "isAdmin": False})
        check("管理员创建普通用户 200", st == 200, (st, d))
        st, _h, d = api(srv.base, "POST", "/api/v1/auth/login", body={"username": "u_ext", "password": "user1234", "deviceId": "ext-test2"})
        utok = d["data"]["token"]
        st, _h, _d = api(srv.base, "PUT", "/api/v1/network/settings", token=utok, body={"externalAccess": False})
        check("普通用户 PUT → 403", st == 403, st)
        time.sleep(0.2)
        check("普通用户 PUT 不生效（仍是开启的通配监听）", wildcard_listening(port), listening_hosts(port))

        # ---- 关闭：立即收回通配监听 ----
        st, _h, d = api(srv.base, "PUT", "/api/v1/network/settings", token=tok, body={"externalAccess": False})
        check("管理员 PUT externalAccess=false 200", st == 200 and d["data"].get("externalAccess") is False, (st, d))
        time.sleep(0.3)
        hosts2 = listening_hosts(port)
        check("关闭后：无通配监听", not wildcard_listening(port), hosts2)
        check("关闭后：127.0.0.1 仍可访问", "127.0.0.1" in hosts2, hosts2)
        st, _h, _d = api(srv.base, "GET", "/api/v1/ping")
        check("关闭后：访问正常", st == 200, st)

        # ---- 持久化：开启 → 重启 → 仍开启；关闭 → 重启 → 仍关闭 ----
        st, _h, _d = api(srv.base, "PUT", "/api/v1/network/settings", token=tok, body={"externalAccess": True})
        srv.stop()
        srv.start()
        time.sleep(0.3)
        check("重启后保持开启（通配监听）", wildcard_listening(port), listening_hosts(port))
        st, _h, d = api(srv.base, "POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234", "deviceId": "ext-test"})
        tok = d["data"]["token"]
        st, _h, d = api(srv.base, "GET", "/api/v1/network/settings", token=tok)
        check("重启后 externalAccess=true", d["data"].get("externalAccess") is True, d["data"].get("externalAccess"))
        st, _h, _d = api(srv.base, "PUT", "/api/v1/network/settings", token=tok, body={"externalAccess": False})
        srv.stop()
        srv.start()
        time.sleep(0.3)
        check("关闭后重启：无通配监听", not wildcard_listening(port), listening_hosts(port))

        # ---- 显式 --bind 127.0.0.1（测试实例）：关闭外网也照旧只绑该地址 ----
        srv.stop()
        p2 = port + 1
        srv = Server(bin_path, data_dir, p2, bind="127.0.0.1")
        srv.start()
        time.sleep(0.3)
        check("显式 127.0.0.1 绑定：仅有回环监听", listening_hosts(p2) == {"127.0.0.1"}, listening_hosts(p2))
    finally:
        try:
            srv.stop()
        except Exception:
            pass
        shutil.rmtree(data_dir, ignore_errors=True)

    print(f"\n{'=' * 40}\nPASS {_C.ok}  FAIL {_C.bad}")
    if _C.bad:
        print("失败项：" + "；".join(_C.fails))
        sys.exit(1)


if __name__ == "__main__":
    main()
