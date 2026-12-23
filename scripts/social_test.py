"""0.3.10 回归：歌单 / 跨端播放进度 / 自助改密 / 推荐 / 媒体短效令牌 / 限流。

自带服务端（独立数据目录 .hallmark/socialdata，端口 58314），不依赖外部网络。
用法：python scripts/social_test.py [--bin server/target/release/qingning-music]
"""
import hashlib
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
dd = ".hallmark/socialdata"
if os.path.isdir(dd):
    shutil.rmtree(dd)
port = 58314
base = f"http://127.0.0.1:{port}"
env = dict(
    os.environ,
    QN_BIND=f"127.0.0.1:{port}",
    QN_DATA_DIR=dd,
    QN_MUSIC_DIRS="testdata/music",
    QN_ADMIN_PASSWORD="test1234",
    QN_SCAN_ON_START="true",
)
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _testkit import Checker, http_json

_C = Checker()
chk = _C.check


def call(method, path, token=None, body=None):
    st, _, j = http_json(base, method, path, token=token, body=body, timeout=30)
    return st, j


log = open(".hallmark/social-server.log", "w")
p = subprocess.Popen([BIN], env=env, stdout=log, stderr=subprocess.STDOUT)
try:
    for _ in range(100):
        try:
            call("GET", "/api/v1/health")
            break
        except Exception:
            time.sleep(0.2)

    # ---------- 登录 + 准备曲目
    _, j = call("POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234"})
    adm = j["data"]["token"]
    admin_id = j["data"]["user"]["id"]
    for _ in range(100):
        _, s = call("GET", "/api/v1/library/status", adm)
        if s["data"]["state"] != "scanning":
            break
        time.sleep(0.2)
    _, tr = call("GET", "/api/v1/tracks?size=20", adm)
    tracks = tr["data"]["list"]
    chk("library has >= 4 fixture tracks", len(tracks) >= 4, str(len(tracks)))
    t1, t2, t3, t4 = [t["id"] for t in tracks[:4]]
    d1 = tracks[0]["durationMs"]

    # ---------- 歌单：CRUD + 校验
    st, j = call("GET", "/api/v1/playlists", adm)
    chk("fresh account has no playlists", st == 200 and j["data"]["total"] == 0 and j["data"]["list"] == [], str(j)[:160])
    st, j = call("POST", "/api/v1/playlists", adm, {"name": "  夜跑歌单  ", "description": "跑步时听"})
    chk("create playlist trims name", st == 200 and j["data"]["name"] == "夜跑歌单" and j["data"]["description"] == "跑步时听" and j["data"]["trackCount"] == 0 and j["data"]["coverUri"] is None, str(j)[:200])
    pl = j["data"]["id"]
    st, j = call("POST", "/api/v1/playlists", adm, {"name": "   "})
    chk("reject empty playlist name", st == 400, f"{st} {j}")
    st, j = call("POST", "/api/v1/playlists", adm, {"name": "x" * 61})
    chk("reject too-long playlist name", st == 400, f"{st}")
    st, j = call("POST", "/api/v1/playlists", adm, {"name": "x" * 60})
    chk("accept 60-char playlist name", st == 200, f"{st}")
    pl_long = j["data"]["id"]
    st, j = call("POST", "/api/v1/playlists", adm, {"name": "简介太长", "description": "d" * 201})
    chk("reject too-long description", st == 400, f"{st}")

    # 加歌（批量去重 + 单首追加）
    st, j = call("POST", f"/api/v1/playlists/{pl}/tracks", adm, {"trackIds": [t1, t2, t1]})
    chk("add tracks dedupes", st == 200 and j["data"]["added"] == 2 and j["data"]["playlist"]["trackCount"] == 2, str(j)[:200])
    st, j = call("POST", f"/api/v1/playlists/{pl}/tracks", adm, {"trackId": t3})
    chk("add single track appends", st == 200 and j["data"]["added"] == 1 and j["data"]["playlist"]["trackCount"] == 3, str(j)[:200])
    st, j = call("POST", f"/api/v1/playlists/{pl}/tracks", adm, {"trackId": t3})
    chk("adding existing track is idempotent", st == 200 and j["data"]["added"] == 0 and j["data"]["playlist"]["trackCount"] == 3, str(j)[:200])
    st, j = call("POST", f"/api/v1/playlists/{pl}/tracks", adm, {})
    chk("reject empty add request", st == 400, f"{st}")
    st, j = call("POST", f"/api/v1/playlists/{pl}/tracks", adm, {"trackId": "no-such-track"})
    chk("reject unknown track (404)", st == 404, f"{st} {j}")

    st, j = call("GET", f"/api/v1/playlists/{pl}", adm)
    order = [t["id"] for t in j["data"]["tracks"]]
    chk("playlist detail keeps insertion order", st == 200 and order == [t1, t2, t3] and j["data"]["trackCount"] == 3, str(order))
    chk("playlist tracks are full TrackDto", j["data"]["tracks"][0].get("streamUri", "").startswith("/api/v1/stream/") and "isFavorite" in j["data"]["tracks"][0], str(j["data"]["tracks"][0])[:160])

    # 排序
    st, j = call("PUT", f"/api/v1/playlists/{pl}/tracks/order", adm, {"trackIds": [t3, t1, t2]})
    chk("reorder playlist", st == 200 and j["data"]["trackCount"] == 3, str(j)[:160])
    _, j = call("GET", f"/api/v1/playlists/{pl}", adm)
    chk("reorder persisted", [t["id"] for t in j["data"]["tracks"]] == [t3, t1, t2], str([t["id"] for t in j["data"]["tracks"]]))
    st, j = call("PUT", f"/api/v1/playlists/{pl}/tracks/order", adm, {"trackIds": [t3, t1]})
    chk("reorder rejects partial list", st == 400, f"{st} {j}")
    st, j = call("PUT", f"/api/v1/playlists/{pl}/tracks/order", adm, {"trackIds": [t3, t1, t1]})
    chk("reorder rejects duplicates", st == 400, f"{st} {j}")

    # 移除
    st, j = call("DELETE", f"/api/v1/playlists/{pl}/tracks/{t1}", adm)
    chk("remove track from playlist", st == 200 and j["data"]["removed"] is True and j["data"]["playlist"]["trackCount"] == 2, str(j)[:160])
    _, j = call("GET", f"/api/v1/playlists/{pl}", adm)
    chk("track removal compacts order", [t["id"] for t in j["data"]["tracks"]] == [t3, t2], str([t["id"] for t in j["data"]["tracks"]]))
    st, j = call("DELETE", f"/api/v1/playlists/{pl}/tracks/{t1}", adm)
    chk("removing absent track is idempotent", st == 200 and j["data"]["removed"] is False, f"{st} {j}")

    # 改名 / 简介
    st, j = call("PUT", f"/api/v1/playlists/{pl}", adm, {"name": "清晨慢跑", "description": "新的简介"})
    chk("update playlist name/desc", st == 200 and j["data"]["name"] == "清晨慢跑" and j["data"]["description"] == "新的简介", str(j)[:160])
    st, j = call("PUT", f"/api/v1/playlists/{pl}", adm, {})
    chk("reject empty playlist update", st == 400, f"{st}")
    st, j = call("PUT", "/api/v1/playlists/nope", adm, {"name": "x"})
    chk("update missing playlist -> 404", st == 404, f"{st}")

    # 列表按更新时间倒序 + 封面取自第一首
    st, j = call("GET", "/api/v1/playlists", adm)
    chk("list playlists includes both", st == 200 and j["data"]["total"] == 2 and {x["id"] for x in j["data"]["list"]} == {pl, pl_long}, str(j)[:200])
    time.sleep(1.1)
    call("PUT", f"/api/v1/playlists/{pl_long}", adm, {"description": "刚刚更新"})
    _, j = call("GET", "/api/v1/playlists", adm)
    chk("list playlists sorted by updatedAt desc", j["data"]["list"][0]["id"] == pl_long, str([(x["id"], x["updatedAt"]) for x in j["data"]["list"]]))

    # 账号隔离
    st, j = call("POST", "/api/v1/users", adm, {"username": "bob", "password": "bob12345", "displayName": "小鲍"})
    chk("create bob", st == 200, str(j)[:120])
    bob_id = j["data"]["user"]["id"]
    _, j = call("POST", "/api/v1/auth/login", body={"username": "bob", "password": "bob12345", "deviceId": "test-b"})
    bob = j["data"]["token"]
    st, j = call("GET", "/api/v1/playlists", bob)
    chk("bob sees no admin playlists", st == 200 and j["data"]["total"] == 0, str(j)[:120])
    for method, path, body in [
        ("GET", f"/api/v1/playlists/{pl}", None),
        ("PUT", f"/api/v1/playlists/{pl}", {"name": "抢过来"}),
        ("DELETE", f"/api/v1/playlists/{pl}", None),
        ("POST", f"/api/v1/playlists/{pl}/tracks", {"trackId": t4}),
        ("DELETE", f"/api/v1/playlists/{pl}/tracks/{t3}", None),
        ("PUT", f"/api/v1/playlists/{pl}/tracks/order", {"trackIds": [t2, t3]}),
    ]:
        st, j = call(method, path, bob, body)
        chk(f"bob cannot touch admin playlist: {method} {path.split('/api/v1/')[1][:28]}", st == 404, f"{st} {j}")
    st, j = call("POST", "/api/v1/playlists", bob, {"name": "清晨慢跑"})
    chk("bob can create playlist with same name", st == 200 and j["data"]["id"] != pl, str(j)[:120])
    bob_pl = j["data"]["id"]
    call("POST", f"/api/v1/playlists/{bob_pl}/tracks", bob, {"trackId": t4})
    _, j = call("GET", f"/api/v1/playlists/{pl}", adm)
    chk("bob changes do not affect admin playlist", [t["id"] for t in j["data"]["tracks"]] == [t3, t2], str([t["id"] for t in j["data"]["tracks"]]))

    # 删除歌单
    st, j = call("DELETE", f"/api/v1/playlists/{pl_long}", adm)
    chk("delete playlist", st == 200 and j["data"]["deleted"] == pl_long, str(j)[:120])
    st, j = call("GET", f"/api/v1/playlists/{pl_long}", adm)
    chk("deleted playlist is gone", st == 404, f"{st}")

    # ---------- 播放进度同步
    st, j = call("GET", f"/api/v1/progress/{t1}", adm)
    chk("initial progress is zero", st == 200 and j["data"]["positionMs"] == 0 and j["data"]["updatedAt"] == 0 and j["data"]["durationMs"] == d1, str(j)[:160])
    now = int(time.time())
    posA = min(3000, d1 - 1)
    posB = max(1, posA // 2)
    posC = min(posA + 500, d1)
    st, j = call("PUT", f"/api/v1/progress/{t1}", adm, {"positionMs": posA, "updatedAt": now})
    chk("put progress", st == 200 and j["data"]["positionMs"] == posA and j["data"]["updatedAt"] == now, str(j)[:160])
    st, j = call("PUT", f"/api/v1/progress/{t1}", adm, {"positionMs": posB, "updatedAt": now - 100})
    chk("older updatedAt is ignored (last-write-wins)", st == 200 and j["data"]["positionMs"] == posA and j["data"]["updatedAt"] == now, str(j)[:160])
    st, j = call("PUT", f"/api/v1/progress/{t1}", adm, {"positionMs": posC, "updatedAt": now + 10})
    chk("newer updatedAt overwrites", st == 200 and j["data"]["positionMs"] == posC and j["data"]["updatedAt"] == now + 10, str(j)[:160])
    st, j = call("PUT", f"/api/v1/progress/{t1}", adm, {"positionMs": d1 + 999999, "updatedAt": now + 20})
    chk("position clamped to track duration", st == 200 and j["data"]["positionMs"] == d1 and j["data"]["updatedAt"] == now + 20, f"{j['data']} d1={d1}")
    st, j = call("PUT", f"/api/v1/progress/{t1}", adm, {"positionMs": -1})
    chk("negative position rejected", st == 400, f"{st}")
    st, j = call("PUT", "/api/v1/progress/no-such-track", adm, {"positionMs": 1000})
    chk("progress unknown track -> 404", st == 404, f"{st}")
    # 进度隔离
    st, j = call("PUT", f"/api/v1/progress/{t2}", bob, {"positionMs": 2000})
    chk("bob writes own progress", st == 200 and j["data"]["positionMs"] == 2000, str(j)[:140])
    _, j = call("GET", "/api/v1/progress?limit=10", adm)
    chk("admin progress list isolated (only t1)", [x["track"]["id"] for x in j["data"]["list"]] == [t1] and j["data"]["list"][0]["positionMs"] == d1 and j["data"]["list"][0]["durationMs"] == d1 and j["data"]["list"][0]["track"]["isFavorite"] is False, str(j)[:240])
    _, j = call("GET", "/api/v1/progress?limit=10", bob)
    chk("bob progress list isolated (only t2)", [x["track"]["id"] for x in j["data"]["list"]] == [t2] and j["data"]["list"][0]["positionMs"] == 2000, str(j)[:220])
    _, j = call("GET", f"/api/v1/progress/{t1}", bob)
    chk("bob reading admin's track progress sees zeros", j["data"]["positionMs"] == 0 and j["data"]["updatedAt"] == 0, str(j)[:140])

    # ---------- 自助改密
    st, j = call("POST", "/api/v1/me/password", bob, {"oldPassword": "wrongpass", "newPassword": "newpass123"})
    chk("wrong old password rejected", st == 400, f"{st} {j}")
    st, j = call("POST", "/api/v1/me/password", bob, {"oldPassword": "bob12345", "newPassword": "bob12345"})
    chk("same password rejected", st == 400, f"{st} {j}")
    st, j = call("POST", "/api/v1/me/password", bob, {"oldPassword": "bob12345", "newPassword": "123"})
    chk("short new password rejected", st == 400, f"{st} {j}")
    _, j = call("POST", "/api/v1/auth/login", body={"username": "bob", "password": "bob12345", "deviceId": "test-b2"})
    bob2 = j["data"]["token"]
    st, j = call("POST", "/api/v1/me/password", bob, {"oldPassword": "bob12345", "newPassword": "newpass123"})
    chk("change own password", st == 200 and j["data"]["ok"] is True and j["data"]["revokedSessions"] >= 1, str(j)[:160])
    st, _ = call("GET", "/api/v1/me", bob)
    chk("current session survives password change", st == 200, f"{st}")
    st, _ = call("GET", "/api/v1/me", bob2)
    chk("other sessions revoked after password change", st == 401, f"{st}")
    st, _ = call("POST", "/api/v1/auth/login", body={"username": "bob", "password": "bob12345"})
    chk("old password no longer works", st == 401, f"{st}")
    st, j = call("POST", "/api/v1/auth/login", body={"username": "bob", "password": "newpass123"})
    chk("new password works", st == 200 and bool(j["data"]["token"]), f"{st}")
    bob = j["data"]["token"]

    # ---------- 推荐接口
    call("POST", f"/api/v1/favorites/{t1}", adm)
    call("POST", f"/api/v1/history/{t2}", adm)
    st, j = call("GET", "/api/v1/recommend?limit=3", adm)
    ids = [t["id"] for t in j["data"]["list"]]
    chk("recommend returns requested limit", st == 200 and len(ids) == 3 and len(set(ids)) == 3 and j["data"]["algorithm"] == "affinity-v1", str(j)[:200])
    chk("recommend tracks are TrackDto with isFavorite", "streamUri" in j["data"]["list"][0] and "isFavorite" in j["data"]["list"][0], str(j["data"]["list"][0])[:120])
    _, j = call("GET", "/api/v1/recommend?limit=1000", adm)
    chk("recommend limit clamped to <= 100", len(j["data"]["list"]) <= 100 and len(j["data"]["list"]) == len(tracks), f"{len(j['data']['list'])} vs {len(tracks)}")
    st, j = call("GET", "/api/v1/recommend", bob)
    chk("recommend works for empty-signal user", st == 200 and len(j["data"]["list"]) > 0, f"{st} {len(j.get('data', {}).get('list', []))}")

    # ---------- 媒体短效令牌
    st, j = call("POST", "/api/v1/media/token", adm, {})
    mt = j["data"]["token"]
    chk("issue media token", st == 200 and mt.startswith("m1.") and j["data"]["ttl"] == 21600 and j["data"]["expiresAt"] > now, str(j)[:160])
    st, j = call("POST", "/api/v1/media/token", adm, {"ttl": 1})
    chk("media ttl clamped to min 60s", st == 200 and j["data"]["ttl"] == 60, str(j)[:140])
    st, j = call("POST", "/api/v1/media/token", adm, {"ttl": 999999999})
    chk("media ttl clamped to max 7d", st == 200 and j["data"]["ttl"] == 7 * 24 * 3600, str(j)[:140])

    st, h, raw = http_json(base, "GET", f"/api/v1/stream/{t1}?token={mt}", raw=True, headers={"Range": "bytes=0-99"}, timeout=30)
    chk("media token works on stream (?token=)", st in (200, 206) and isinstance(raw, bytes) and len(raw) > 0, f"{st} {type(raw)}")
    st, _, j = http_json(base, "GET", f"/api/v1/lyrics/{t1}?token={mt}", timeout=30)
    chk("media token works on lyrics (?token=)", st == 200 and j.get("code") == 0, f"{st} {str(j)[:100]}")
    st, j = call("GET", "/api/v1/tracks?size=1", mt)
    chk("media token rejected on non-media API (Authorization)", st == 401, f"{st} {j}")
    st, j = call("GET", "/api/v1/playlists", mt)
    chk("media token rejected on playlists", st == 401, f"{st} {j}")
    st, _, j = http_json(base, "GET", f"/api/v1/tracks?size=1&token={mt}", timeout=30)
    chk("media token rejected on non-media API (?token=)", st == 401, f"{st} {str(j)[:100]}")
    st, _, j = http_json(base, "GET", f"/api/v1/stream/{t1}?token={mt[:-1]}0" if mt[-1] != "0" else f"/api/v1/stream/{t1}?token={mt[:-1]}1", raw=True, timeout=30)
    chk("tampered media token rejected", st == 401, f"{st}")
    st, _, raw = http_json(base, "GET", f"/api/v1/stream/{t1}?token={adm}", raw=True, headers={"Range": "bytes=0-99"}, timeout=30)
    chk("session token still works on stream (?token=)", st in (200, 206), f"{st}")
    # 过期令牌：用数据目录里的签名密钥构造一个已过期 token
    secret = open(os.path.join(dd, "media_secret"), encoding="utf-8").read().strip()
    exp_past = int(time.time()) - 10
    sig = hashlib.sha256(f"qn-media-v1:{admin_id}:{exp_past}:{secret}".encode()).hexdigest()
    expired = f"m1.{admin_id}.{exp_past}.{sig}"
    st, _, raw = http_json(base, "GET", f"/api/v1/stream/{t1}?token={expired}", raw=True, timeout=30)
    chk("expired media token rejected", st == 401, f"{st}")

    # 删除账号时清理歌单 / 进度
    st, j = call("DELETE", f"/api/v1/users/{bob_id}", adm)
    chk("delete bob", st == 200, str(j)[:120])

    # ---------- P2：搜索限流（120 次/分钟/IP）
    seen429 = 0
    for i in range(125):
        st, j = call("GET", "/api/v1/search?q=a&type=all&size=1", adm)
        if st == 429:
            seen429 += 1
            if seen429 == 1:
                chk("search rate limit returns 42900 with Retry hint", j.get("code") == 42900 and "频繁" in j.get("msg", ""), str(j)[:120])
        elif st != 200:
            chk("search allowed requests return 200", False, f"i={i} st={st} {j}")
            break
    chk("search rate limited after 120 requests/min", seen429 > 0, f"seen429={seen429}")

    # ---------- P2：登录按 IP 限流（20 次/5 分钟/IP，最后测，避免影响前面登录）
    hit429 = None
    for i in range(40):
        st, j = call("POST", "/api/v1/auth/login", body={"username": f"nobody{i}", "password": "wrongpass"})
        if st == 429:
            hit429 = (i, j)
            break
    chk("login failure from one IP gets 429 after repeated failures", hit429 is not None and hit429[0] <= 25 and "频繁" in hit429[1].get("msg", ""), str(hit429)[:160])
    st, j = call("POST", "/api/v1/auth/login", body={"username": "admin", "password": "test1234"})
    chk("correct password from locked IP is also blocked temporarily", st == 429, f"{st} {str(j)[:100]}")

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
