"""0.3.12 回归：扫码登录（未登录端出码 → 手机端已登录后扫码确认 → 发起端取回会话 token）。

覆盖：生成登录码（形状 / 不含账号密码）、轮询 pending → scanned → approved（一次性取回 token）、
token 与密码登录等价（/api/v1/me 同一账号、可直接访问业务接口）、取走后登录码即销毁、
拒绝流程、过期流程、未登录不能 scan/approve/deny、他账号扫过后不可被另一账号确认、
独立会话互不影响、生成限流（按 IP 10 次/分钟）。

自带服务端（独立数据目录 .hallmark/qrlogindata，端口 58316，登录码有效期调短为 5 秒），不依赖外部网络。
用法：python scripts/qrlogin_test.py [--bin server/target/release/qingning-music]
"""
import json
import os
import shutil
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)
BIN = os.path.join(ROOT, "server", "target", "release", "qingning-music.exe" if os.name == "nt" else "qingning-music")
if "--bin" in sys.argv:
    BIN = os.path.abspath(sys.argv[sys.argv.index("--bin") + 1])
os.makedirs(".hallmark", exist_ok=True)
dd = ".hallmark/qrlogindata"
if os.path.isdir(dd):
    shutil.rmtree(dd)
port = 58316
base = f"http://127.0.0.1:{port}"
TTL = 5
env = dict(
    os.environ,
    QN_BIND=f"127.0.0.1:{port}",
    QN_DATA_DIR=dd,
    QN_MUSIC_DIRS="testdata/music",
    QN_ADMIN_PASSWORD="test1234",
    QN_SCAN_ON_START="false",
    QN_QR_TTL_SECS=str(TTL),
)
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _testkit import Checker, http_json

_C = Checker()
chk = _C.check
UA_CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
UA_EDGE = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0"


def call(method, path, token=None, body=None, headers=None):
    st, _, j = http_json(base, method, path, token=token, body=body, headers=headers, timeout=30)
    return st, j


