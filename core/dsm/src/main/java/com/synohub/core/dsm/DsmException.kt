package com.synohub.core.dsm

class DsmException(
    val code: Int,
    override val message: String,
    private val api: String = ""
) : Exception(message) {

    val requiresTwoFactor: Boolean get() = api == "SYNO.API.Auth" && (code == CODE_OTP_REQUIRED || code == CODE_OTP_FAILED)
    val isSessionInvalid: Boolean get() = code == 106 || code == 107 || code == CODE_SID_INVALID

    companion object {
        const val CODE_NO_PERMISSION = 105
        const val CODE_SID_INVALID = 119
        const val CODE_INVALID_CREDENTIALS = 400
        const val CODE_ACCOUNT_DISABLED = 401
        const val CODE_OTP_REQUIRED = 403
        const val CODE_OTP_FAILED = 404
        const val CODE_APP_LOCKED = 407

        fun fromCode(code: Int, api: String = "", subCodes: List<Int> = emptyList()): DsmException {
            val isFileStation = api.startsWith("SYNO.FileStation.")
            val detail = when {
                code < 400 -> when (code) {
                    100 -> "未知 DSM 错误"
                    101 -> "请求缺少接口名称、方法或版本"
                    102 -> "请求的 API 不存在"
                    103 -> "请求的方法不存在"
                    104 -> "当前 DSM 版本不支持该接口版本"
                    105 -> "当前会话无权执行此操作"
                    106 -> "会话超时"
                    107 -> "会话被其他登录中断"
                    119 -> "登录凭证已失效，需要重新认证"
                    else -> "DSM 请求失败"
                }
                api == "SYNO.API.Auth" -> when (code) {
                    400 -> "账号或密码错误"
                    401 -> "该账号已被停用"
                    402 -> "权限不足"
                    403 -> "需要二次验证 (OTP 动态口令)"
                    404 -> "二次验证口令错误"
                    406 -> "必须开启二次验证才能登录"
                    407 -> "IP 已被自动封锁，请检查 DSM 安全设置"
                    408, 409 -> "账号密码已过期"
                    410 -> "必须更改账号密码"
                    else -> "DSM 认证失败"
                }
                isFileStation -> fileError(api, code) ?: "File Station 文件操作失败"
                api.startsWith("SYNO.Chat.") -> when (code) {
                    400 -> "未找到聊天用户"
                    401 -> "当前账号未加入该频道或未开启 Synology Chat 权限"
                    402 -> "消息不存在"
                    403 -> "频道不存在"
                    404 -> "当前账号无权执行该频道操作"
                    406 -> "头像图片读取失败，请换一张 JPG/PNG 图片"
                    409 -> "上传的文件体积超出限制"
                    else -> "Synology Chat 拒绝了该请求"
                }
                else -> "DSM 请求失败"
            }
            val source = if (api.isEmpty()) "" else "$api，"
            val children = if (isFileStation) subCodes.distinct().filter { it != code } else emptyList()
            val suffix = if (children.isEmpty()) "" else children.joinToString("；", prefix = "；子错误：") {
                val reason = fileError(api, it)
                if (reason == null) it.toString() else "$it $reason"
            }
            return DsmException(code, "$detail（${source}错误码 $code$suffix）", api)
        }

        private fun fileError(api: String, code: Int): String? = when (code) {
            400 -> "文件操作参数无效"
            401 -> "文件操作失败，File Station 未说明具体原因"
            402 -> "系统繁忙"
            403 -> "执行文件操作的用户无效"
            404 -> "执行文件操作的用户组无效"
            407 -> "无权执行此文件操作"
            408 -> "目标文件或目录不存在"
            411 -> "目标文件系统只读"
            414 -> "目标文件已存在"
            415 -> "存储配额已满"
            416 -> "磁盘剩余空间不足"
            417 -> "文件读写错误"
            418 -> "文件名或路径无效"
            419 -> "文件名无效"
            else -> if (api == "SYNO.FileStation.Upload") when (code) {
                1800 -> "上传缺少 Content-Length 或实际文件长度不符"
                1801 -> "等待上传数据超时"
                1802 -> "上传文件缺少文件名"
                1803 -> "上传连接已取消"
                1804 -> "文件超过 FAT 文件系统大小限制"
                1805 -> "目标文件已存在，未指定覆盖或跳过"
                else -> null
            } else null
        }
    }
}
