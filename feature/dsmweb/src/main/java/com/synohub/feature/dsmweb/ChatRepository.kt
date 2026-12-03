package com.synohub.feature.dsmweb

import com.synohub.core.dsm.bi
import com.synohub.core.dsm.DsmClient
import com.synohub.core.dsm.arr
import com.synohub.core.dsm.boolVal
import com.synohub.core.dsm.intVal
import com.synohub.core.dsm.longVal
import com.synohub.core.dsm.obj
import com.synohub.core.dsm.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.InputStream

data class ChatUser(
    val userId: Long,
    val username: String,
    val nickname: String,
    val type: String,
    val status: String,
    val avatarColorHex: String,
    val avatarVersion: Long
) {
    val displayName: String
        get() = nickname.ifBlank { username }.ifBlank { bi("用户 $userId", "User $userId") }
}

data class ChatChannel(
    val channelId: Long,
    val name: String,
    val type: String,
    val purpose: String,
    val unread: Int,
    val lastPostAt: Long,
    val totalMemberCount: Int,
    val isStar: Boolean,
    val memberIds: List<Long>,
    val isHidden: Boolean = false,
    val hasUnreadBadge: Boolean = unread > 0
) {
    val isDirectMessage: Boolean get() = type == "direct" || (type == "anonymous" && memberIds.size == 2)
    val supportsHide: Boolean get() = type != "synobot" && !hasUnreadBadge
    val supportsClose: Boolean get() = channelId != 1L && channelId != 2L && type != "synobot" && type != "chatbot"
    val supportsLeave: Boolean get() = channelId != 1L && (type == "public" || type == "private")
}

data class ChatPost(
    val postId: Long,
    val channelId: Long,
    val creatorId: Long,
    val createAt: Long,
    val message: String,
    val type: String,
    val systemEvent: String,
    val systemTargetUserId: Long,
    val fileName: String,
    val fileSize: Long,
    val fileMime: String,
    val isImage: Boolean,
    val imageAspectRatio: Float? = null
) {
    val isFile: Boolean get() = fileName.isNotBlank() || type == "file"
    val isSystem: Boolean get() = type == "system"

    internal fun openAttachment(previewImage: () -> Unit, downloadFile: () -> Unit) {
        if (isImage) previewImage() else if (isFile) downloadFile()
    }
}

