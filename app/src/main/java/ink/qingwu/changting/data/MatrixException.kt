package ink.qingwu.changting.data

class MatrixException(
    val errcode: String?,
    val httpStatus: Int,
    message: String,
    val retryAfterMs: Long? = null
) : Exception(message) {
    companion object {
        fun local(message: String): MatrixException = MatrixException(null, 0, message)

        fun friendly(errcode: String?, serverMsg: String?, status: Int): String = when (errcode) {
            "M_FORBIDDEN" -> if (status == 401 || status == 403) "用户名或密码错误（或该服务器拒绝此登录）" else "没有权限：${serverMsg ?: "服务器拒绝"}"
            "M_UNKNOWN_TOKEN" -> "登录已失效，请重新登录"
            "M_MISSING_TOKEN" -> "缺少登录凭据"
            "M_LIMIT_EXCEEDED" -> "请求过于频繁，请稍后再试"
            "M_UNRECOGNIZED" -> "服务器不支持该接口"
            "M_NOT_FOUND" -> "服务器上找不到该内容"
            "M_UNSUPPORTED_ROOM_VERSION" -> "服务器不支持该房间版本"
            "M_INVALID_PARAM" -> "参数无效${if (serverMsg != null) "：$serverMsg" else ""}"
            "M_BAD_JSON" -> "请求格式错误"
            "M_TOO_LARGE" -> "文件过大，服务器拒绝接收"
            "M_USER_DEACTIVATED" -> "账号已停用"
            "M_UNKNOWN" -> serverMsg?.takeIf { it.isNotBlank() } ?: "服务器返回未知错误"
            else -> when {
                serverMsg.isNullOrBlank() -> "服务器返回错误（HTTP $status）"
                else -> serverMsg
            }
        }
    }
}
