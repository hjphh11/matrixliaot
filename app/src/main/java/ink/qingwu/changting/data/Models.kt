package ink.qingwu.changting.data

import kotlinx.serialization.Serializable

/**
 * 一台 Matrix 服务器的「协议画像」：发现阶段探测出来后，后续所有请求都按它来挑路径。
 */
@Serializable
data class ServerProfile(
    val serverName: String,
    val baseUrl: String,
    val inputServer: String,
    val specVersions: List<String>,
    val apiPrefix: String,            // "/_matrix/client/v3" 或 "/_matrix/client/r0"
    val mediaMode: String,            // "authenticated"（v1.11+ 认证媒体）或 "legacy"（_matrix/media/v3）
    val serverVersion: String? = null, // 例如 "Synapse 1.167.1"
    val loginFlows: List<String> = emptyList(),
    val unstableFeatures: List<String> = emptyList()
) {
    val maxVersion: String
        get() = specVersions.lastOrNull { it.startsWith("v") } ?: specVersions.lastOrNull() ?: "未知"

    fun specAtLeast(major: Int, minor: Int): Boolean = specVersions.any { v ->
        val m = Regex("""^v?(\d+)\.(\d+)""").find(v) ?: return@any false
        val maj = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        maj > major || (maj == major && min >= minor)
    }

    fun supports(feature: String): Boolean = unstableFeatures.contains(feature)

    val capabilities: List<String>
        get() = buildList {
            add(
                if (apiPrefix.contains("/v3")) "Client API v3（规范 v1.1 及以上）"
                else "旧版 Client API r0（自动回退，兼容 r0.6 服务器）"
            )
            add(
                if (mediaMode == "authenticated") "认证媒体接口 _matrix/client/v1/media（规范 v1.11+）"
                else "旧版媒体接口 _matrix/media/v3（规范 v1.10 及以下）"
            )
            add(
                if (specAtLeast(1, 12)) "房间版本 v12（房间 ID 不再携带域名，已按不透明 ID 处理）"
                else "传统房间 ID（含域名部分）"
            )
            if (supports("org.matrix.simplified_msc3575") || supports("org.matrix.msc3575")) {
                add("服务端支持 Sliding Sync（MSC3575），当前使用标准 /sync")
            }
            if (unstableFeatures.any { it.contains("e2e_cross_signing") || it.contains("e2ee_cross_signing") }) {
                add("服务端支持端到端加密交叉签名")
            }
            add("服务器发现：.well-known + /_matrix/client/versions 自动协商")
        }
}

@Serializable
data class Session(
    val userId: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAt: Long = 0L,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val profile: ServerProfile
)

data class RoomSummary(
    val roomId: String,
    val name: String = "",
    val explicitName: String = "",
    val avatarUrl: String? = null,
    val topic: String = "",
    val alias: String? = null,
    val encrypted: Boolean = false,
    val isSpace: Boolean = false,
    val isDirect: Boolean = false,
    val membership: String = "join", // join / invite
    val inviter: String? = null,
    val inviterName: String? = null,
    val lastTs: Long = 0L,
    val lastBody: String = "",
    val lastSender: String? = null,
    val lastEventId: String? = null,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val unread: Int = 0,
    val highlight: Int = 0,
    val mentioned: Boolean = false,
    val memberCount: Int = 0
)

@kotlinx.serialization.Serializable
data class Message(
    val eventId: String,
    val roomId: String,
    val sender: String,
    val senderName: String,
    val ts: Long,
    val kind: String,           // text / notice / emote / image / video / audio / file / sticker / system / encrypted / reaction
    val body: String,
    val mediaUrl: String? = null,
    val mime: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val size: Long = 0L,
    val filename: String? = null,
    val relatesTo: String? = null,
    val reactionKey: String? = null,
    val edited: Boolean = false,
    val redacted: Boolean = false,
    val status: String = "sent", // sent / sending / uploading / failed
    val txnId: String? = null,
    val fallback: Quote? = null,
    val bundle: String? = null,
    val html: String? = null,
    val shield: String? = null,
    val mentionIds: List<String> = emptyList()
)

fun Message.canForward() = status == "sent" && !redacted && when (kind) {
    "text", "notice", "emote" -> body.isNotBlank()
    "image", "audio", "video", "file", "sticker" -> mediaUrl?.startsWith("mxc://") == true
    else -> false
}

data class Member(
    val roomId: String,
    val userId: String,
    val displayName: String = "",
    val avatarUrl: String? = null,
    val membership: String = "join"
)

data class Contact(
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val directRoomId: String? = null
)

data class PublicRoom(
    val roomId: String,
    val name: String,
    val topic: String,
    val members: Int,
    val avatarUrl: String? = null,
    val alias: String? = null
)

data class PublicRoomsPage(
    val rooms: List<PublicRoom>,
    val nextBatch: String? = null
)

data class SyncState(
    val connected: Boolean = false,
    val lastSyncAt: Long = 0L,
    val attempt: Long = 0L,
    val error: String? = null
)

data class DirectoryState(
    val loading: Boolean = false,
    val rooms: List<PublicRoom> = emptyList(),
    val nextBatch: String? = null,
    val error: String? = null,
    val loadingMore: Boolean = false
)

/** UnifiedPush 离线推送的连接状态（分发器 → 端点 → 服务端 pusher → 网关）。 */
data class UnifiedPushState(
    val distributor: String? = null,   // 已选中的分发器包名（如 io.heckel.ntfy）
    val endpoint: String? = null,      // 分发器分配的 UnifiedPush 端点（如 https://ntfy.sh/upXXXX?up=1）
    val gateway: String? = null,       // 由端点推导出的 Matrix 推送网关（.../_matrix/push/v1/notify）
    val connected: Boolean = false,    // 服务端 pusher 已注册成功
    val busy: Boolean = false,         // 正在向服务端注册 pusher
    val error: String? = null,
    val lastPushAt: Long = 0L          // 最近一次收到推送的时间
) {
    val distributorInstalled: Boolean get() = !distributor.isNullOrBlank()
}

/** 把 mxid 的本地部分取出来做兜底显示名。 */
fun mxidLocalpart(userId: String): String {
    if (!userId.startsWith("@")) return userId
    val rest = userId.removePrefix("@")
    val idx = rest.indexOf(':')
    return if (idx > 0) rest.substring(0, idx) else rest
}

/** One list selection. A saved chat may outlive several visits to the same room. */
data class GroupEntry(
    val roomId: String,
    val count: Int,
    val head: String,
    val readThrough: String?,
    val visit: Long = android.os.SystemClock.elapsedRealtimeNanos()
) : java.io.Serializable