class ChatRepository(
    private val client: DsmClient
) {
    fun isChatAvailable(): Boolean =
        client.isApiAvailable("SYNO.Chat.Channel") && client.isApiAvailable("SYNO.Chat.Post")

    suspend fun ensureChatLogin() {
        if (!client.isApiAvailable("SYNO.Chat.User")) return
        runCatching {
            client.post(
                api = "SYNO.Chat.User",
                preferredVersion = 2,
                method = "login"
            )
        }.recoverCatching {
            client.get(
                api = "SYNO.Chat.User",
                preferredVersion = 2,
                method = "login"
            )
        }
    }

    suspend fun getCurrentUser(): ChatUser? {
        val data = client.get(
            api = "SYNO.Chat.User",
            preferredVersion = 3,
            method = "get"
        )
        val userObj = data.obj("user") ?: data
        val uid = userObj.longVal("user_id")
        return if (uid > 0L) parseUser(userObj) else null
    }

    suspend fun listUsers(): List<ChatUser> {
        val data = client.get(
            api = "SYNO.Chat.User",
            preferredVersion = 3,
            method = "list"
        )
        return data.arr("users")?.mapNotNull { el ->
            (el as? JsonObject)?.let(::parseUser)
        }.orEmpty()
    }

    suspend fun channelMemberIds(channelId: Long): List<Long> {
        val data = client.get(
            api = "SYNO.Chat.Channel.Member", preferredVersion = 1, method = "get",
            params = mapOf("channel_id" to channelId.toString())
        )
        return parseChannelMemberIds(data)
    }

    fun avatarUrl(user: ChatUser, baseUrl: String, size: String = "S"): String? {
        if (user.avatarVersion <= 0 || !client.isApiAvailable("SYNO.Chat.User.Avatar")) return null
        return client.buildDirectUrl(
            api = "SYNO.Chat.User.Avatar", preferredVersion = 1, method = "get",
            params = mapOf("user_id" to user.userId.toString(), "type" to size, "v" to user.avatarVersion.toString()),
            baseUrl = baseUrl
        )
    }

    suspend fun uploadAvatar(
        fileName: String,
        mimeType: String,
        contentLength: Long,
        openStream: () -> InputStream
    ) {
        client.postMultipart(
            api = "SYNO.Chat.User",
            preferredVersion = 3,
            method = "set",
            formFields = emptyMap(),
            apiQueryParams = emptyMap(),
            filePartName = "avatar",
            fileName = fileName,
            mimeType = mimeType,
            contentLength = contentLength,
            openStream = openStream
        )
    }

    suspend fun removeAvatar() {
        client.post(
            api = "SYNO.Chat.User",
            preferredVersion = 3,
            method = "set",
            params = mapOf("remove_avatar" to "true")
        )
    }

    suspend fun listChannels(): List<ChatChannel> {
        val data = client.get(
            api = "SYNO.Chat.Channel",
            preferredVersion = 5,
            method = "list",
            params = mapOf("is_joined" to "true")
        )
        val joined = data.arr("channels") ?: error(bi("Chat 未返回已加入的频道列表", "Chat did not return the joined channels"))
        return joined.map { parseChannel(it.jsonObject) }
            .sortedWith(compareByDescending<ChatChannel> { it.unread > 0 }.thenByDescending { it.lastPostAt })
    }

    suspend fun listPosts(channelId: Long, prevCount: Int = 60): List<ChatPost> {
        val data = client.get(
            api = "SYNO.Chat.Post",
            preferredVersion = 5,
            method = "list",
            params = mapOf(
                "channel_id" to channelId.toString(),
                "prev_count" to prevCount.toString(),
                "next_count" to "0"
            )
        )
        return data.arr("posts")
            ?.mapNotNull { el -> (el as? JsonObject)?.let(::parsePost) }
            ?.filter { it.postId > 0L }
            ?.sortedBy { it.postId }
            .orEmpty()
    }

    suspend fun sendTextMessage(channelId: Long, text: String) {
        client.post(
            api = "SYNO.Chat.Post",
            preferredVersion = 5,
            method = "create",
            params = mapOf(
                "channel_id" to channelId.toString(),
                "type" to "normal",
                "message" to text
            )
        )
    }

    suspend fun sendFileMessage(
        channelId: Long,
        fileName: String,
        mimeType: String,
        contentLength: Long,
        openStream: () -> InputStream
    ) {
        client.postMultipart(
            api = "SYNO.Chat.Post",
            preferredVersion = 5,
            method = "create",
            formFields = mapOf(
                "type" to "file",
                "message" to ""
            ),
            apiQueryParams = mapOf("channel_id" to channelId.toString()),
            filePartName = "file",
            fileName = fileName,
            mimeType = mimeType,
            contentLength = contentLength,
            openStream = openStream
        )
    }

    suspend fun deletePost(postId: Long) {
        client.post(
            api = "SYNO.Chat.Post",
            preferredVersion = 8,
            method = "delete",
            params = mapOf(
                "post_id" to postId.toString(),
                "real_delete" to "true"
            )
        )
    }

    suspend fun markChannelViewed(channelId: Long, timestampMs: Long) {
        runCatching {
            client.post(
                api = "SYNO.Chat.Channel",
                preferredVersion = 2,
                method = "view",
                params = mapOf(
                    "channel_id" to channelId.toString(),
                    "last_view_at" to timestampMs.toString()
                )
            )
        }
    }

    suspend fun createChannel(name: String, isPrivate: Boolean) {
        client.post(
            api = "SYNO.Chat.Channel.Named",
            preferredVersion = 1,
            method = "create",
            params = mapOf(
                "name" to name.trim(),
                "type" to if (isPrivate) "private" else "public",
                "user_ids" to "[]"
            )
        )
    }

    suspend fun initiateDirectChannel(myUserId: Long, targetUserId: Long): ChatChannel {
        require(myUserId > 0 && targetUserId > 0 && myUserId != targetUserId) { bi("需要两个不同的 Chat 用户", "Choose two different Chat users") }
        val data = client.post(
            api = "SYNO.Chat.Channel.Anonymous",
            preferredVersion = 2,
            method = "initiate",
            params = mapOf(
                "user_ids" to "[$myUserId,$targetUserId]",
                "encrypted" to "false",
                "channel_key_encs" to "[]"
            )
        )
        val channel = parseChannel(data)
        check(channel.channelId > 0L) { bi("Chat 未返回私聊频道编号", "Chat did not return a direct-message channel ID") }
        if (channel.isHidden) {
            client.post(
                api = "SYNO.Chat.Channel", preferredVersion = 2, method = "show",
                params = mapOf("channel_id" to channel.channelId.toString())
            )
        }
        return channel.copy(
            type = "anonymous",
            memberIds = channel.memberIds.ifEmpty { listOf(myUserId, targetUserId) },
            isHidden = false
        )
    }

    suspend fun closeChannel(channelId: Long) {
        client.post(
            api = "SYNO.Chat.Channel",
            preferredVersion = 4,
            method = "close",
            params = mapOf("channel_id" to channelId.toString())
        )
    }

    suspend fun leaveChannel(channelId: Long) {
        client.post(
            api = "SYNO.Chat.Channel.Named",
            preferredVersion = 1,
            method = "disjoin",
            params = mapOf("channel_id" to channelId.toString())
        )
    }

    suspend fun hideChannel(channelId: Long) {
        client.post(
            api = "SYNO.Chat.Channel",
            preferredVersion = 2,
            method = "hide",
            params = mapOf("channel_id" to channelId.toString())
        )
    }

    fun buildFileThumbUrl(postId: Long, baseUrl: String, expanded: Boolean = false): String =
        client.buildDirectUrl(
            baseUrl = baseUrl,
            api = "SYNO.Chat.Post.File",
            preferredVersion = 2,
            method = "thumbnail",
            params = mapOf(
                "post_id" to postId.toString(),
                "type" to JsonPrimitive(if (expanded) "XL" else "M").toString()
            )
        )

    fun buildFileDownloadUrl(postId: Long, baseUrl: String): String =
        client.buildDirectUrl(
            baseUrl = baseUrl,
            api = "SYNO.Chat.Post.File",
            preferredVersion = 2,
            method = "get",
            params = mapOf("post_id" to postId.toString())
        )

    private fun parseUser(obj: JsonObject): ChatUser {
        val props = obj.obj("user_props")
        return ChatUser(
            userId = obj.longVal("user_id"),
            username = obj.str("username"),
            nickname = obj.str("nickname"),
            type = obj.str("type").ifBlank { "human" },
            status = obj.str("status"),
            avatarColorHex = props?.str("avatar_color").orEmpty(),
            avatarVersion = obj.longVal("avatar_version")
        )
    }

    private fun parseChannel(obj: JsonObject): ChatChannel {
        val memberIds = (obj["members"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content?.toLongOrNull() }
            .orEmpty()
        return ChatChannel(
            channelId = obj.longVal("channel_id"),
            name = obj.str("name"),
            type = obj.str("type").ifBlank { "public" },
            purpose = obj.str("purpose"),
            unread = obj.intVal("unread", 0),
            lastPostAt = obj.longVal("last_post_at"),
            totalMemberCount = obj.intVal("total_member_count", 1),
            isStar = obj.boolVal("is_star"),
            memberIds = memberIds,
            isHidden = isHiddenFromConversationList(obj),
            hasUnreadBadge = hasUnreadBadge(obj)
        )
    }

    private fun parsePost(obj: JsonObject): ChatPost {
        val sys = obj.obj("system_props")
        val targetUsers = sys?.arr("target_user_ids")
        val targetUid = (targetUsers?.firstOrNull() as? JsonPrimitive)?.content?.toLongOrNull()
            ?: sys?.longVal("effective_user_id")
            ?: 0L

        val fileObj = when (val fp = obj["file_props"]) {
            is JsonObject -> fp
            is JsonArray -> fp.firstOrNull()?.jsonObject
            else -> obj.obj("props")?.obj("file")
        }
        val fileName = fileObj?.str("name").orEmpty()
            .ifBlank { fileObj?.str("filename").orEmpty() }
        val fileMime = fileObj?.str("mime_type").orEmpty()
            .ifBlank { fileObj?.str("type").orEmpty() }
        val fileSize = fileObj?.longVal("size") ?: 0L
        val isImage = fileObj?.boolVal("is_image") == true

        return ChatPost(
            postId = obj.longVal("post_id"),
            channelId = obj.longVal("channel_id"),
            creatorId = obj.longVal("creator_id"),
            createAt = obj.longVal("create_at"),
            message = obj.str("message"),
            type = obj.str("type").ifBlank { "normal" },
            systemEvent = sys?.str("event").orEmpty(),
            systemTargetUserId = targetUid,
            fileName = fileName,
            fileSize = fileSize,
            fileMime = fileMime,
            isImage = isImage,
            imageAspectRatio = fileObj?.obj("image")?.let { image ->
                val w = image.intVal("width")
                val h = image.intVal("height")
                if (w > 0 && h > 0) w.toFloat() / h else null
            }
        )
    }
}

// Chat's joined list includes hidden channels; hiding is a per-user sidebar state, not a disjoin.
internal fun hasUnreadBadge(data: JsonObject): Boolean {
    val countsAll = data.boolVal("encrypted") || data.str("type") in setOf("anonymous","direct","chatbot")
    return data.intVal(if (countsAll) "unread" else "unread_mention") > 0 ||
        data.obj("unread_thread")?.values?.any { ((it as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L) > 0 } == true
}

internal fun isHiddenFromConversationList(data: JsonObject): Boolean {
    val type = data.str("type")
    if (type == "synobot") return false
    val unread = data.intVal("unread") > 0
    val mentions = data.intVal("unread_mention") > 0
    val comments = data.obj("unread_thread")?.values?.any {
        ((it as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L) > 0L
    } == true
    val hideAt = data.longVal("last_hide_at")
    val hiddenSinceView = hideAt > 0L && hideAt >= data.longVal("last_view_at")
    return when (type) {
        "anonymous", "direct" -> hiddenSinceView && !unread && !comments
        "chatbot" -> hiddenSinceView && !unread
        else -> {
            if (data.longVal("channel_id") in 1L..2L && data.longVal("hide_global_at") > 0L) return true
            val allPosts = data.boolVal("encrypted") || data.obj("preferences")?.str("notification_desktop") == "all"
            hiddenSinceView && !comments && !mentions && !(allPosts && unread)
        }
    }
}

internal fun parseChannelMemberIds(data: JsonObject): List<Long> {
    val ids = data.arr("user_ids") ?: error(bi("Chat 未返回成员列表", "Chat did not return a member list"))
    return ids.map { (it as? JsonPrimitive)?.content?.toLongOrNull() ?: error(bi("Chat 返回了无效的成员编号", "Chat returned an invalid member ID")) }.distinct()
}
