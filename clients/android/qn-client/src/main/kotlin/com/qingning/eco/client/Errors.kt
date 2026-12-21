package com.qingning.eco.client

/**
 * 统一错误分类（与 docs/API.md §0 错误码映射表一一对应）。
 * 上层界面按 [ErrorKind] 决定文案与动作（如 Unauthorized → 回登录页；Conflict → 禁用按钮）。
 */
enum class ErrorKind {
    /** 连不上 / 超时 / 端点失效（可走选路重试） */
    Network,
    BadRequest,
    Unauthorized,
    Forbidden,
    NotFound,
    Conflict,
    RateLimited,
    TranscodeDisabled,
    Busy,
    Upstream,
    Server,
    Unknown,
}

class QnException(
    val kind: ErrorKind,
    val httpStatus: Int = 0,
    val code: Int = 0,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    val isNetwork: Boolean get() = kind == ErrorKind.Network
    val isAuth: Boolean get() = kind == ErrorKind.Unauthorized
}

object ErrorMapper {
    /** 服务端业务码 → 错误分类 */
    fun kindOfCode(code: Int): ErrorKind = when (code) {
        40000 -> ErrorKind.BadRequest
        40100 -> ErrorKind.Unauthorized
        40300 -> ErrorKind.Forbidden
        40400 -> ErrorKind.NotFound
        40900 -> ErrorKind.Conflict
        42900 -> ErrorKind.RateLimited
        50000 -> ErrorKind.Server
        50100 -> ErrorKind.TranscodeDisabled
        50200 -> ErrorKind.Upstream
        50300 -> ErrorKind.Busy
        else -> ErrorKind.Unknown
    }

    private fun kindOfHttp(status: Int): ErrorKind = when (status) {
        400 -> ErrorKind.BadRequest
        401 -> ErrorKind.Unauthorized
        403 -> ErrorKind.Forbidden
        404 -> ErrorKind.NotFound
        409 -> ErrorKind.Conflict
        429 -> ErrorKind.RateLimited
        501 -> ErrorKind.TranscodeDisabled
        502 -> ErrorKind.Upstream
        503 -> ErrorKind.Busy
        in 500..599 -> ErrorKind.Server
        else -> ErrorKind.Unknown
    }

    /** HTTP 状态 + 信封里的 code/msg → QnException（业务码优先于 HTTP 状态） */
    fun fromHttp(status: Int, code: Int?, msg: String?): QnException {
        val c = code ?: 0
        val kind = if (c != 0) kindOfCode(c) else kindOfHttp(status)
        val resolved = if (kind == ErrorKind.Unknown) kindOfHttp(status) else kind
        val text = msg?.trim().orEmpty().ifBlank {
            when (resolved) {
                ErrorKind.BadRequest -> "请求参数有误"
                ErrorKind.Unauthorized -> "登录已失效，请重新登录"
                ErrorKind.Forbidden -> "没有权限执行此操作"
                ErrorKind.NotFound -> "内容不存在"
                ErrorKind.Conflict -> "操作冲突，请稍后再试"
                ErrorKind.RateLimited -> "操作过于频繁，请稍后再试"
                ErrorKind.TranscodeDisabled -> "服务端未启用转码"
                ErrorKind.Busy -> "服务端繁忙，请稍后重试"
                ErrorKind.Upstream -> "上游服务异常，请稍后重试"
                ErrorKind.Server -> "服务器内部错误"
                else -> "请求失败（HTTP $status${if (c != 0) " / $c" else ""}）"
            }
        }
        return QnException(resolved, status, c, text)
    }

    fun fromNetwork(e: Throwable): QnException =
        QnException(ErrorKind.Network, 0, 0, "连接服务器失败：${e.message ?: "网络不可达"}", e)
}
