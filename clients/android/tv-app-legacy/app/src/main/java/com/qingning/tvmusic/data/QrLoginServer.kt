package com.qingning.tvmusic.data

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class QrLoginStatus { WAITING, CONNECTING, SUCCESS, FAILED }

/** 128 位随机一次性 token（二维码地址 / 接口路径都用它，旧码刷新后立即失效） */
fun randomQrToken(): String {
    val bytes = ByteArray(16)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
}

/** 电视在局域网里的 IPv4（优先 192.168 / 10 / 172 私网段） */
fun localLanIpv4(): String? {
    return try {
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
        Collections.list(ifaces)
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress && !it.isLoopbackAddress }
            .mapNotNull { it.hostAddress }
            .let { list -> list.firstOrNull { it.startsWith("192.168.") } ?: list.firstOrNull() }
    } catch (e: Exception) {
        null
    }
}

/**
 * 电视端「手机扫码登录」局域网小服务（不依赖 NAS / 外网）。
 *
 * - 电视显示二维码：http://<电视IP>:<随机端口>/<一次性token>
 * - 手机（相机 / 微信 / 浏览器）扫码打开手机登录页，填写 NAS 地址 / 账号 / 密码后提交
 * - 电视收到凭据回调 [onCredentials] 走原有登录流程，并把登录状态回传给手机页面轮询
 * - 页面离开连接页即 [stop]，端口与 token 同时作废
 *
 * 背景：fnOS 官方目前不支持用飞牛 App 扫码登录 fnOS 账号（仅飞牛影视有独立影视账号扫码），
 * 音乐 API 只认 fnOS 账号密码，所以这里采用「手机扫码 → 手机上操作登录页 → 发回电视」方案。
 */
