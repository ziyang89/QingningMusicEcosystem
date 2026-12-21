#!/usr/bin/env python3
"""青柠音乐 · 端到端冒烟测试（仅标准库）

用法：
  python scripts/smoke_test.py --base http://127.0.0.1:58300 --music testdata/music \
      --user admin --password test1234
前置：服务端已用同一 --music 目录启动；本脚本会临时改名/移动 testdata 下的文件来测
「搬家保留 ID」与「缺失对账」，结束后会还原。
"""
import argparse
import hashlib
import json
import os
import shutil
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from _testkit import Checker, http_json  # noqa: E402

_C = Checker()
check = _C.check
http = http_json


def wait_scan(base, token, timeout=30):
    t0 = time.time()
    while time.time() - t0 < timeout:
        st, _, j = http(base, "GET", "/api/v1/library/status", token)
        d = j.get("data") or {}
        if d.get("state") != "scanning":
            return d
        time.sleep(0.3)
    return {"state": "timeout"}


def find_by_title(tracks, title):
    for t in tracks:
        if t["title"] == title:
            return t
    return None


def sha256(b):
    return hashlib.sha256(b).hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:58300")
    ap.add_argument("--music", default="testdata/music")
    ap.add_argument("--user", default="admin")
    ap.add_argument("--password", default="test1234")
    args = ap.parse_args()
    base = args.base.rstrip("/")
    music = os.path.abspath(args.music)
    hold = os.path.abspath(os.path.join(music, "..", "_hold"))
    os.makedirs(hold, exist_ok=True)

    print("== 基础 / 鉴权")
    st, _, j = http(base, "GET", "/api/v1/health")
    check("health 200 & code=0", st == 200 and j.get("code") == 0, str(j)[:120])
    st, _, j = http(base, "GET", "/api/v1/tracks")
    check("未登录访问 /tracks 返回 401", st == 401, f"got {st}")
    st, _, j = http(base, "POST", "/api/v1/auth/login", body={"username": args.user, "password": "wrong-pass"})
    check("错误密码登录返回 401", st == 401, f"got {st}")
    st, hdrs, j = http(base, "POST", "/api/v1/auth/login", body={"username": args.user, "password": args.password, "deviceId": "smoke"})
    token = (j.get("data") or {}).get("token", "")
    check("登录成功并返回 token", st == 200 and len(token) >= 32, str(j)[:120])
    check("登录响应带 Set-Cookie", "qn_token=" in (hdrs.get("set-cookie") or ""), str(hdrs)[:200])
    st, _, j = http(base, "GET", "/api/v1/me", token)
    check("/me 显示管理员", st == 200 and j["data"]["user"]["isAdmin"] is True, str(j)[:120])

    print("== 曲库扫描结果")
    st, _, j = http(base, "GET", "/api/v1/tracks?size=100&sort=artist,asc", token)
    tracks = j["data"]["list"]
    check("曲目总数 6", j["data"]["total"] == 6 and len(tracks) == 6, f"got {j['data']['total']}")
    t_flac = find_by_title(tracks, "这些那些")
    check("FLAC 中文标签解析（歌名/歌手/专辑）", t_flac and t_flac["artist"] == "林忆莲" and t_flac["album"] == "Love, Sandy", str(t_flac)[:160])
    check("FLAC 格式/位深/采样率", t_flac and t_flac["format"] == "FLAC" and t_flac["codec"] == "flac" and t_flac["bitDepth"] == 16 and t_flac["sampleRateHz"] == 44100, str(t_flac)[:160])
    check("FLAC 内嵌封面提取", t_flac and t_flac["coverId"], str(t_flac)[:160])
    t_mp3 = find_by_title(tracks, "晴天")
    check("MP3 标签 + 目录 cover.jpg 兜底封面", t_mp3 and t_mp3["artist"] == "周杰伦" and t_mp3["coverId"], str(t_mp3)[:160])
    t_lemon = find_by_title(tracks, "Lemon Tree")
    check("英文 MP3 + 内嵌封面", t_lemon and t_lemon["artist"] == "Fools Garden" and t_lemon["coverId"], str(t_lemon)[:160])
    t_alac = find_by_title(tracks, "ALAC Sample")
    check("ALAC 识别（codec=alac, 16bit）", t_alac and t_alac["codec"] == "alac" and t_alac["bitDepth"] == 16, str(t_alac)[:160])
    t_aac = find_by_title(tracks, "要去什么地方")
    check("AAC M4A 识别（codec=aac）", t_aac and t_aac["codec"] == "aac", str(t_aac)[:160])
    t_untag = find_by_title(tracks, "untagged track")
    check("无标签 OGG 用文件名兜底 + 未知歌手/专辑", t_untag and t_untag["artist"] == "未知歌手" and t_untag["album"] == "未知专辑", str(t_untag)[:160])

    st, _, j = http(base, "GET", "/api/v1/albums?size=50", token)
    check("专辑 6 张", j["data"]["total"] == 6, str(j["data"]["total"]))
    st, _, j = http(base, "GET", "/api/v1/artists", token)
    check("歌手 6 位", len(j["data"]) == 6, str(len(j["data"])))
    st, _, j = http(base, "GET", "/api/v1/library/stats", token)
    sd = j["data"]
    fmt_total = sum(f["count"] for f in sd.get("formats", []))
    check("stats 与列表一致（曲目/专辑/歌手 + 汇总字段）",
          sd.get("tracks") == 6 and sd.get("albums") == 6 and sd.get("artists") == 6
          and sd.get("durationMs", 0) > 0 and sd.get("sizeBytes", 0) > 0 and fmt_total == 6,
          str(sd))
    check("曲目带 createdAt，且格式分布含 flac/mp3",
          all(t.get("createdAt", 0) > 0 for t in tracks) and {"flac", "mp3"} <= {f["format"] for f in sd.get("formats", [])},
          str(sd.get("formats")))

    print("== 搜索")
    for q, want in [("周杰", "晴天"), ("lemon", "Lemon Tree"), ("林忆莲", "这些那些"), ("叶惠美", "晴天")]:
        st, _, j = http(base, "GET", "/api/v1/search?q=" + urllib.parse.quote(q), token)
        titles = [t["title"] for t in j["data"]["tracks"]]
        check(f"搜索 {q!r} 命中 {want!r}", want in titles, str(titles))
    st, _, j = http(base, "GET", "/api/v1/search?q=" + urllib.parse.quote("绝对不存在的关键词"), token)
    check("无结果搜索返回空", j["data"]["tracks"] == [] and j["data"]["albums"] == [] and j["data"]["artists"] == [])

    print("== 搜索（0.3.6 拼音全拼 / 首字母 / type / 分页）")
    for q, want in [("zhoujielun", "晴天"), ("zjl", "晴天"), ("qingtian", "晴天"), ("qt", "晴天"),
                    ("linyilian", "这些那些"), ("lyl", "这些那些"), ("zhexienaxie", "这些那些"), ("zxnx", "这些那些"),
                    ("yaoqushenmedifang", "要去什么地方"), ("yqsmdf", "要去什么地方"), ("lemontree", "Lemon Tree")]:
        st, _, j = http(base, "GET", "/api/v1/search?q=" + urllib.parse.quote(q), token)
        titles = [t["title"] for t in j["data"]["tracks"]]
        check(f"拼音搜索 {q!r} 命中 {want!r}", want in titles, str(titles))
    st, _, j = http(base, "GET", "/api/v1/search?q=zjl", token)
    check("拼音搜索同时命中专辑与艺术家（zjl → 叶惠美 / 周杰伦）",
          any(a["name"] == "叶惠美" for a in j["data"]["albums"]) and any(a["name"] == "周杰伦" for a in j["data"]["artists"]),
          f"albums={[a['name'] for a in j['data']['albums']]} artists={[a['name'] for a in j['data']['artists']]}")
    check("搜索返回 total 计数", isinstance(j["data"].get("total"), dict) and j["data"]["total"].get("tracks", 0) >= 1, str(j["data"].get("total")))
    st, _, j = http(base, "GET", "/api/v1/search?q=" + urllib.parse.quote("周杰伦 jay"), token)
    check("中文 + 拼音混合多词搜索仍可用（无匹配为空，不报错）", st == 200 and j["data"]["tracks"] == [], str(j.get("code")))
    st, _, j = http(base, "GET", "/api/v1/search?q=zjl&type=tracks", token)
    check("type=tracks 只返回曲目", [t["title"] for t in j["data"]["tracks"]] == ["晴天"] and j["data"]["albums"] == [] and j["data"]["artists"] == [] and j["data"]["total"]["tracks"] == 1, str(j["data"])[:200])
    st, _, j = http(base, "GET", "/api/v1/search?q=zjl&type=artists", token)
    check("type=artists 只返回艺术家", j["data"]["tracks"] == [] and j["data"]["albums"] == [] and [a["name"] for a in j["data"]["artists"]] == ["周杰伦"], str(j["data"])[:200])
    st, _, j = http(base, "GET", "/api/v1/search?q=" + urllib.parse.quote("周") + "&type=tracks&page=1&size=1", token)
    check("type=tracks 分页 size=1（total 仍为全量）", len(j["data"]["tracks"]) == 1 and j["data"]["total"]["tracks"] >= 1, f"len={len(j['data']['tracks'])} total={j['data']['total']}")
    st, _, j = http(base, "GET", "/api/v1/tracks?q=zjl&size=100", token)
    check("/tracks?q=zjl 拼音过滤", j["data"]["total"] == 1 and j["data"]["list"][0]["title"] == "晴天", str(j["data"])[:160])
    st, _, j = http(base, "GET", "/api/v1/tracks?q=" + urllib.parse.quote("林忆莲 lyl") + "&size=100", token)
    check("/tracks?q 中文 + 拼音多词 AND", j["data"]["total"] == 1 and j["data"]["list"][0]["title"] == "这些那些", str(j["data"])[:160])
    st, _, j = http(base, "GET", "/api/v1/tracks?q=zzzznotexist&size=100", token)
    check("/tracks?q 无匹配返回空列表", j["data"]["total"] == 0 and j["data"]["list"] == [], str(j["data"])[:120])

    print("== 歌词")
    st, _, j = http(base, "GET", "/api/v1/lyrics/" + t_flac["id"], token)
    check("同名 .lrc 歌词读取", "相爱可以再快一些" in j["data"]["content"], str(j["data"])[:80])
    st, _, j = http(base, "GET", "/api/v1/lyrics/" + t_mp3["id"], token)
    # 没有本地 .lrc 时：开启在线补全会返回在线歌词（source=qq/netease），离线/关闭时为空串
    lyr_ok = "source" in j["data"] and ((j["data"]["content"] == "") == (j["data"]["source"] == ""))
    check("歌词接口返回 content + source（本地 .lrc / 在线补全 / 空）", lyr_ok and j["data"]["source"] in ("", "qq", "netease"), str(j["data"])[:120])

    print("== 收藏")
    st, _, j = http(base, "POST", "/api/v1/favorites/" + t_mp3["id"], token)
    check("收藏成功", st == 200 and j["data"]["isFavorite"] is True)
    st, _, j = http(base, "GET", "/api/v1/favorites", token)
    check("收藏列表含该曲且标记 isFavorite", j["data"]["total"] == 1 and j["data"]["list"][0]["id"] == t_mp3["id"] and j["data"]["list"][0]["isFavorite"] is True)
    st, _, j = http(base, "GET", "/api/v1/tracks?size=100&sort=artist,asc", token)
    check("曲目列表带 isFavorite", find_by_title(j["data"]["list"], "晴天")["isFavorite"] is True)
    st, _, j = http(base, "DELETE", "/api/v1/favorites/" + t_mp3["id"], token)
    st, _, j = http(base, "GET", "/api/v1/favorites", token)
    check("取消收藏后为 0", j["data"]["total"] == 0)

    print("== 播放历史")
    http(base, "POST", "/api/v1/history/" + t_flac["id"], token)
    # played_at 以秒为粒度：两次播放必须落在不同秒，否则同一秒内排序不确定（CI 上偶发失败）
    time.sleep(1.1)
    http(base, "POST", "/api/v1/history/" + t_mp3["id"], token)
    st, _, j = http(base, "GET", "/api/v1/history?limit=10", token)
    hist = j["data"]["list"]
    check("历史按最近播放排序且去重", len(hist) == 2 and hist[0]["id"] == t_mp3["id"], str([h["title"] for h in hist]))

    print("== 封面")
    st, hdrs, body = http(base, "GET", "/api/v1/cover/" + t_flac["coverId"] + "?size=0", token, raw=True)
    check("原图封面 200 且非空", st == 200 and len(body) > 300 and hdrs.get("content-type", "").startswith("image/"), f"{st} {len(body)} {hdrs.get('content-type')}")
    st, hdrs, body2 = http(base, "GET", "/api/v1/cover/" + t_flac["coverId"] + "?size=96", token, raw=True)
    check("缩略图 size=96 为 JPEG", st == 200 and hdrs.get("content-type") == "image/jpeg" and len(body2) > 200, f"{st} {len(body2)}")
    st, _, _ = http(base, "GET", "/api/v1/cover/zzzznotexist", token, raw=True)
    check("非法封面 ID 返回 404", st == 404, f"got {st}")

    print("== 流媒体（Range / 206 / 416）")
    flac_path = os.path.join(music, "林忆莲 - 这些那些", "01 这些那些.flac")
    flac_bytes = open(flac_path, "rb").read()
    st, hdrs, body = http(base, "GET", "/api/v1/stream/" + t_flac["id"], token, raw=True)
    check("整首下载 200 字节一致", st == 200 and sha256(body) == sha256(flac_bytes), f"{st} {len(body)} vs {len(flac_bytes)}")
    check("Accept-Ranges: bytes", hdrs.get("accept-ranges") == "bytes", str(hdrs.get("accept-ranges")))
    st, hdrs, body = http(base, "GET", "/api/v1/stream/" + t_flac["id"], token, headers={"Range": "bytes=0-99"}, raw=True)
    check("Range 0-99 → 206 且内容正确", st == 206 and len(body) == 100 and body == flac_bytes[:100] and hdrs.get("content-range") == f"bytes 0-99/{len(flac_bytes)}", f"{st} {len(body)} {hdrs.get('Content-Range')}")
    st, hdrs, body = http(base, "GET", "/api/v1/stream/" + t_flac["id"], token, headers={"Range": "bytes=100-"}, raw=True)
    check("Range 100- → 206 到文件尾", st == 206 and body == flac_bytes[100:], f"{st} {len(body)}")
    st, hdrs, body = http(base, "GET", "/api/v1/stream/" + t_flac["id"], token, headers={"Range": "bytes=-50"}, raw=True)
    check("Range -50 → 最后 50 字节", st == 206 and body == flac_bytes[-50:], f"{st} {len(body)}")
    st, hdrs, _ = http(base, "GET", "/api/v1/stream/" + t_flac["id"], token, headers={"Range": "bytes=999999999-"}, raw=True)
    check("越界 Range → 416", st == 416, f"got {st}")
    st, _, body = http(base, "GET", "/api/v1/stream/" + t_flac["id"] + "?token=" + urllib.parse.quote(token), None, raw=True)
    check("?token= 方式也能播放（给 <audio> 用）", st == 200 and len(body) == len(flac_bytes))

    print("== 服务端转码（ffmpeg）")
    st, hdrs, body = http(base, "GET", "/api/v1/transcode/" + t_alac["id"] + "?codec=mp3&bitrate=128&token=" + urllib.parse.quote(token), None, raw=True)
    ok = st == 200 and len(body) > 2000 and (body[:3] == b"ID3" or (body[0] == 0xFF and (body[1] & 0xE0) == 0xE0))
    check("ALAC → MP3 转码流（audio/mpeg）", ok and hdrs.get("content-type") == "audio/mpeg", f"{st} {len(body)} {hdrs.get('content-type')} {body[:4]!r}")
    st, hdrs, body = http(base, "GET", "/api/v1/transcode/" + t_flac["id"] + "?codec=flac&token=" + urllib.parse.quote(token), None, raw=True)
    check("FLAC 重封装转码流（fLaC 魔数）", st == 200 and body[:4] == b"fLaC", f"{st} {len(body)} {body[:4]!r}")
    st, _, j = http(base, "GET", "/api/v1/transcode/" + t_flac["id"] + "?codec=wma&token=" + urllib.parse.quote(token))
    check("不支持的转码格式返回 400", st == 400, f"got {st}")

    print("== 重复扫描幂等")
    st, _, j = http(base, "POST", "/api/v1/library/scan", token)
    check("触发扫描", st == 200 and j["data"]["status"]["state"] in ("scanning", "done"), str(j)[:120])
    d = wait_scan(base, token)
    check("二次扫描：新增 0 / 跳过 6 / 缺失 0", d.get("state") == "done" and d.get("added") == 0 and d.get("skipped") == 6 and d.get("missing") == 0, str(d)[:200])

    print("== 搬家/改名保留稳定 ID")
    src_dir = os.path.join(music, "田馥甄 - 要去什么地方")
    dst_dir = os.path.join(music, "田馥甄 - 要去什么地方_moved")
    try:
        if os.path.isdir(dst_dir):
            shutil.rmtree(dst_dir)
        os.rename(src_dir, dst_dir)
        http(base, "POST", "/api/v1/library/scan", token)
        d = wait_scan(base, token)
        st, _, j = http(base, "GET", "/api/v1/tracks?size=100&sort=artist,asc", token)
        t2 = find_by_title(j["data"]["list"], "要去什么地方")
        check("改名后 ID 不变（收藏/历史不丢）", t2 and t2["id"] == t_aac["id"], f"{t_aac['id']} -> {t2 and t2['id']} | {d.get('message')}")
        check("搬家统计 moved=1", d.get("moved") == 1, str(d)[:160])
    finally:
        if os.path.isdir(dst_dir) and not os.path.exists(src_dir):
            os.rename(dst_dir, src_dir)
        http(base, "POST", "/api/v1/library/scan", token)
        wait_scan(base, token)

    print("== 缺失对账（移走文件→缺失；放回→恢复同一 ID）")
    ogg_dir = os.path.join(music, "未命名")
    held = os.path.join(hold, "untagged track.ogg")
    try:
        shutil.move(os.path.join(ogg_dir, "untagged track.ogg"), held)
        http(base, "POST", "/api/v1/library/scan", token)
        d = wait_scan(base, token)
        check("移走文件后标记 missing=1", d.get("missing") == 1, str(d)[:200])
        st, _, j = http(base, "GET", "/api/v1/tracks?size=100", token)
        check("缺失曲目不再出现在列表（总数 5）", j["data"]["total"] == 5, str(j["data"]["total"]))
        shutil.move(held, os.path.join(ogg_dir, "untagged track.ogg"))
        http(base, "POST", "/api/v1/library/scan", token)
        d = wait_scan(base, token)
        st, _, j = http(base, "GET", "/api/v1/tracks?size=100&sort=artist,asc", token)
        t_back = find_by_title(j["data"]["list"], "untagged track")
        check("文件放回后恢复，且 ID 不变", j["data"]["total"] == 6 and t_back and t_back["id"] == t_untag["id"], f"total={j['data']['total']} id={t_back and t_back['id']}")
    finally:
        if os.path.exists(held):
            shutil.move(held, os.path.join(ogg_dir, "untagged track.ogg"))
        http(base, "POST", "/api/v1/library/scan", token)
        wait_scan(base, token)

    print(f"\\n结果：PASS {_C.ok} / FAIL {_C.bad}")
    if _C.fails:
        print("失败项：", "; ".join(_C.fails))
    if _C.bad:
        sys.exit(1)


if __name__ == "__main__":
    main()
