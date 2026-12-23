package com.qingning.eco.client

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 未登录端（TV / 平板 / 车机 / 桌面端）扫码登录的共用轮询流程（服务端 0.3.12 / 0.3.13）：
 *
 * 1. 生成一次性登录码（`POST /api/v1/auth/qr`）→ 回调 [State.Pending]
 * 2. 每 [pollIntervalMs] 轮询一次状态：`pending` → `scanned`（回调 [State.Scanned]）→ `approved`（回调 [State.Approved]，带 token）
 * 3. **本地到期兜底**：按服务端返回的 `expiresIn` 计算本地截止时间并随每次轮询校准；即使网络异常、服务端一直没回应，
 *    到点也按过期处理并自动换新码（不会无限等待）；服务端返回 `expired` 同样自动换新码
 * 4. 手机拒绝 → [State.Denied] 结束；重新出码失败 → [State.Error] 结束
 * 5. 协程被取消（离开页面 / 用户点刷新）或到期换新码时，用 [QnBackend.qrLoginRevoke] 撤销旧码
 *    （已确认但尚未取走的会话也一并撤销，不会留下仍有效的旧码）
 *
 * 所有回调在调用方协程上下文里同步触发（页面里请在主线程 / `LaunchedEffect` 中调用）。
 */
class QrLoginFlow(
    private val api: QnBackend,
    private val kind: String,
    private val deviceName: String,
    private val pollIntervalMs: Long = 1200L,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    sealed interface State {
        /** 已出码，等待手机扫码 */
        data class Pending(val qr: String, val code: String, val expiresInSec: Int) : State
        /** 手机已扫码，等待用户在手机上确认（[approver] 为扫码账号） */
        data class Scanned(val approver: String) : State
        /** 已确认：拿到发起端会话 token（[username] 为被授权账号） */
        data class Approved(val token: String, val username: String) : State
        /** 手机拒绝了这次登录（流程结束，需用户手动刷新） */
        data class Denied(val message: String) : State
        /** 登录码到期（流程会自动换新码；界面可短暂显示「正在刷新…」） */
        data class Expired(val refreshing: Boolean) : State
        /** 出错（流程结束） */
        data class Error(val message: String) : State
    }

    /** 当前正在等待确认的登录码（终态后清空）；页面销毁前可调用 [revokeCurrent] 主动作废 */
    @Volatile
    var currentCode: String = ""
        private set

    /** 生成新码并轮询，直到 Approved / Denied / Error 或协程被取消 */
    suspend fun run(onState: (State) -> Unit) = runLoop(null, onState)

    /** 用调用方已生成的登录码（如 TV 逐个候选服务端探测时已出码）开始轮询；到期换新码时由本流程重新生成 */
    suspend fun runFrom(first: QrLoginCreate, onState: (State) -> Unit) = runLoop(first, onState)

    /** 主动撤销当前登录码（离开页面 / 取消时调用；即使所在协程已被取消也会把请求发出去） */
    suspend fun revokeCurrent() {
        val c = currentCode
        currentCode = ""
        if (c.isNotEmpty()) revokeQuietly(c)
    }

    private suspend fun revokeQuietly(code: String) {
        withContext(NonCancellable) {
            try {
                api.qrLoginRevoke(code)
            } catch (_: Exception) {
                // 撤销失败不打扰：登录码到期会自动失效
            }
        }
    }

    private suspend fun runLoop(first: QrLoginCreate?, onState: (State) -> Unit) {
        var carry: QrLoginCreate? = first
        while (true) {
            val created: QrLoginCreate = if (carry != null) {
                val c = carry
                carry = null
                c
            } else {
                try {
                    api.qrLoginCreate(kind = kind, device = deviceName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onState(State.Error(e.message ?: "生成登录二维码失败，请稍后重试"))
                    return
                }
            }
            if (created.code.isBlank()) {
                onState(State.Error("服务端没有返回登录码，请稍后重试"))
                return
            }
            currentCode = created.code
            onState(State.Pending(qr = created.qr, code = created.code, expiresInSec = created.expiresIn))
            // 本地截止时间 = 现在 + 服务端给的剩余秒数（不依赖本机与服务器时钟一致）
            var deadline = nowMs() + created.expiresIn.coerceAtLeast(0) * 1000L
            var next = "stop" // stop / recreate
            var finished = false
            try {
                while (true) {
                    delay(pollIntervalMs)
                    // 本地到期兜底：服务端不可达 / 网络一直失败时也按过期处理
                    if (created.expiresIn > 0 && nowMs() >= deadline) {
                        onState(State.Expired(refreshing = true))
                        next = "recreate"
                        break
                    }
                    val r = try {
                        api.qrLoginPoll(created.code)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        continue // 偶发网络抖动：保留二维码继续轮询，到点自动换新码
                    }
                    when (r.status) {
                        "pending" -> {}
                        "scanned" -> onState(State.Scanned(r.approver?.username.orEmpty()))
                        "approved" -> {
                            if (r.token.isBlank()) {
                                onState(State.Error("服务端没有返回登录凭证，请刷新二维码重试"))
                            } else {
                                onState(State.Approved(token = r.token, username = r.username.ifBlank { r.approver?.username.orEmpty() }))
                                finished = true
                            }
                            next = "stop"
                            break
                        }
                        "denied" -> {
                            onState(State.Denied("手机上拒绝了这次登录，可点「刷新二维码」重新发起"))
                            finished = true
                            next = "stop"
                            break
                        }
                        "expired" -> {
                            onState(State.Expired(refreshing = true))
                            next = "recreate"
                            break
                        }
                        else -> {}
                    }
                    // 用服务端给的剩余有效期校准本地截止时间（避免计时漂移）
                    if (r.expiresIn > 0) deadline = nowMs() + r.expiresIn * 1000L
                }
            } finally {
                val leftover = currentCode
                currentCode = ""
                // 协程被取消（离开页面 / 手动刷新）、到期换新码、或异常路径：撤销仍可能有效的旧码
                if (!finished && leftover.isNotEmpty() && leftover == created.code) revokeQuietly(leftover)
            }
            if (next != "recreate") return
            delay(400L)
        }
    }
}