class QrLoginServer(
    val token: String,
    private val prefillHost: String,
    private val prefillUser: String,
    private val onCredentials: (host: String, user: String, password: String) -> Unit,
) {
    @Volatile
    var port: Int = 0
        private set

    @Volatile
    var status: QrLoginStatus = QrLoginStatus.WAITING
        private set

    @Volatile
    var message: String = ""
        private set

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun markConnecting() {
        if (status != QrLoginStatus.SUCCESS) {
            status = QrLoginStatus.CONNECTING
            message = ""
        }
    }

    fun markSuccess() {
        status = QrLoginStatus.SUCCESS
        message = ""
    }

    fun markFailed(reason: String) {
        if (status != QrLoginStatus.SUCCESS) {
            status = QrLoginStatus.FAILED
            message = reason
        }
    }

    fun start(): Boolean {
        if (running.get()) return true
        return try {
            // 系统分配空闲端口：避免和电视上其它应用抢 8765 等常用端口
            val ss = ServerSocket(0)
            serverSocket = ss
            port = ss.localPort
            running.set(true)
            Thread({ acceptLoop() }, "qr-login-server").apply {
                isDaemon = true
                start()
            }
            true
        } catch (e: Exception) {
            runCatching { serverSocket?.close() }
            false
        }
    }

    fun stop() {
        running.set(false)
        if (status == QrLoginStatus.SUCCESS) {
            // 登录成功后多留 4 秒：让手机页面还能轮询到 success 并显示「已登录」提示，再彻底关停
            Thread({
                runCatching { Thread.sleep(4000L) }
                runCatching { serverSocket?.close() }
                runCatching { pool.shutdownNow() }
            }, "qr-login-stop").apply {
                isDaemon = true
                start()
            }
        } else {
            runCatching { serverSocket?.close() }
            runCatching { pool.shutdownNow() }
        }
    }

    private fun acceptLoop() {
        while (running.get()) {
            try {
                val client = serverSocket?.accept() ?: break
                pool.execute {
                    runCatching { handle(client) }
                    runCatching { client.close() }
                }
            } catch (e: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 8000
        val input = BufferedInputStream(socket.getInputStream())
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        val path = parts[1].substringBefore('?')
        var contentLength = 0
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            if (line.lowercase().startsWith("content-length:")) {
                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }
        val body = if (contentLength in 1..65536) readN(input, contentLength) else ""
        val out = socket.getOutputStream()
        val base = "/$token"
        when {
            method == "GET" && (path == base || path == "$base/") ->
                respond(out, 200, "text/html; charset=utf-8", pageHtml())
            method == "GET" && path == "$base/api/status" ->
                respond(out, 200, "application/json; charset=utf-8", statusJson())
            method == "POST" && path == "$base/api/login" ->
                handleLogin(out, body)
            method == "GET" && path == "/favicon.ico" ->
                respond(out, 204, "text/plain; charset=utf-8", "")
            else ->
                respond(out, 404, "text/plain; charset=utf-8", "链接已失效，请在电视上刷新二维码后重新扫码")
        }
    }

    private fun handleLogin(out: OutputStream, body: String) {
        if (status == QrLoginStatus.CONNECTING || status == QrLoginStatus.SUCCESS) {
            respond(out, 200, "application/json; charset=utf-8", JSONObject().put("ok", false).put("message", "电视正在处理上一次提交，请稍候").toString())
            return
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        val host = json?.optString("host")?.trim().orEmpty()
        val user = json?.optString("user")?.trim().orEmpty()
        val password = json?.optString("password").orEmpty()
        if (host.isBlank() || user.isBlank()) {
            respond(out, 400, "application/json; charset=utf-8", JSONObject().put("ok", false).put("message", "请填写 NAS 地址和账号").toString())
            return
        }
        status = QrLoginStatus.CONNECTING
        message = ""
        onCredentials(host, user, password)
        respond(out, 200, "application/json; charset=utf-8", JSONObject().put("ok", true).toString())
    }

    private fun statusJson(): String {
        val st = when (status) {
            QrLoginStatus.WAITING -> "waiting"
            QrLoginStatus.CONNECTING -> "connecting"
            QrLoginStatus.SUCCESS -> "success"
            QrLoginStatus.FAILED -> "failed"
        }
        return JSONObject().put("status", st).put("message", message).toString()
    }

    private fun respond(out: OutputStream, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            404 -> "Not Found"
            else -> "OK"
        }
        val head = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
            if (code != 204) {
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(bytes.size).append("\r\n")
            }
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.US_ASCII))
        if (code != 204) out.write(bytes)
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\r'.code) continue
            if (c == '\n'.code) return sb.toString()
            if (sb.length > 8192) return sb.toString()
            sb.append(c.toChar())
        }
    }

    private fun readN(input: InputStream, n: Int): String {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = input.read(buf, off, n - off)
            if (r <= 0) break
            off += r
        }
        return String(buf, 0, off, Charsets.UTF_8)
    }

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun pageHtml(): String {
        val hostEsc = esc(prefillHost)
        val userEsc = esc(prefillUser)
        return """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>青柠音乐 · 手机登录</title>
<style>
*{box-sizing:border-box}
html,body{margin:0;height:100%}
body{background:radial-gradient(720px 460px at 84% -8%,rgba(255,77,106,.22),transparent 62%),radial-gradient(620px 420px at 4% 108%,rgba(169,216,199,.10),transparent 60%),#0A090B;color:#F1E9EC;font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",system-ui,sans-serif;display:flex;justify-content:center;padding:28px 18px 40px}
.wrap{width:100%;max-width:440px}
.brand{display:flex;align-items:center;gap:12px;margin-bottom:18px}
.mark{width:48px;height:48px;border-radius:50%;background:linear-gradient(135deg,#FF5C76,#E8263F);display:flex;align-items:center;justify-content:center;box-shadow:0 8px 22px rgba(232,38,63,.35);flex:none}
.mark svg{width:28px;height:28px;fill:#fff}
.brand b{font-size:19px;font-weight:800;display:block;line-height:1.2}
.brand span{font-size:12px;color:#A9D8C7;letter-spacing:.08em}
h1{font-size:28px;line-height:1.25;margin:0 0 6px;font-weight:800}
.p{font-size:14px;line-height:1.6;color:#B9AEB3;margin:0 0 18px}
.card{background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.12);border-radius:20px;padding:18px 16px 16px}
label{display:block;font-size:12.5px;color:#9A9096;margin:0 0 6px 2px}
input{width:100%;height:52px;border-radius:14px;border:1px solid rgba(255,255,255,.14);background:rgba(255,255,255,.07);color:#F1E9EC;font-size:17px;padding:0 14px;outline:none;-webkit-appearance:none}
input:focus{border-color:#A9D8C7;box-shadow:0 0 0 3px rgba(169,216,199,.16)}
.field{margin-bottom:14px}
button{width:100%;height:54px;border-radius:99px;border:0;background:linear-gradient(180deg,#FF5C76,#E8263F);color:#3B0912;font-size:17px;font-weight:800;margin-top:4px;letter-spacing:.02em}
button:disabled{opacity:.5}
button.ghost{background:rgba(255,255,255,.08);color:#F1E9EC;font-weight:600;font-size:15px;height:46px;margin-top:10px;border:1px solid rgba(255,255,255,.12)}
.status{margin-top:14px;padding:12px 14px;border-radius:14px;background:rgba(255,255,255,.05);border:1px solid rgba(255,255,255,.08);font-size:14px;line-height:1.5;color:#B9AEB3;display:flex;gap:10px;align-items:flex-start}
.dot{width:8px;height:8px;border-radius:50%;background:#9A9096;margin-top:5px;flex:none}
.status.ok{color:#A9D8C7;border-color:rgba(169,216,199,.35);background:rgba(169,216,199,.10)}
.status.ok .dot{background:#A9D8C7}
.status.err{color:#FFB4AB;border-color:rgba(255,180,171,.35);background:rgba(255,180,171,.08)}
.status.err .dot{background:#FFB4AB}
.foot{font-size:12.5px;color:#9A9096;line-height:1.7;margin-top:16px}
.success{text-align:center;padding:26px 10px 10px}
.success .big{font-size:44px;line-height:1;margin-bottom:12px}
.hidden{display:none}
</style>
</head>
<body>
<div class="wrap">
  <div class="brand">
    <div class="mark"><svg viewBox="0 0 24 24"><path d="M9 18V5l11-2v13" fill="none" stroke="#fff" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/><circle cx="6" cy="18" r="3" fill="#fff"/><circle cx="17" cy="16" r="3" fill="#fff"/></svg></div>
    <div><b>青柠音乐</b><span>手机扫码登录 · TV</span></div>
  </div>
  <h1>在手机上连接飞牛 NAS</h1>
  <p class="p">在这里填写后点「发送到电视并登录」，电视会自动登录并进入首页。</p>
  <div id="formCard" class="card">
    <div class="field">
      <label for="host">NAS 地址</label>
      <input id="host" type="url" inputmode="url" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="例如 https://192.168.5.6:5667" value="$hostEsc">
    </div>
    <div class="field">
      <label for="user">账号</label>
      <input id="user" type="text" autocomplete="username" autocapitalize="off" spellcheck="false" placeholder="fnOS 用户名" value="$userEsc">
    </div>
    <div class="field">
      <label for="pass">密码</label>
      <input id="pass" type="password" autocomplete="current-password" placeholder="fnOS 登录密码">
    </div>
    <button id="submit" type="button">发送到电视并登录</button>
  </div>
  <div id="done" class="card hidden">
    <div class="success"><div class="big">✓</div><b style="font-size:20px">已登录，电视正在进入首页</b></div>
  </div>
  <div id="status" class="status"><span class="dot"></span><span id="statusText">正在等待提交…</span></div>
  <div id="again" class="hidden"><button class="ghost" id="retry" type="button">重新填写</button></div>
  <div class="foot">手机与电视需连接同一局域网；密码只在本机与电视之间传输，不会保存到电视（与电视端手动登录一致）。此页面仅本次扫码有效，刷新二维码后旧链接立即失效。</div>
</div>
<script>
(function(){
  var base = location.pathname.replace(/\/+$/, '');
  var btn = document.getElementById('submit');
  var statusEl = document.getElementById('status');
  var statusText = document.getElementById('statusText');
  var doneEl = document.getElementById('done');
  var formCard = document.getElementById('formCard');
  var againEl = document.getElementById('again');
  var retry = document.getElementById('retry');
  var state = 'waiting';
  var lastSubmit = 0;

  function setStatus(kind, text){
    statusEl.className = 'status' + (kind ? ' ' + kind : '');
    statusText.textContent = text;
  }
  function setSubmitting(on){
    btn.disabled = on;
    btn.textContent = on ? '正在发送…' : '发送到电视并登录';
  }
  btn.addEventListener('click', function(){
    var host = document.getElementById('host').value.trim();
    var user = document.getElementById('user').value.trim();
    var pass = document.getElementById('pass').value;
    if (!host || !user) { setStatus('err', '请填写 NAS 地址和账号。'); return; }
    lastSubmit = Date.now();
    againEl.className = 'hidden';
    setSubmitting(true);
    setStatus('', '正在发送到电视…');
    fetch(base + '/api/login', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({host: host, user: user, password: pass})
    }).then(function(r){ return r.json(); }).then(function(j){
      if (!j.ok) { setSubmitting(false); setStatus('err', j.message || '提交失败，请重试。'); return; }
      state = 'connecting';
      setStatus('', '已发送，电视正在连接 NAS…');
    }).catch(function(){ setSubmitting(false); setStatus('err', '和电视的连接断开了，请确认手机与电视在同一局域网后重试。'); });
  });
  retry.addEventListener('click', function(){
    againEl.className = 'hidden';
    formCard.className = 'card';
    doneEl.className = 'card hidden';
    state = 'waiting';
    setSubmitting(false);
    setStatus('', '正在等待提交…');
  });
  function poll(){
    fetch(base + '/api/status', {cache: 'no-store'}).then(function(r){ return r.json(); }).then(function(j){
      if (j.status === 'success') {
        if (state !== 'success') {
          state = 'success';
          formCard.className = 'hidden';
          doneEl.className = 'card';
          setStatus('ok', '登录成功，电视即将进入首页。可以关闭本页面了。');
        }
      } else if (j.status === 'failed') {
        // 重新提交后的短暂窗口里可能还轮询到上一次的 failed，忽略 1.8 秒内的旧失败
        if (state === 'connecting' && Date.now() - lastSubmit < 1800) {
          setTimeout(poll, 500);
          return;
        }
        if (state !== 'failed') {
          state = 'failed';
          setSubmitting(false);
          againEl.className = '';
          setStatus('err', '连接失败：' + (j.message || '请检查地址、账号或密码') + '。可重新填写后再发一次。');
        }
      } else if (j.status === 'connecting') {
        if (state === 'waiting') { state = 'connecting'; }
        if (state === 'connecting') { setStatus('', '电视正在连接 NAS，请稍候…'); }
      } else if (j.status === 'waiting' && state === 'failed') {
        // 电视端刷新了二维码：继续等待重新提交
      }
      setTimeout(poll, 900);
    }).catch(function(){ setTimeout(poll, 1500); });
  }
  poll();
})();
</script>
</body>
</html>"""
    }
}
