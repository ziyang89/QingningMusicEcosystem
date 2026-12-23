"""0.3.12/0.3.13 回归：扫码登录（未登录端出码 → 手机端已登录后扫码确认 → 发起端取回会话 token）。

覆盖：生成登录码（形状 / 不含账号密码）、轮询 pending → scanned → approved（交付 token、重复窗口内幂等重试）、
token 与密码登录等价（/api/v1/me 同一账号、可直接访问业务接口）、重复窗口过后登录码销毁、
拒绝流程、过期流程、未登录不能 scan/approve/deny、他账号扫过的码不可抢占 / 不可代确认 / 不可代拒绝、
未扫码不可拒绝、临近过期确认仍有交付宽限、已确认未取走的码过期后销毁、发起端 DELETE 撤销（含撤销未取走会话）、
独立会话互不影响、并发上限满时淘汰最早的码、生成限流（按 IP 10 次/分钟）。

自带服务端（独立数据目录 .hallmark/qrlogindata，端口 58316），不依赖外部网络。
用法：python scripts/qrlogin_test.py [--bin server/target/release/qingning-music]
"""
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
GRACE = 3
REPEAT = 1
env_base = dict(
    os.environ,
    QN_BIND=f"127.0.0.1:{port}",
    QN_DATA_DIR=dd,
    QN_MUSIC_DIRS="testdata/music",
    QN_ADMIN_PASSWORD="test1234",
    QN_SCAN_ON_START="false",
    QN_QR_TTL_SECS=str(TTL),
)
for _k in ("QN_QR_GRACE_SECS", "QN_QR_REPEAT_SECS", "QN_QR_MAX_ACTIVE", "QN_QR_RATE_MAX"):
    env_base.pop(_k, None)
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _testkit import Checker, http_json

_C = Checker()
chk = _C.check
UA_CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
UA_EDGE = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0"


def call(method, path, token=None, body=None, headers=None):
    st, _, j = http_json(base, method, path, token=token, body=body, headers=headers, timeout=30)
    return st, j


procs = []
logs = []


def start_server(log_name, extra=None):
    """启动一个独立服务端进程（同一数据目录）；返回进程句柄"""
    env = dict(env_base)
    for k, v in (extra or {}).items():
        env[k] = str(v)
    log = open(f".hallmark/{log_name}", "w")
    logs.append(log)
    p = subprocess.Popen([BIN], env=env, stdout=log, stderr=subprocess.STDOUT)
    procs.append(p)
    for _ in range(100):
        try:
            call("GET", "/api/v1/health")
            return p
        except Exception:
            time.sleep(0.2)
    raise RuntimeError("server did not start")


def stop_server(p):
    if p.poll() is None:
        p.terminate()
        try:
            p.wait(timeout=5)
        except Exception:
            p.kill()


