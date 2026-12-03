package com.synohub.core.dsm

class DsmException(
    val code: Int,
    override val message: String,
    private val api: String = "",
    private val subCodes: List<Int> = emptyList()
) : Exception(message) {

    val requiresTwoFactor: Boolean get() = api == "SYNO.API.Auth" && (code == CODE_OTP_REQUIRED || code == CODE_OTP_FAILED)
    val isSessionInvalid: Boolean get() = code == 106 || code == 107 || code == CODE_SID_INVALID
    internal val isUploadNameConflict: Boolean get() = code == 1805 || code == 414 ||
        (api.startsWith("SYNO.FileStation.") && code == 401 && subCodes.isNotEmpty() && subCodes.all { it == 1805 || it == 414 })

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
                    100 -> bi("未知 DSM 错误", "Unknown DSM error")
                    101 -> bi("请求缺少接口名称、方法或版本", "The request is missing an API name, method or version")
                    102 -> bi("请求的 API 不存在", "The requested API does not exist")
                    103 -> bi("请求的方法不存在", "The requested method does not exist")
                    104 -> bi("当前 DSM 版本不支持该接口版本", "This DSM version does not support the requested API version")
                    105 -> bi("当前会话无权执行此操作", "This session does not have permission for this action")
                    106 -> bi("会话超时", "Session expired")
                    107 -> bi("会话被其他登录中断", "Another sign-in ended this session")
                    119 -> bi("登录凭证已失效，需要重新认证", "Sign-in credentials expired. Sign in again.")
                    else -> bi("DSM 请求失败", "DSM request failed")
                }
                api == "SYNO.API.Auth" -> when (code) {
                    400 -> bi("账号或密码错误", "Incorrect account or password")
                    401 -> bi("该账号已被停用", "This account is disabled")
                    402 -> bi("权限不足", "Insufficient permissions")
                    403 -> bi("需要二次验证 (OTP 动态口令)", "Two-factor verification (OTP) required")
                    404 -> bi("二次验证口令错误", "Incorrect verification code")
                    406 -> bi("必须开启二次验证才能登录", "Set up two-factor verification to sign in")
                    407 -> bi("IP 已被自动封锁，请检查 DSM 安全设置", "IP address blocked. Check DSM security settings.")
                    408, 409 -> bi("账号密码已过期", "The account password expired")
                    410 -> bi("必须更改账号密码", "A password change is required")
                    else -> bi("DSM 认证失败", "DSM authentication failed")
                }
                isFileStation -> fileError(api, code) ?: bi("File Station 文件操作失败", "File Station operation failed")
                api.startsWith("SYNO.Chat.") -> when (code) {
                    400 -> bi("未找到聊天用户", "Chat user not found")
                    401 -> bi("当前账号未加入该频道或未开启 Synology Chat 权限", "This account has not joined the channel or lacks Chat permission")
                    402 -> bi("消息不存在", "Message not found")
                    403 -> bi("频道不存在", "Channel not found")
                    404 -> bi("当前账号无权执行该频道操作", "This account cannot perform this channel action")
                    406 -> bi("头像图片读取失败，请换一张 JPG/PNG 图片", "Could not read the avatar. Try a JPG or PNG.")
                    409 -> bi("上传的文件体积超出限制", "File exceeds the upload size limit")
                    else -> bi("Synology Chat 拒绝了该请求", "Synology Chat rejected the request")
                }
                else -> bi("DSM 请求失败", "DSM request failed")
            }
            val source = if (api.isEmpty()) "" else bi("$api，", "$api, ")
            val children = if (isFileStation) subCodes.distinct().filter { it != code } else emptyList()
            val suffix = if (children.isEmpty()) "" else children.joinToString(bi("；", "; "), prefix = bi("；子错误：", "; details: ")) {
                val reason = fileError(api, it)
                if (reason == null) it.toString() else "$it $reason"
            }
            return DsmException(code, bi("$detail（${source}错误码 $code$suffix）", "$detail (${source}code $code$suffix)"), api, children)
        }

        private fun fileError(api: String, code: Int): String? = when (code) {
            400 -> bi("文件操作参数无效", "Invalid file operation parameters")
            401 -> bi("文件操作失败，File Station 未说明具体原因", "File operation failed; File Station provided no details")
            402 -> bi("系统繁忙", "System busy")
            403 -> bi("执行文件操作的用户无效", "Invalid user for the file operation")
            404 -> bi("执行文件操作的用户组无效", "Invalid group for the file operation")
            407 -> bi("无权执行此文件操作", "Permission denied for this file operation")
            408 -> bi("目标文件或目录不存在", "Destination file or folder not found")
            411 -> bi("目标文件系统只读", "Destination file system is read-only")
            414 -> bi("目标文件已存在", "Destination file already exists")
            415 -> bi("存储配额已满", "Storage quota reached")
            416 -> bi("磁盘剩余空间不足", "Not enough free disk space")
            417 -> bi("文件读写错误", "File read/write error")
            418 -> bi("文件名或路径无效", "Invalid file name or path")
            419 -> bi("文件名无效", "Invalid file name")
            else -> if (api == "SYNO.FileStation.Upload") when (code) {
                1800 -> bi("上传缺少 Content-Length 或实际文件长度不符", "Missing Content-Length or upload size mismatch")
                1801 -> bi("等待上传数据超时", "Timed out waiting for upload data")
                1802 -> bi("上传文件缺少文件名", "The upload has no file name")
                1803 -> bi("上传连接已取消", "Upload connection cancelled")
                1804 -> bi("文件超过 FAT 文件系统大小限制", "File exceeds the FAT file system size limit")
                1805 -> bi("目标文件已存在，未指定覆盖或跳过", "Destination exists and no overwrite or skip option was specified")
                else -> null
            } else null
        }
    }
}
