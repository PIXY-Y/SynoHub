package com.synohub.core.dsm

class DsmException(
    val code: Int,
    override val message: String,
    private val chatError: Boolean = false
) : Exception(message) {

    val requiresTwoFactor: Boolean get() = !chatError && (code == CODE_OTP_REQUIRED || code == CODE_OTP_FAILED)
    val isSessionInvalid: Boolean get() = code == CODE_SID_INVALID || code == CODE_NO_PERMISSION

    companion object {
        const val CODE_NO_PERMISSION = 105
        const val CODE_SID_INVALID = 119
        const val CODE_INVALID_CREDENTIALS = 400
        const val CODE_ACCOUNT_DISABLED = 401
        const val CODE_OTP_REQUIRED = 403
        const val CODE_OTP_FAILED = 404
        const val CODE_APP_LOCKED = 407

        fun fromCode(code: Int, api: String = ""): DsmException {
            if (api.startsWith("SYNO.Chat.") && code >= 400) {
                val detail = when (code) {
                    400 -> "未找到聊天用户"
                    401 -> "当前账号未加入该频道或未开启 Synology Chat 权限"
                    402 -> "消息不存在"
                    403 -> "频道不存在"
                    404 -> "当前账号无权执行该频道操作"
                    406 -> "头像图片读取失败，请换一张 JPG/PNG 图片"
                    409 -> "上传的文件体积超出限制"
                    else -> "Synology Chat 拒绝了该请求"
                }
                return DsmException(code, "$detail（$api，错误码 $code）", chatError = true)
            }
            val message = when (code) {
                100 -> "未知 DSM 错误 (100)"
                101 -> "请求参数无效 (101)"
                102 -> "请求的 API 不存在 (102)"
                103 -> "请求的方法不存在 (103)"
                104 -> "当前 DSM 版本不支持该接口版本 (104)"
                105 -> "当前会话无权执行此操作 (105)"
                106 -> "会话超时 (106)"
                107 -> "会话被其他登录中断 (107)"
                119 -> "登录凭证已失效，需要重新认证 (119)"
                400 -> "账号或密码错误 (400)"
                401 -> "该账号已被停用 (401)"
                402 -> "权限不足 (402)"
                403 -> "需要二次验证 (OTP 动态口令)"
                404 -> "二次验证口令错误 (404)"
                406 -> "必须开启二次验证才能登录 (406)"
                407 -> "IP 已被自动封锁，请检查 DSM 安全设置 (407)"
                408 -> "目标文件或目录不存在 (408)"
                else -> "DSM 请求失败 (错误码 $code)"
            }
            return DsmException(code, message)
        }
    }
}
