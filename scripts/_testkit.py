"""青柠音乐测试脚本公共工具（仅标准库）：断言计数 + JSON/原始 HTTP 请求。

smoke_test.py / accounts_test.py / network_test.py 共用，避免三份重复实现。
"""
import json
import urllib.error
import urllib.request


class Checker:
    """断言计数器：check(name, cond, detail) 打印 PASS/FAIL 并累计 ok/bad/fails。"""

    def __init__(self):
        self.ok = 0
        self.bad = 0
        self.fails = []

    def check(self, name, cond, detail=""):
        if cond:
            self.ok += 1
            print(f"  PASS  {name}")
        else:
            self.bad += 1
            self.fails.append(name)
            print(f"  FAIL  {name}  {detail}")
        return bool(cond)


def http_json(base, method, path, token=None, body=None, headers=None, raw=False, timeout=60):
    """发一个 HTTP 请求，返回 (status, headers_lower, data)。

    body 非 None 时按 JSON 发送；raw=True 时 data 为原始 bytes；否则尝试解析 JSON（失败或空体返回 bytes/None）。
    HTTP 4xx/5xx 不抛异常，同样按上述规则返回。
    """
    h = dict(headers or {})
    data = None
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        h.setdefault("Content-Type", "application/json")
    if token:
        h["Authorization"] = "Bearer " + token
    req = urllib.request.Request(base + path, data=data, headers=h, method=method)

    def parse(status, hdrs, b):
        hd = {k.lower(): v for k, v in hdrs.items()}
        if raw:
            return status, hd, b
        try:
            return status, hd, json.loads(b.decode("utf-8")) if b else None
        except Exception:
            return status, hd, b

    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return parse(resp.status, dict(resp.headers), resp.read())
    except urllib.error.HTTPError as e:
        return parse(e.code, dict(e.headers), e.read())