p = start_server("qrlogin-server.log", {"QN_QR_GRACE_SECS": GRACE, "QN_QR_REPEAT_SECS": REPEAT, "QN_QR_RATE_MAX": 40})
try:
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
    st, j = call("POST", f"/api/v1/auth/qr/{code}/deny", bob)
    chk("deny before scan -> 400 (must scan first)", st == 400 and "扫码" in j.get("msg", ""), f"{st} {str(j)[:120]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code}/scan", bob)
    sd = j.get("data") or {}
    chk("scan marks code scanned", st == 200 and sd.get("status") == "scanned", f"{st} {str(j)[:140]}")
    chk("scan shows requester device + ip + approver", sd.get("device") == "Chrome · Windows" and sd.get("ip") == "127.0.0.1" and sd.get("kind") == "web" and sd.get("approver", {}).get("username") == "bob", str(sd)[:200])
    chk("scan returns remaining ttl", isinstance(sd.get("expiresIn"), int) and 0 < sd.get("expiresIn") <= TTL, str(sd.get("expiresIn")))
    st, j = call("POST", f"/api/v1/auth/qr/{code}/scan", bob)
    chk("same account rescan is idempotent", st == 200 and j["data"]["status"] == "scanned", f"{st} {str(j)[:120]}")

    st, j = call("GET", f"/api/v1/auth/qr/{code}")
    chk("poll after scan -> scanned with approver (no token yet)", st == 200 and j["data"]["status"] == "scanned" and j["data"].get("approver", {}).get("username") == "bob" and "token" not in j["data"], f"{st} {str(j)[:160]}")

    # 已被 bob 扫过：别的账号不能抢占 / 代确认 / 代拒绝
    st, j = call("POST", f"/api/v1/auth/qr/{code}/scan", adm)
    chk("other account cannot take over scanned code (scan -> 409)", st == 409 and "其他账号" in j.get("msg", ""), f"{st} {str(j)[:120]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code}/approve", adm)
    chk("different account cannot approve a code scanned by bob (409)", st == 409 and "其他账号" in j.get("msg", ""), f"{st} {str(j)[:120]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code}/deny", adm)
    chk("different account cannot deny a code scanned by bob (409)", st == 409 and "其他账号" in j.get("msg", ""), f"{st} {str(j)[:120]}")

    st, j = call("POST", f"/api/v1/auth/qr/{code}/approve", bob)
    chk("bob approves the code", st == 200 and j["data"]["status"] == "approved" and j["data"]["device"] == "Chrome · Windows", f"{st} {str(j)[:140]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code}/approve", bob)
    chk("double approve -> 409", st == 409, f"{st} {str(j)[:120]}")

    # ---------- 发起端轮询取回 token（首次交付 + 幂等重试）
    st, j = call("GET", f"/api/v1/auth/qr/{code}", headers={"User-Agent": UA_CHROME, "Host": f"127.0.0.1:{port}"})
    rd = j.get("data") or {}
    tok = rd.get("token", "")
    chk("poll after approve -> approved with token + user", st == 200 and rd.get("status") == "approved" and len(tok) >= 32 and rd.get("user", {}).get("username") == "bob", f"{st} {str(j)[:160]}")
    chk("issued token is a brand-new session (not the approver's token)", tok != bob and tok != adm, tok[:12])
    chk("delivered user matches approver account", rd.get("user", {}).get("displayName") == "Bob" and rd.get("user", {}).get("isAdmin") is False, str(rd.get("user"))[:160])

    st, j = call("GET", f"/api/v1/auth/qr/{code}")
    chk("re-poll within repeat window -> idempotent same token", st == 200 and j["data"]["status"] == "approved" and j["data"].get("token") == tok, f"{st} {str(j)[:140]}")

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

    # 重复窗口过后：登录码销毁
    time.sleep(REPEAT + 1.3)
    st, j = call("GET", f"/api/v1/auth/qr/{code}")
    chk("poll after repeat window -> expired (code burnt)", st == 200 and j["data"]["status"] == "expired" and "token" not in j["data"], f"{st} {str(j)[:140]}")

    # ---------- 拒绝流程
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "tv", "device": "客厅电视"})
    code2 = j["data"]["code"]
    call("POST", f"/api/v1/auth/qr/{code2}/scan", adm)
    st, j = call("POST", f"/api/v1/auth/qr/{code2}/deny", adm)
    chk("deny works after scan", st == 200 and j["data"]["status"] == "denied", f"{st} {str(j)[:120]}")
    st, j = call("POST", f"/api/v1/auth/qr/{code2}/deny", adm)
    chk("re-deny is idempotent", st == 200 and j["data"]["status"] == "denied", f"{st} {str(j)[:120]}")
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

    # ---------- 扫码：(已消耗的码，重复窗口过后登录码已销毁) → 404
    time.sleep(REPEAT + 1.3)
    st, j = call("GET", f"/api/v1/auth/qr/{c1}")
    chk("delivered code expires after repeat window", st == 200 and j["data"]["status"] == "expired", f"{st} {str(j)[:120]}")
    st, j = call("POST", f"/api/v1/auth/qr/{c1}/scan", adm)
    chk("scan consumed code -> 404", st == 404 and "失效" in j.get("msg", ""), f"{st} {str(j)[:120]}")

    # ---------- 发起端撤销（DELETE）
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "web"})
    c_rev = j["data"]["code"]
    call("POST", f"/api/v1/auth/qr/{c_rev}/scan", bob)
    st, j = call("DELETE", f"/api/v1/auth/qr/{c_rev}")
    chk("initiator revoke removes pending/scanned code", st == 200 and j["data"]["revoked"] is True, f"{st} {str(j)[:120]}")
    st, j = call("GET", f"/api/v1/auth/qr/{c_rev}")
    chk("poll revoked code -> expired", st == 200 and j["data"]["status"] == "expired", f"{st} {str(j)[:120]}")
    st, j = call("POST", f"/api/v1/auth/qr/{c_rev}/approve", bob)
    chk("approve revoked code -> 404", st == 404, f"{st} {str(j)[:120]}")

    # 已确认但未取走时撤销：会话一并撤销（发起端拿不到 token）
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "web"})
    c_rev2 = j["data"]["code"]
    call("POST", f"/api/v1/auth/qr/{c_rev2}/approve", adm)
    st, j = call("DELETE", f"/api/v1/auth/qr/{c_rev2}")
    chk("revoke after approve-before-delivery still returns ok", st == 200 and j["data"]["revoked"] is True, f"{st} {str(j)[:120]}")
    st, j = call("GET", f"/api/v1/auth/qr/{c_rev2}")
    chk("poll revoked (approved, undelivered) code -> expired without token", st == 200 and j["data"]["status"] == "expired" and "token" not in j["data"], f"{st} {str(j)[:140]}")

    # 已取走 token 后再撤销：不回收已交付的会话
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "web"})
    c_rev3 = j["data"]["code"]
    call("POST", f"/api/v1/auth/qr/{c_rev3}/approve", adm)
    _, j = call("GET", f"/api/v1/auth/qr/{c_rev3}")
    tok3 = j["data"].get("token", "")
    st, j = call("DELETE", f"/api/v1/auth/qr/{c_rev3}")
    st2, j2 = call("GET", "/api/v1/me", tok3)
    chk("revoke after delivery does not kill issued session", st == 200 and st2 == 200 and j2["data"]["user"]["username"] == "admin", f"{st}/{st2} {str(j2)[:100]}")

    # ---------- 临近过期确认：交付宽限保证发起端仍能取到（按服务端 expiresAt 对齐，避免秒级取整导致抖动）
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "tv"})
    c_grace = j["data"]["code"]
    exp_at = j["data"]["expiresAt"]
    time.sleep(max(0.0, exp_at - 0.8 - time.time()))  # 到期前约 0.8 秒扫码确认
    st, j = call("POST", f"/api/v1/auth/qr/{c_grace}/scan", adm)
    chk("scan just before ttl still works", st == 200, f"{st} {str(j)[:100]}")
    st, j = call("POST", f"/api/v1/auth/qr/{c_grace}/approve", adm)
    chk("approve just before ttl still works", st == 200, f"{st} {str(j)[:100]}")
    time.sleep(max(0.0, exp_at + 0.7 - time.time()))  # 此时已超过原 expiresAt，但在交付宽限（GRACE=3）内
    st, j = call("GET", f"/api/v1/auth/qr/{c_grace}")
    chk("approve near ttl: delivery grace keeps code alive past original ttl", st == 200 and j["data"]["status"] == "approved" and len(j["data"].get("token", "")) >= 32, f"{st} {str(j)[:140]}")

    # ---------- 已确认但一直没人取走的码：过期后销毁（不会留下可用会话）
    _, j = call("POST", "/api/v1/auth/qr", body={"kind": "web"})
    c_undel = j["data"]["code"]
    call("POST", f"/api/v1/auth/qr/{c_undel}/approve", adm)
    time.sleep(TTL + 0.8)
    st, j = call("GET", f"/api/v1/auth/qr/{c_undel}")
    chk("undelivered approved code expires", st == 200 and j["data"]["status"] == "expired" and "token" not in j["data"], f"{st} {str(j)[:140]}")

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

    stop_server(p)
    # 等端口释放，避免下一个实例启动时抢不到端口
    time.sleep(0.4)

    # ---------- 并发上限：满时淘汰最早过期的码（不会把所有人生成都挡掉）
    p2 = start_server("qrlogin-server-evict.log", {"QN_QR_MAX_ACTIVE": 3, "QN_QR_RATE_MAX": 20})
    _, j = call("POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234"})
    adm2 = j["data"]["token"]
    codes = []
    for _ in range(4):
        st, j = call("POST", "/api/v1/auth/qr", body={"kind": "web"})
        chk("create under eviction cap succeeds", st == 200, f"{st} {str(j)[:100]}")
        codes.append(j["data"]["code"])
    st, j = call("GET", f"/api/v1/auth/qr/{codes[0]}")
    chk("full pool evicts the oldest code (not 429)", st == 200 and j["data"]["status"] == "expired", f"{st} {str(j)[:120]}")
    st, j = call("GET", f"/api/v1/auth/qr/{codes[3]}")
    chk("newest code survives eviction", st == 200 and j["data"]["status"] == "pending", f"{st} {str(j)[:120]}")
    stop_server(p2)
    time.sleep(0.4)

    # ---------- 生成限流：同一 IP 每分钟最多 10 个（默认值，不覆盖）
    p3 = start_server("qrlogin-server-rate.log")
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
    chk("qr create rate limited after 10/min", seen429 and created == 10, f"created={created} seen429={seen429}")
    stop_server(p3)

    print(f"\n==== {_C.ok} passed, {_C.bad} failed ====")
    if _C.bad:
        print("FAILED:", "; ".join(_C.fails))
        sys.exit(1)
finally:
    for proc in procs:
        try:
            stop_server(proc)
        except Exception:
            pass
    for lg in logs:
        try:
            lg.close()
        except Exception:
            pass