log = open(".hallmark/qrlogin-server.log", "w")
p = subprocess.Popen([BIN], env=env, stdout=log, stderr=subprocess.STDOUT)
try:
    for _ in range(100):
        try:
            call("GET", "/api/v1/health")
            break
        except Exception:
            time.sleep(0.2)

    # ---------- 准备：管理员 admin + 普通账号 bob
    _, j = call("POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234"})
    adm = j["data"]["token"]
    st, j = call("POST", "/api/v1/users", adm, {"username": "bob", "password": "bobpass123", "displayName": "Bob"})
    chk("admin can create bob", st == 200, f"{st} {str(j)[:120]}")
    st, j = call("POST", "/api/v1/auth/login", body={"username": "bob", "password": "bobpass123"})
    bob = j["data"]["token"]
    chk("bob can login", st == 200, f"{st} {str(j)[:120]}")

    # ---------- 生成登录码
    st, j = call("POST", "/api/v1/auth/qr", body={"kind": "web"}, headers={"User-Agent": UA_CHROME})
    chk("create qr login code returns 200", st == 200 and j.get("code") == 0, f"{st} {str(j)[:140]}")
    d = j["data"]
    code = d.get("code", "")
    chk("code is 32 hex chars (128-bit)", len(code) == 32 and all(c in "0123456789abcdef" for c in code), code)
    chk("qr payload is qingning://login?code=<code>", d.get("qr") == f"qingning://login?code={code}", d.get("qr", ""))
    chk("qr payload contains no credentials", "admin" not in d.get("qr", "") and "test1234" not in d.get("qr", "") and "token" not in d.get("qr", ""))
    chk("expiresIn matches server ttl", d.get("expiresIn") == TTL and d.get("expiresAt", 0) > 0, str(d)[:140])
    chk("device label derived from User-Agent", d.get("device") == "Chrome · Windows", d.get("device", ""))
    chk("kind echoed back", d.get("kind") == "web", d.get("kind", ""))

    # 无请求体 / 自定义设备名
    st, j = call("POST", "/api/v1/auth/qr", headers={"User-Agent": UA_EDGE})
    chk("create works without body, UA fallback to Edge · Windows", st == 200 and j["data"]["device"] == "Edge · Windows" and j["data"]["kind"] == "web", f"{st} {str(j)[:140]}")
    st, j = call("POST", "/api/v1/auth/qr", body={"kind": "tv", "device": "客厅电视"}, headers={"User-Agent": UA_EDGE})
    chk("create honours explicit kind/device", st == 200 and j["data"]["kind"] == "tv" and j["data"]["device"] == "客厅电视", f"{st} {str(j)[:140]}")

    # ---------- 轮询：pending
    st, j = call("GET", f"/api/v1/auth/qr/{code}")
    chk("poll new code -> pending", st == 200 and j["data"]["status"] == "pending", f"{st} {str(j)[:140]}")
    chk("pending poll leaks no token", "token" not in j["data"] and "user" not in j["data"], str(j["data"])[:140])

    # ---------- 未登录不能扫 / 确认 / 拒绝
    st, j = call("POST", f"/api/v1/auth/qr/{code}/scan")
    chk("scan without login -> 401", st == 401, f"{st} {str(j)[:100]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code}/approve")
    chk("approve without login -> 401", st == 401, f"{st} {str(j)[:100]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code}/deny")
    chk("deny without login -> 401", st == 401, f"{st} {str(j)[:100]}")

    # ---------- 手机端（bob）扫码 → scanned → 确认 → approved
    st, j = call("POST", f"/api/v1/auth/qr/{code}/scan", bob)
    sd = j.get("data") or {}
    chk("scan marks code scanned", st == 200 and sd.get("status") == "scanned", f"{st} {str(j)[:140]}")
    chk("scan shows requester device + ip + approver", sd.get("device") == "Chrome · Windows" and sd.get("ip") == "127.0.0.1" and sd.get("kind") == "web" and sd.get("approver", {}).get("username") == "bob", str(sd)[:200])
    chk("scan returns remaining ttl", isinstance(sd.get("expiresIn"), int) and 0 < sd.get("expiresIn") <= TTL, str(sd.get("expiresIn")))

    st, j = call("GET", f"/api/v1/auth/qr/{code}")
    chk("poll after scan -> scanned with approver (no token yet)", st == 200 and j["data"]["status"] == "scanned" and j["data"].get("approver", {}).get("username") == "bob" and "token" not in j["data"], f"{st} {str(j)[:160]}")

    # 别的账号（admin）扫过之后不能替 bob 确认
    st, j = call("POST", f"/api/v1/auth/qr/{code}/approve", adm)
    chk("different account cannot approve a code scanned by bob", st == 409 and "其他账号" in j.get("msg", ""), f"{st} {str(j)[:120]}")

    st, j = call("POST", f"/api/v1/auth/qr/{code}/approve", bob)
    chk("bob approves the code", st == 200 and j["data"]["status"] == "approved" and j["data"]["device"] == "Chrome · Windows", f"{st} {str(j)[:140]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code}/approve", bob)
    chk("double approve -> 409", st == 409, f"{st} {str(j)[:120]}")

    # ---------- 发起端轮询取回 token（一次性）
    st, j = call("GET", f"/api/v1/auth/qr/{code}", headers={"User-Agent": UA_CHROME, "Host": f"127.0.0.1:{port}"})
    rd = j.get("data") or {}
    tok = rd.get("token", "")
    chk("poll after approve -> approved with token + user", st == 200 and rd.get("status") == "approved" and len(tok) >= 32 and rd.get("user", {}).get("username") == "bob", f"{st} {str(j)[:160]}")
    chk("issued token is a brand-new session (not the approver's token)", tok != bob and tok != adm, tok[:12])
    chk("delivered user matches approver account", rd.get("user", {}).get("displayName") == "Bob" and rd.get("user", {}).get("isAdmin") is False, str(rd.get("user"))[:160])

    st, j = call("GET", f"/api/v1/auth/qr/{code}")
    chk("second poll after delivery -> expired (code burnt)", st == 200 and j["data"]["status"] == "expired" and "token" not in j["data"], f"{st} {str(j)[:140]}")

    st, j = call("GET", "/api/v1/auth/qr/" + "0" * 32)
    chk("poll unknown code -> expired", st == 200 and j["data"]["status"] == "expired", f"{st} {str(j)[:140]}")

    # ---------- 签发的 token 与密码登录等价
    st, j = call("GET", "/api/v1/me", tok)
    chk("issued token works on /api/v1/me as bob", st == 200 and j["data"]["user"]["username"] == "bob", f"{st} {str(j)[:140]}")
    st, j = call("GET", "/api/v1/playlists", tok)
    chk("issued token can call business APIs", st == 200, f"{st} {str(j)[:120]}")
    st, j = call("POST", "/api/v1/auth/logout", tok)
    st, j = call("GET", "/api/v1/me", tok)
    chk("issued token can be logged out independently", st == 401, f"{st} {str(j)[:100]}")
    st, j = call("GET", "/api/v1/me", bob)
    chk("approver's own session is unaffected", st == 200, f"{st} {str(j)[:100]}")

    # ---------- 拒绝流程
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "tv", "device": "客厅电视"})
    code2 = j["data"]["code"]
    call("POST", f"/api/v1/auth/qr/{code2}/scan", adm)
    st, j = call("POST", f"/api/v1/auth/qr/{code2}/deny", adm)
    chk("deny works after scan", st == 200 and j["data"]["status"] == "denied", f"{st} {str(j)[:120]}")
    st, j = call("GET", f"/api/v1/auth/qr/{code2}")
    chk("poll after deny -> denied without token", st == 200 and j["data"]["status"] == "denied" and "token" not in j["data"], f"{st} {str(j)[:140]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code2}/approve", adm)
    chk("approve after deny -> 400", st == 400 and "拒绝" in j.get("msg", ""), f"{st} {str(j)[:120]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code2}/scan", adm)
    chk("rescan denied code -> 400", st == 400, f"{st} {str(j)[:120]}")

    # 未扫码直接确认也允许（缺省「扫后即确认」场景）
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "tv"})
    code3 = j["data"]["code"]
    st, j = call("POST", f"/api/v1/auth/qr/{code3}/approve", adm)
    chk("approve without prior scan is allowed", st == 200, f"{st} {str(j)[:120]}")
    st, j = call("GET", f"/api/v1/auth/qr/{code3}")
    chk("poll picks up directly-approved code", st == 200 and j["data"]["status"] == "approved" and j["data"]["token"] and j["data"]["user"]["username"] == "admin", f"{st} {str(j)[:140]}")
    direct_tok = j["data"].get("token", "")
    st, j = call("GET", "/api/v1/me", direct_tok)
    chk("direct-approve token belongs to admin", st == 200 and j["data"]["user"]["username"] == "admin", f"{st} {str(j)[:140]}")

    # ---------- 多个登录码互不影响
    _, j1 = call("POST", "/api/v1/auth/qr", body={"kind": "web", "device": "A"})
    _, j2 = call("POST", "/api/v1/auth/qr", body={"kind": "web", "device": "B"})
    c1, c2 = j1["data"]["code"], j2["data"]["code"]
    call("POST", f"/api/v1/auth/qr/{c1}/approve", adm)
    st, j = call("GET", f"/api/v1/auth/qr/{c2}")
    chk("other session still pending after first approved", st == 200 and j["data"]["status"] == "pending", f"{st} {str(j)[:120]}")
    st, j = call("GET", f"/api/v1/auth/qr/{c1}")
    chk("first session delivers its own token", st == 200 and j["data"]["status"] == "approved" and j["data"]["token"] != direct_tok, f"{st} {str(j)[:120]}")

    # ---------- 扫码：(未知 / 已消耗的码) → 404
    st, j = call("POST", f"/api/v1/auth/qr/{c1}/scan", adm)
    chk("scan consumed code -> 404", st == 404 and "失效" in j.get("msg", ""), f"{st} {str(j)[:120]}")

    # ---------- 过期流程（TTL=5s，等过期后：poll -> expired，scan/approve -> 404）
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "web"})
    c_exp = j["data"]["code"]
    time.sleep(TTL + 0.6)
    st, j = call("GET", f"/api/v1/auth/qr/{c_exp}")
    chk("poll after ttl -> expired", st == 200 and j["data"]["status"] == "expired", f"{st} {str(j)[:140]}")
    st, j = call("POST", f"/api/v1/auth/qr/{c_exp}/scan", adm)
    chk("scan expired code -> 404", st == 404 and "失效" in j.get("msg", ""), f"{st} {str(j)[:120]}")
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "web"})
    c_exp2 = j["data"]["code"]
    time.sleep(TTL + 0.6)
    st, j = call("POST", f"/api/v1/auth/qr/{c_exp2}/approve", adm)
    chk("approve expired code -> 404 (no session issued)", st == 404, f"{st} {str(j)[:120]}")

    # ---------- 生成限流：同一 IP 每分钟最多 10 个
    seen429 = False
    created = 0
    for _ in range(14):
        st, j = call("POST", "/api/v1/auth/qr", body={"kind": "web"})
        if st == 429:
            seen429 = True
            chk("rate limit returns 42900 with hint", j.get("code") == 42900 and "频繁" in j.get("msg", ""), str(j)[:120])
            break
        if st == 200:
            created += 1
        else:
            chk("unexpected status while probing rate limit", False, f"{st} {str(j)[:100]}")
            break
    chk("qr create rate limited after 10/min", seen429 and created <= 10, f"created={created} seen429={seen429}")

    print(f"\n==== {_C.ok} passed, {_C.bad} failed ====")
    if _C.bad:
        print("FAILED:", "; ".join(_C.fails))
        sys.exit(1)
finally:
    p.terminate()
    try:
        p.wait(timeout=5)
    except Exception:
        p.kill()
