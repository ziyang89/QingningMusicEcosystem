package com.qingning.eco.client

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** 定时关闭退出前「停掉小爱流转」的结果：成功 / 服务端失败 / 超时未确认 */
enum class CastStopOutcome { Stopped, Failed, Timeout }

/**
 * 在限定时间内停掉小爱流转（供手机 / 平板定时关闭退出前调用）。
 *
 * 明确区分三种结果：
 *  - [CastStopOutcome.Stopped]：服务端已受理并返回；
 *  - [CastStopOutcome.Failed]：请求发出但报错（网络错误 / 服务端拒绝）；
 *  - [CastStopOutcome.Timeout]：超过 [timeoutMs] 仍无结果，音箱是否已停**未确认**。
 *
 * 注意：超时抛出的是 TimeoutCancellationException（CancellationException 的子类）。
 * 若用 runCatching 把它吞掉，withTimeoutOrNull 会把超时误当成块内返回值；
 * 所以这里必须原样重抛 CancellationException，让 withTimeoutOrNull 按超时返回 null。
 */
suspend fun stopCastWithTimeout(
    timeoutMs: Long,
    stop: suspend () -> Unit,
): CastStopOutcome = withTimeoutOrNull(timeoutMs) {
    try {
        stop()
        CastStopOutcome.Stopped
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        CastStopOutcome.Failed
    }
} ?: CastStopOutcome.Timeout
