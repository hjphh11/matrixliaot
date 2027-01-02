package ink.qingwu.changting.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 本地缓存（SQLite 原生 API，不引 Room/KSP）：房间、消息、成员、键值 meta。
 */
class ChatDb(context: Context) : SQLiteOpenHelper(context.applicationContext, "changting.db", null, 4) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE rooms(
                room_id TEXT PRIMARY KEY,
                name TEXT DEFAULT '',
                explicit_name TEXT DEFAULT '',
                avatar_url TEXT,
                topic TEXT DEFAULT '',
                alias TEXT,
                encrypted INTEGER DEFAULT 0,
                is_space INTEGER DEFAULT 0,
                is_direct INTEGER DEFAULT 0,
                membership TEXT DEFAULT 'join',
                inviter TEXT,
                inviter_name TEXT,
                last_ts INTEGER DEFAULT 0,
                last_body TEXT DEFAULT '',
                last_sender TEXT,
                last_event_id TEXT,
                unread INTEGER DEFAULT 0,
                highlight INTEGER DEFAULT 0,
                mentioned INTEGER DEFAULT 0,
                member_count INTEGER DEFAULT 0
            )"""
        )
        db.execSQL(
            """CREATE TABLE messages(
                event_id TEXT PRIMARY KEY,
                room_id TEXT NOT NULL,
                sender TEXT DEFAULT '',
                sender_name TEXT DEFAULT '',
                ts INTEGER DEFAULT 0,
                kind TEXT DEFAULT 'text',
                body TEXT DEFAULT '',
                media_url TEXT,
                mime TEXT,
                width INTEGER DEFAULT 0,
                height INTEGER DEFAULT 0,
                size INTEGER DEFAULT 0,
                filename TEXT,
                relates_to TEXT,
                reaction_key TEXT,
                edited INTEGER DEFAULT 0,
                redacted INTEGER DEFAULT 0,
                status TEXT DEFAULT 'sent',
                bundle TEXT,
                html TEXT,
                shield TEXT,
                mentions TEXT,
                txn_id TEXT
            )"""
        )
        db.execSQL("CREATE INDEX idx_messages_room_ts ON messages(room_id, ts)")
        db.execSQL(
            """CREATE TABLE members(
                room_id TEXT NOT NULL,
                user_id TEXT NOT NULL,
                display_name TEXT DEFAULT '',
                avatar_url TEXT,
                membership TEXT DEFAULT 'join',
                PRIMARY KEY(room_id, user_id)
            )"""
        )
        db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 4) db.execSQL("ALTER TABLE messages ADD COLUMN shield TEXT")
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE messages ADD COLUMN html TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN mentions TEXT")
            db.execSQL("ALTER TABLE rooms ADD COLUMN mentioned INTEGER DEFAULT 0")
        }
        if (oldVersion < 2) db.execSQL("ALTER TABLE messages ADD COLUMN bundle TEXT")
    }

    // ------------------------------------------------------------------ meta

    @Synchronized
    fun putMeta(key: String, value: String) {
        val cv = ContentValues().apply { put("key", key); put("value", value) }
        writableDatabase.insertWithOnConflict("meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun getMeta(key: String): String? {
        readableDatabase.rawQuery("SELECT value FROM meta WHERE key=?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    @Synchronized
    fun transaction(block: () -> Unit) {
        val database = writableDatabase
        database.beginTransaction()
        try {
            block()
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    @Synchronized
    fun removeMeta(key: String) {
        writableDatabase.delete("meta", "key=?", arrayOf(key))
    }

    @Synchronized
    fun setSelf(userId: String) = putMeta("self_id", userId)

    // ------------------------------------------------------------------ 房间

    private fun Cursor.toRoom(): RoomSummary = RoomSummary(
        roomId = getString(getColumnIndexOrThrow("room_id")),
        name = getString(getColumnIndexOrThrow("name")) ?: "",
        explicitName = getString(getColumnIndexOrThrow("explicit_name")) ?: "",
        avatarUrl = getString(getColumnIndexOrThrow("avatar_url")),
        topic = getString(getColumnIndexOrThrow("topic")) ?: "",
        alias = getString(getColumnIndexOrThrow("alias")),
        encrypted = getInt(getColumnIndexOrThrow("encrypted")) != 0,
        isSpace = getInt(getColumnIndexOrThrow("is_space")) != 0,
        isDirect = getInt(getColumnIndexOrThrow("is_direct")) != 0,
        membership = getString(getColumnIndexOrThrow("membership")) ?: "join",
        inviter = getString(getColumnIndexOrThrow("inviter")),
        inviterName = getString(getColumnIndexOrThrow("inviter_name")),
        lastTs = getLong(getColumnIndexOrThrow("last_ts")),
        lastBody = getString(getColumnIndexOrThrow("last_body")) ?: "",
        lastSender = getString(getColumnIndexOrThrow("last_sender")),
        lastEventId = getString(getColumnIndexOrThrow("last_event_id")),
        unread = getInt(getColumnIndexOrThrow("unread")),
        mentioned = getInt(getColumnIndexOrThrow("mentioned")) != 0,
        highlight = getInt(getColumnIndexOrThrow("highlight")),
        memberCount = getInt(getColumnIndexOrThrow("member_count"))
    )

    private fun roomValues(room: RoomSummary) = ContentValues().apply {
        put("room_id", room.roomId)
        put("name", room.name)
        put("explicit_name", room.explicitName)
        put("avatar_url", room.avatarUrl)
        put("topic", room.topic)
        put("alias", room.alias)
        put("encrypted", if (room.encrypted) 1 else 0)
        put("is_space", if (room.isSpace) 1 else 0)
        put("is_direct", if (room.isDirect) 1 else 0)
        put("membership", room.membership)
        put("inviter", room.inviter)
        put("inviter_name", room.inviterName)
        put("last_ts", room.lastTs)
        put("last_body", room.lastBody)
        put("last_sender", room.lastSender)
        put("last_event_id", room.lastEventId)
        put("unread", room.unread)
        put("highlight", room.highlight)
        put("mentioned", room.mentioned)
        put("member_count", room.memberCount)
    }

    @Synchronized
    fun ensureRoom(roomId: String) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO rooms(room_id) VALUES (?)", arrayOf(roomId))
    }

    @Synchronized
    fun getRoom(roomId: String): RoomSummary? {
        readableDatabase.rawQuery("SELECT * FROM rooms WHERE room_id=?", arrayOf(roomId)).use { c ->
            return if (c.moveToFirst()) c.toRoom() else null
        }
    }

    @Synchronized
    fun upsertRoom(room: RoomSummary) {
        writableDatabase.insertWithOnConflict("rooms", null, roomValues(room), SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun deleteRoom(roomId: String) {
        writableDatabase.apply {
            execSQL("DELETE FROM members WHERE room_id=?", arrayOf(roomId))
            execSQL("DELETE FROM rooms WHERE room_id=?", arrayOf(roomId))
            clearRoomHistory(roomId)
            removeMeta("pins:$roomId")
            removeMeta("hidden:$roomId")
            removeMeta("cleared:$roomId")
            val deleted = "deleted:${roomId.length}:$roomId:"
            delete("meta", "substr(key,1,?)=?", arrayOf(deleted.length.toString(), deleted))
        }
    }

    @Synchronized
    fun clearRoomHistory(roomId: String, keepPinned: Boolean = false, sentOnly: Boolean = false) {
        val where = if (sentOnly) "room_id=? AND status='sent'" else "room_id=?"
        writableDatabase.apply {
            execSQL("DELETE FROM meta WHERE key IN (SELECT 'duration:'||event_id FROM messages WHERE $where)", arrayOf(roomId))
            execSQL("DELETE FROM meta WHERE key IN (SELECT 'cipher:'||event_id FROM messages WHERE $where)", arrayOf(roomId))
            delete("messages", where, arrayOf(roomId))
            if (!sentOnly) execSQL("DELETE FROM meta WHERE key LIKE 'secure:%' AND key NOT IN (SELECT media_url FROM messages WHERE media_url IS NOT NULL)")
            execSQL("UPDATE rooms SET last_ts=0,last_body='',last_sender=NULL,last_event_id=NULL,unread=0,highlight=0,mentioned=0 WHERE room_id=?", arrayOf(roomId))
            if (!keepPinned) removeMeta("pinned:$roomId")
            removeMeta("unread:$roomId")
            removeMeta("older:$roomId")
            removeMeta("readBoundary:$roomId")
            val prefix = "history:${roomId.length}:$roomId:"
            delete("meta", "substr(key,1,?)=?", arrayOf(prefix.length.toString(), prefix))
        }
    }

    @Synchronized
    fun updateExplicitName(roomId: String, name: String) {
        writableDatabase.execSQL("UPDATE rooms SET explicit_name=? WHERE room_id=?", arrayOf(name, roomId))
        recomputeNameLocked(roomId)
    }

    @Synchronized
    fun setAvatar(roomId: String, url: String?) {
        writableDatabase.execSQL("UPDATE rooms SET avatar_url=? WHERE room_id=?", arrayOf(url, roomId))
    }

    @Synchronized
    fun setTopic(roomId: String, topic: String) {
        writableDatabase.execSQL("UPDATE rooms SET topic=? WHERE room_id=?", arrayOf(topic, roomId))
    }

    @Synchronized
    fun setAlias(roomId: String, alias: String?) {
        writableDatabase.execSQL("UPDATE rooms SET alias=? WHERE room_id=?", arrayOf(alias, roomId))
        recomputeNameLocked(roomId)
    }

    @Synchronized
    fun setEncrypted(roomId: String) {
        writableDatabase.execSQL("UPDATE rooms SET encrypted=1 WHERE room_id=?", arrayOf(roomId))
    }

    @Synchronized
    fun setSpace(roomId: String) {
        writableDatabase.execSQL("UPDATE rooms SET is_space=1 WHERE room_id=?", arrayOf(roomId))
    }

    @Synchronized
    fun setDirect(roomId: String, direct: Boolean = true) {
        writableDatabase.execSQL("UPDATE rooms SET is_direct=? WHERE room_id=?", arrayOf(if (direct) 1 else 0, roomId))
    }

    @Synchronized
    fun setMembership(roomId: String, membership: String) {
        writableDatabase.execSQL("UPDATE rooms SET membership=? WHERE room_id=?", arrayOf(membership, roomId))
    }

    @Synchronized
    fun markMentioned(roomId: String) {
        writableDatabase.execSQL("UPDATE rooms SET mentioned=1 WHERE room_id=?", arrayOf(roomId))
    }

    @Synchronized
    fun updateUnread(roomId: String, unread: Int, highlight: Int) {
        writableDatabase.execSQL("UPDATE rooms SET unread=?, highlight=? WHERE room_id=?", arrayOf(unread, highlight, roomId))
    }

    @Synchronized
    fun markRead(roomId: String) {
        removeMeta("unread:$roomId")
        writableDatabase.execSQL("UPDATE rooms SET unread=0, highlight=0,mentioned=0 WHERE room_id=?", arrayOf(roomId))
    }

    @Synchronized
    fun updateMemberCount(roomId: String, count: Int) {
        writableDatabase.execSQL("UPDATE rooms SET member_count=? WHERE room_id=?", arrayOf(count, roomId))
    }

    /** 更新列表里的「最后一条消息」预览；eventId 传 null 表示不覆盖已有的 last_event_id。 */
    @Synchronized
    fun updateRoomLast(roomId: String, ts: Long, preview: String, sender: String?, eventId: String?) {
        if (eventId != null) {
            if (getMeta("hidden:$roomId") != null && getRoom(roomId)?.lastEventId != eventId) {
                removeMeta("hidden:$roomId")
            }
            writableDatabase.execSQL(
                "UPDATE rooms SET last_ts=?, last_body=?, last_sender=?, last_event_id=? WHERE room_id=?",
                arrayOf(ts, preview, sender, eventId, roomId)
            )
        } else {
            writableDatabase.execSQL(
                "UPDATE rooms SET last_ts=?, last_body=?, last_sender=? WHERE room_id=?",
                arrayOf(ts, preview, sender, roomId)
            )
        }
    }

    @Synchronized
    fun updateRoomLastEventId(roomId: String, eventId: String?) {
        writableDatabase.execSQL("UPDATE rooms SET last_event_id=? WHERE room_id=?", arrayOf(eventId, roomId))
    }

    @Synchronized
    fun updateRoomLastBody(roomId: String, preview: String) {
        writableDatabase.execSQL("UPDATE rooms SET last_body=? WHERE room_id=?", arrayOf(preview, roomId))
    }

    @Synchronized
    fun listRooms(): List<RoomSummary> {
        val out = ArrayList<RoomSummary>()
        readableDatabase.rawQuery(
            """SELECT r.*, p.value AS pinned, h.value AS hidden, u.value AS manual_unread
                FROM rooms r LEFT JOIN meta p ON p.key='pinned:' || r.room_id
                LEFT JOIN meta h ON h.key='hidden:' || r.room_id
                LEFT JOIN meta u ON u.key='unread:' || r.room_id
                WHERE membership IN ('join','invite') AND is_space=0
                ORDER BY pinned IS NOT NULL DESC, last_ts DESC""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val room = c.toRoom()
                out.add(room.copy(
                    pinned = c.getInt(c.getColumnIndexOrThrow("pinned")) == 1,
                    hidden = room.membership == "join" && c.getInt(c.getColumnIndexOrThrow("hidden")) == 1,
                    unread = maxOf(room.unread, c.getInt(c.getColumnIndexOrThrow("manual_unread")))
                ))
            }
        }
        return out
    }

    @Synchronized
    fun recomputeName(roomId: String) = recomputeNameLocked(roomId)

    private fun recomputeNameLocked(roomId: String) {
        val db = writableDatabase
        val explicit: String
        val alias: String?
        db.rawQuery("SELECT explicit_name, alias FROM rooms WHERE room_id=?", arrayOf(roomId)).use { c ->
            if (!c.moveToFirst()) return
            explicit = c.getString(0) ?: ""
            alias = c.getString(1)
        }
        val name: String = if (explicit.isNotBlank()) {
            explicit
        } else {
            val self = getMeta("self_id") ?: ""
            val names = ArrayList<String>()
            db.rawQuery(
                "SELECT user_id, display_name FROM members WHERE room_id=? AND membership='join' AND user_id != ? ORDER BY rowid",
                arrayOf(roomId, self)
            ).use { c ->
                while (c.moveToNext()) {
                    val uid = c.getString(0)
                    val dn = c.getString(1)
                    names.add(if (!dn.isNullOrBlank()) dn else mxidLocalpart(uid))
                }
            }
            when {
                names.size == 1 -> names[0]
                names.size in 2..3 -> names.joinToString("、")
                names.size > 3 -> names.take(3).joinToString("、") + "…"
                !alias.isNullOrBlank() -> alias
                else -> roomId
            }
        }
        db.execSQL("UPDATE rooms SET name=? WHERE room_id=?", arrayOf(name, roomId))
    }

    // ------------------------------------------------------------------ 成员

    @Synchronized
    fun upsertMember(member: Member) {
        val cv = ContentValues().apply {
            put("room_id", member.roomId)
            put("user_id", member.userId)
            put("display_name", member.displayName)
            put("avatar_url", member.avatarUrl)
            put("membership", member.membership)
        }
        writableDatabase.insertWithOnConflict("members", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun memberMembership(roomId: String, userId: String): String? {
        readableDatabase.rawQuery(
            "SELECT membership FROM members WHERE room_id=? AND user_id=?", arrayOf(roomId, userId)
        ).use { c -> return if (c.moveToFirst()) c.getString(0) else null }
    }

    @Synchronized
    fun memberName(roomId: String, userId: String): String {
        val dn = readableDatabase.rawQuery(
            "SELECT display_name FROM members WHERE room_id=? AND user_id=?", arrayOf(roomId, userId)
        ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        return if (!dn.isNullOrBlank()) dn else mxidLocalpart(userId)
    }

    @Synchronized
    fun memberAvatar(roomId: String, userId: String): String? {
        readableDatabase.rawQuery(
            "SELECT avatar_url FROM members WHERE room_id=? AND user_id=?", arrayOf(roomId, userId)
        ).use { c -> return if (c.moveToFirst()) c.getString(0) else null }
    }

    @Synchronized
    fun countJoinedMembers(roomId: String): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM members WHERE room_id=? AND membership='join'", arrayOf(roomId)
        ).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    @Synchronized
    fun roomMembers(roomId: String): List<Member> {
        val out = ArrayList<Member>()
        readableDatabase.rawQuery(
            "SELECT user_id, display_name, avatar_url FROM members WHERE room_id=? AND membership='join' ORDER BY display_name COLLATE NOCASE",
            arrayOf(roomId)
        ).use { c ->
            while (c.moveToNext()) out.add(Member(roomId, c.getString(0), c.getString(1) ?: "", c.getString(2), "join"))
        }
        return out
    }

    @Synchronized
    fun listContacts(selfUserId: String): List<Contact> {
        val out = ArrayList<Contact>()
        readableDatabase.rawQuery(
            """SELECT m.user_id, MAX(m.display_name), MAX(m.avatar_url)
               FROM members m JOIN rooms r ON r.room_id = m.room_id
               WHERE m.membership='join' AND m.user_id != ? AND r.membership='join'
               GROUP BY m.user_id
               ORDER BY MAX(m.display_name) COLLATE NOCASE""",
            arrayOf(selfUserId)
        ).use { c ->
            while (c.moveToNext()) {
                val uid = c.getString(0)
                val dn = c.getString(1)
                out.add(Contact(uid, if (!dn.isNullOrBlank()) dn else mxidLocalpart(uid), c.getString(2), null))
            }
        }
        return out
    }

    // ------------------------------------------------------------------ 消息

    private fun Cursor.toMessage(): Message = Message(
        eventId = getString(getColumnIndexOrThrow("event_id")),
        roomId = getString(getColumnIndexOrThrow("room_id")),
        sender = getString(getColumnIndexOrThrow("sender")) ?: "",
        senderName = getString(getColumnIndexOrThrow("sender_name")) ?: "",
        ts = getLong(getColumnIndexOrThrow("ts")),
        kind = getString(getColumnIndexOrThrow("kind")) ?: "text",
        body = getString(getColumnIndexOrThrow("body")) ?: "",
        mediaUrl = getString(getColumnIndexOrThrow("media_url")),
        mime = getString(getColumnIndexOrThrow("mime")),
        width = getInt(getColumnIndexOrThrow("width")),
        height = getInt(getColumnIndexOrThrow("height")),
        size = getLong(getColumnIndexOrThrow("size")),
        filename = getString(getColumnIndexOrThrow("filename")),
        relatesTo = getString(getColumnIndexOrThrow("relates_to")),
        reactionKey = getString(getColumnIndexOrThrow("reaction_key")),
        edited = getInt(getColumnIndexOrThrow("edited")) != 0,
        redacted = getInt(getColumnIndexOrThrow("redacted")) != 0,
        status = getString(getColumnIndexOrThrow("status")) ?: "sent",
        shield = getString(getColumnIndexOrThrow("shield")),
        html = getString(getColumnIndexOrThrow("html")),
        mentionIds = getString(getColumnIndexOrThrow("mentions"))?.lines().orEmpty().filter { it.isNotBlank() },
        bundle = getString(getColumnIndexOrThrow("bundle")),
        txnId = getString(getColumnIndexOrThrow("txn_id"))
    ).withoutReplyFallback()

    private fun messageValues(m: Message) = ContentValues().apply {
        put("event_id", m.eventId)
        put("room_id", m.roomId)
        put("sender", m.sender)
        put("sender_name", m.senderName)
        put("ts", m.ts)
        put("kind", m.kind)
        put("body", m.body)
        put("media_url", m.mediaUrl)
        put("mime", m.mime)
        put("width", m.width)
        put("height", m.height)
        put("size", m.size)
        put("filename", m.filename)
        put("relates_to", m.relatesTo)
        put("reaction_key", m.reactionKey)
        put("edited", if (m.edited) 1 else 0)
        put("redacted", if (m.redacted) 1 else 0)
        put("status", m.status)
        put("bundle", m.bundle)
        put("html", m.html)
        put("shield", m.shield)
        put("mentions", m.mentionIds.joinToString("\n"))
        put("txn_id", m.txnId)
    }

    @Synchronized
    fun upsertMessage(m: Message) {
        writableDatabase.insertWithOnConflict("messages", null, messageValues(m), SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun getMessage(eventId: String): Message? {
        readableDatabase.rawQuery("SELECT * FROM messages WHERE event_id=?", arrayOf(eventId)).use { c ->
            return if (c.moveToFirst()) c.toMessage() else null
        }
    }

    @Synchronized
    fun restoreReply(room: String, event: String, target: String) {
        writableDatabase.execSQL(
            "UPDATE messages SET relates_to=? WHERE room_id=? AND event_id=? AND relates_to IS NULL AND redacted=0",
            arrayOf(target, room, event)
        )
    }

    @Synchronized
    fun deleteMessage(message: Message) {
        removeMeta("cipher:${message.eventId}")
        removeMeta("duration:${message.eventId}")
        writableDatabase.delete("messages", "room_id=? AND event_id=?", arrayOf(message.roomId, message.eventId))
        if (message.status == "sent") putMeta("deleted:${message.roomId.length}:${message.roomId}:${message.eventId}", "1")
    }

    @Synchronized
    fun deleted(roomId: String, id: String) = getMeta("deleted:${roomId.length}:$roomId:$id") != null

    @Synchronized
    fun lastVisible(roomId: String): Message? = readableDatabase.rawQuery(
        "SELECT * FROM messages WHERE room_id=? AND kind!='reaction' ORDER BY ts DESC, rowid DESC LIMIT 1",
        arrayOf(roomId)
    ).use { if (it.moveToFirst()) it.toMessage() else null }

    @Synchronized
    fun searchHistory(room: String, query: String, category: String, start: Long, end: Long): List<Message> = readableDatabase.rawQuery(
        """SELECT * FROM messages WHERE room_id=? AND redacted=0 AND kind NOT IN ('reaction','system','encrypted')
            AND ts>=? AND ts<? AND (instr(lower(body),lower(?))>0 OR instr(lower(sender_name),lower(?))>0)
            ORDER BY ts DESC, rowid DESC""", arrayOf(room, start.toString(), end.toString(), query, query)
    ).use { cursor ->
        buildList {
            while (size < 200 && cursor.moveToNext()) {
                val message = cursor.toMessage()
                val matches = when (category) {
                    "图片与视频" -> message.kind == "image" || message.kind == "video"
                    "文件" -> message.kind == "file"
                    "音乐与音频" -> message.kind == "audio"
                    "链接" -> message.body.contains("https://", true) || message.body.contains("http://", true)
                    "合并记录" -> message.bundle != null
                    "引用" -> message.relatesTo != null || message.fallback != null
                    else -> true
                }
                if (!matches) continue
                if (message.body.contains(query, true) || message.senderName.contains(query, true)) add(message)
            }
        }
    }

    @Synchronized
    fun pendingEncrypted(room: String? = null): List<Message> = readableDatabase.rawQuery(
        "SELECT messages.*,meta.value AS cipher FROM messages JOIN meta ON meta.key='cipher:'||event_id WHERE kind='encrypted' AND redacted=0" +
            if (room == null) "" else " AND room_id=?", room?.let { arrayOf(it) }
    ).use { cursor -> buildList {
        while (cursor.moveToNext()) add(cursor.toMessage().copy(body = cursor.getString(cursor.getColumnIndexOrThrow("cipher"))))
    } }

    @Synchronized
    fun historyCounts(): Map<String, Long> = readableDatabase.rawQuery(
        "SELECT room_id, COUNT(*) FROM messages WHERE status='sent' AND kind NOT IN ('reaction','system') GROUP BY room_id", null
    ).use { cursor -> buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1)) } }

    // Match listMessages ordering even when several events have the same timestamp.
    @Synchronized
    fun unreadStart(entry: GroupEntry, self: String): String? {
        val boundary = entry.readThrough?.let(::getMessage)?.takeIf { it.roomId == entry.roomId }
        val lower = if (boundary == null) "" else
            "AND (m.ts > b.ts OR (m.ts = b.ts AND m.rowid > b.rowid))"
        return readableDatabase.rawQuery(
            """SELECT m.event_id FROM messages m
               JOIN messages h ON h.event_id=? AND h.room_id=m.room_id
               LEFT JOIN messages b ON b.event_id=?
               WHERE m.room_id=? AND m.sender<>? AND m.redacted=0 AND m.kind NOT IN ('reaction','system')
               AND (m.ts < h.ts OR (m.ts = h.ts AND m.rowid <= h.rowid)) $lower
               ORDER BY m.ts DESC, m.rowid DESC LIMIT ?""",
            arrayOf(entry.head, boundary?.eventId.orEmpty(), entry.roomId, self, entry.count.toString())
        ).use { cursor ->
            if (cursor.count == entry.count && cursor.moveToLast()) cursor.getString(0) else null
        }
    }

    @Synchronized
    fun historyDepth(room: String, ts: Long): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM messages WHERE room_id=? AND ts>=?", arrayOf(room, ts.toString())
    ).use { it.moveToFirst(); it.getInt(0) }

    @Synchronized
    fun messageCount(): Long = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM messages WHERE kind NOT IN ('reaction','system')", null
    ).use { it.moveToFirst(); it.getLong(0) }

    @Synchronized
    fun listMessages(roomId: String, limit: Int = 300): List<Message> {
        val out = ArrayList<Message>()
        readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE room_id=? ORDER BY ts DESC, rowid DESC LIMIT ?",
            arrayOf(roomId, limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(c.toMessage())
            out.reverse()
        }
        return out
    }

    @Synchronized
    fun updateMessageContent(eventId: String, body: String, kind: String, edited: Boolean = true, html: String? = null) {
        writableDatabase.execSQL(
            "UPDATE messages SET body=?, kind=?, html=?, edited=? WHERE event_id=?",
            arrayOf(body, kind, html, if (edited) 1 else 0, eventId)
        )
    }

    @Synchronized
    fun redactMessage(eventId: String) {
        removeMeta("cipher:$eventId")
        removeMeta("duration:$eventId")
        writableDatabase.execSQL("UPDATE messages SET redacted=1, body='', bundle=NULL, html=NULL, mentions=NULL, media_url=NULL, filename=NULL WHERE event_id=?", arrayOf(eventId))
    }

    @Synchronized
    fun markMessageStatus(eventId: String, status: String) {
        writableDatabase.execSQL("UPDATE messages SET status=? WHERE event_id=?", arrayOf(status, eventId))
    }

    @Synchronized
    fun updateLocalMedia(eventId: String, mediaUrl: String) {
        writableDatabase.execSQL("UPDATE messages SET media_url=? WHERE event_id=?", arrayOf(mediaUrl, eventId))
    }

    /** 本地回声（~local:txn）→ 服务器真实 event_id。若同步已经先写入真实事件，则只清掉本地行。 */
    @Synchronized
    fun confirmLocalEcho(localId: String, realEventId: String) {
        val msg = getMessage(localId) ?: return
        val db = writableDatabase
        db.execSQL("DELETE FROM messages WHERE event_id=?", arrayOf(localId))
        val existing = getMessage(realEventId)
        if (existing != null) return
        db.insertWithOnConflict(
            "messages", null,
            messageValues(msg.copy(eventId = realEventId, status = "sent")),
            SQLiteDatabase.CONFLICT_REPLACE
        )
        val room = getRoom(msg.roomId)
        if (room != null && (room.lastEventId == null || room.lastEventId.startsWith("~local:") || room.lastTs <= msg.ts)) {
            db.execSQL("UPDATE rooms SET last_event_id=? WHERE room_id=?", arrayOf(realEventId, msg.roomId))
        }
    }

    @Synchronized
    fun deleteLocalEcho(txnId: String) {
        writableDatabase.execSQL("DELETE FROM messages WHERE txn_id=? AND event_id LIKE '~local:%'", arrayOf(txnId))
    }

    @Synchronized
    fun clearAll() {
        val db = writableDatabase
        db.execSQL("DELETE FROM messages")
        db.execSQL("DELETE FROM members")
        db.execSQL("DELETE FROM rooms")
        db.execSQL("DELETE FROM meta")
    }
}
