package com.ebchat.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

// Room Database Entities

@Entity(tableName = "cached_users")
data class CachedUser(
    @PrimaryKey val uid: String,
    val name: String,
    val dob: String,
    val username: String,
    val fcmToken: String,
    val profileImageUrl: String,
    val isOnline: Boolean,
    val lastActive: Long,
    val blockedUsersJson: String, // JSON Array of UIDs
    val createdAt: Long,
    val friendsJson: String,
    val bio: String,
    val coverImageUrl: String,
    val followersJson: String,
    val followingJson: String,
    val role: String,
    val isPremium: Boolean,
    val premiumPlan: String,
    val premiumUntil: Long,
    val premiumApprovedAt: Long
) {
    fun toUser(): User {
        val blockedList = mutableListOf<String>()
        try {
            val array = JSONArray(blockedUsersJson)
            for (i in 0 until array.length()) {
                blockedList.add(array.getString(i))
            }
        } catch (e: Exception) {}
        val friendList = mutableListOf<String>()
        try {
            val array = JSONArray(friendsJson)
            for (i in 0 until array.length()) friendList.add(array.getString(i))
        } catch (_: Exception) {}
        fun parseIds(json: String) = try { JSONArray(json).let { array -> (0 until array.length()).map { array.getString(it) } } } catch (_: Exception) { emptyList() }
        return User(
            uid = uid,
            name = name,
            dob = dob,
            username = username,
            fcmToken = fcmToken,
            profileImageUrl = profileImageUrl,
            isOnline = isOnline,
            lastActive = lastActive,
            onlineUntil = lastActive,
            offlineSince = 0L,
            blockedUsers = blockedList,
            createdAt = createdAt,
            friends = friendList,
            bio = bio,
            coverImageUrl = coverImageUrl,
            followers = parseIds(followersJson),
            following = parseIds(followingJson),
            role = role,
            isPremium = isPremium,
            premiumPlan = premiumPlan,
            premiumUntil = premiumUntil,
            premiumApprovedAt = premiumApprovedAt
        )
    }

    companion object {
        fun fromUser(user: User): CachedUser {
            val jsonArray = JSONArray(user.blockedUsers)
            return CachedUser(
                user.uid, user.name, user.dob, user.username, user.fcmToken,
                user.profileImageUrl, user.isOnline, user.lastActive,
                jsonArray.toString(), user.createdAt, JSONArray(user.friends).toString(), user.bio, user.coverImageUrl,
                JSONArray(user.followers).toString(), JSONArray(user.following).toString(), user.role,
                user.isPremium, user.premiumPlan, user.premiumUntil, user.premiumApprovedAt
            )
        }
    }
}

/** Receipt flags only ever move forward (sent → delivered → seen). */
data class ReceiptRow(val messageId: String, val deliveredToRecipient: Boolean, val seenByRecipient: Boolean)

@Entity(tableName = "cached_messages")
data class CachedMessage(
    @PrimaryKey val messageId: String,
    val senderId: String,
    val senderName: String,
    val senderUsername: String,
    val text: String,
    val timestamp: Long,
    val edited: Boolean,
    val replyToId: String?,
    val replyToText: String?,
    val replyToSenderName: String?,
    val imageUrl: String?,
    val voiceUrl: String?,
    val voiceDurationSec: Int?,
    val remoteVoiceUrl: String?,
    val fileUrl: String?,
    val remoteFileUrl: String?,
    val fileName: String?,
    val fileMimeType: String?,
    val fileSize: Long?,
    val seenByRecipient: Boolean,
    val deliveredToRecipient: Boolean,
    val expiresAt: Long,
    val chatId: String // to query messages per conversation
) {
    fun toMessage(): Message {
        return Message(
            messageId = messageId, senderId = senderId, senderName = senderName,
            senderUsername = senderUsername, text = text, timestamp = timestamp,
            edited = edited, replyToId = replyToId, replyToText = replyToText,
            replyToSenderName = replyToSenderName, imageUrl = imageUrl,
            voiceUrl = voiceUrl, voiceDurationSec = voiceDurationSec,
            remoteVoiceUrl = remoteVoiceUrl, expiresAt = expiresAt,
            fileUrl = fileUrl, remoteFileUrl = remoteFileUrl, fileName = fileName,
            fileMimeType = fileMimeType, fileSize = fileSize,
            seenByRecipient = seenByRecipient, deliveredToRecipient = deliveredToRecipient
        )
    }

    companion object {
        fun fromMessage(msg: Message, chatId: String): CachedMessage {
            return CachedMessage(
                msg.messageId, msg.senderId, msg.senderName, msg.senderUsername,
                msg.text, msg.timestamp, msg.edited, msg.replyToId, msg.replyToText,
                msg.replyToSenderName, msg.imageUrl, msg.voiceUrl, msg.voiceDurationSec,
                msg.remoteVoiceUrl, msg.fileUrl, msg.remoteFileUrl, msg.fileName,
                msg.fileMimeType, msg.fileSize, msg.seenByRecipient, msg.deliveredToRecipient, msg.expiresAt, chatId
            )
        }
    }
}

@Entity(tableName = "cached_stories")
data class CachedStory(
    @PrimaryKey val id: String,
    val senderId: String,
    val senderName: String,
    val senderProfilePic: String,
    val imageUrl: String,
    val videoUrl: String,
    val text: String,
    val timestamp: Long,
    val reactionsJson: String, // Map<String, String> as JSON
    val commentsJson: String,  // List<StoryComment> as JSON
    val viewersJson: String,
    val viewCountsJson: String,
    val spotlightUntil: Long,
    /** Phase B (§5): story music, so a cached story still has its song after a restart. */
    val audioUrl: String = "",
    val audioTitle: String = "",
    val audioArtist: String = "",
    val audioProvider: String = "",
    /** Phase F (§8.4): Premium highlight — survives the 12-hour story expiry. */
    val highlighted: Boolean = false,
    /**
     * v7.2 — interactive stickers (Poll / Question / Countdown) as JSON, so a
     * cached story still shows its sticker offline. Pre-v17 rows get "[]" from
     * the migration default, i.e. a plain story with no sticker.
     */
    val stickersJson: String = "[]"
) {
    fun toStory(): Story {
        val reactionsMap = mutableMapOf<String, String>()
        try {
            val obj = JSONObject(reactionsJson)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                reactionsMap[k] = obj.getString(k)
            }
        } catch (e: Exception) {}

        val commentList = mutableListOf<StoryComment>()
        try {
            val array = JSONArray(commentsJson)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                commentList.add(
                    StoryComment(
                        commentId = item.optString("commentId"),
                        senderId = item.optString("senderId"),
                        senderName = item.optString("senderName"),
                        text = item.optString("text"),
                        timestamp = item.optLong("timestamp")
                    )
                )
            }
        } catch (e: Exception) {}

        val viewerList = mutableListOf<String>()
        try {
            val array = JSONArray(viewersJson)
            for (i in 0 until array.length()) viewerList.add(array.getString(i))
        } catch (_: Exception) {}

        val counts = mutableMapOf<String, Int>()
        runCatching { JSONObject(viewCountsJson).let { obj -> obj.keys().forEach { key -> counts[key] = obj.optInt(key, 0) } } }
        return Story(id = id, senderId = senderId, senderName = senderName, senderProfilePic = senderProfilePic, imageUrl = imageUrl, videoUrl = videoUrl, text = text, timestamp = timestamp, reactions = reactionsMap, comments = commentList, viewers = viewerList, viewCounts = counts, spotlightUntil = spotlightUntil, audioUrl = audioUrl, audioTitle = audioTitle, audioArtist = audioArtist, audioProvider = audioProvider, highlighted = highlighted, stickers = StorySticker.decodeList(stickersJson))
    }

    companion object {
        fun fromStory(story: Story): CachedStory {
            val reactionsObj = JSONObject()
            story.reactions.forEach { (k, v) -> reactionsObj.put(k, v) }

            val commentsArr = JSONArray()
            story.comments.forEach { c ->
                val o = JSONObject().apply {
                    put("commentId", c.commentId)
                    put("senderId", c.senderId)
                    put("senderName", c.senderName)
                    put("text", c.text)
                    put("timestamp", c.timestamp)
                }
                commentsArr.put(o)
            }

            return CachedStory(
                story.id, story.senderId, story.senderName, story.senderProfilePic,
                story.imageUrl, story.videoUrl, story.text, story.timestamp,
                reactionsObj.toString(), commentsArr.toString(), JSONArray(story.viewers).toString(),
                JSONObject(story.viewCounts).toString(), story.spotlightUntil,
                story.audioUrl, story.audioTitle, story.audioArtist, story.audioProvider,
                story.highlighted, StorySticker.encodeList(story.stickers)
            )
        }
    }
}

/**
 * v7.2 — one viewer's response to one story sticker, stored locally only.
 *
 * Poll votes and Question answers cannot live in the Firestore story document:
 * the rules (`firestore.rules`, `stories` match) only let a non-owner update
 * `views` / `viewers` / `reactions` / `comments`, so a vote written there would
 * be rejected. The composite key (storyId, stickerId, voterId) is the
 * one-vote / one-answer rule: re-voting or re-answering REPLACE-writes the same
 * row instead of adding a second vote. `optionIndex` is -1 for a Question
 * answer; `answerText` is empty for a Poll vote. Counts shown in the viewer are
 * counted from these real rows — nothing is ever invented.
 */
@Entity(
    tableName = "story_sticker_responses",
    primaryKeys = ["storyId", "stickerId", "voterId"]
)
data class CachedStickerResponse(
    val storyId: String,
    val stickerId: String,
    val voterId: String,
    val voterName: String,
    val optionIndex: Int,
    val answerText: String,
    val timestamp: Long
)

@Entity(tableName = "cached_posts")
data class CachedPost(
    @PrimaryKey val id: String,
    val senderId: String,
    val senderName: String,
    val senderProfilePic: String,
    val text: String,
    val imageUrl: String,
    val audioUrl: String,
    val videoUrl: String,
    val timestamp: Long,
    val reactionsJson: String, // Map<String, String> as JSON
    val commentsJson: String,  // List<PostComment> as JSON
    val viewsCount: Int,
    val isPrivate: Boolean,
    val title: String,
    val tagsJson: String,
    val taggedUserIdsJson: String,
    val feeling: String,
    val backgroundStyle: String,
    val textAnimation: String,
    val r2ObjectKeysJson: String,
    val isReel: Boolean,
    val expiresAt: Long,
    val imageUrlsJson: String,
    val mediaReactionsJson: String
) {
    fun toPost(): Post {
        val reactionsMap = mutableMapOf<String, String>()
        try {
            val obj = JSONObject(reactionsJson)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                reactionsMap[k] = obj.getString(k)
            }
        } catch (e: Exception) {}

        val commentList = mutableListOf<PostComment>()
        try {
            val array = JSONArray(commentsJson)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                commentList.add(
                    PostComment(
                        commentId = item.optString("commentId"), senderId = item.optString("senderId"),
                        senderName = item.optString("senderName"), text = item.optString("text"), timestamp = item.optLong("timestamp"),
                        reactions = item.optJSONObject("reactions")?.let { obj -> obj.keys().asSequence().associateWith { key -> obj.optString(key) } } ?: emptyMap(),
                        replyToId = item.optString("replyToId"), replyToName = item.optString("replyToName")
                    )
                )
            }
        } catch (e: Exception) {}

        val mediaReactionMap = mutableMapOf<String, Map<String, String>>()
        try {
            val root = JSONObject(mediaReactionsJson)
            root.keys().forEach { mediaKey ->
                val child = root.getJSONObject(mediaKey)
                mediaReactionMap[mediaKey] = child.keys().asSequence().associateWith { uid -> child.getString(uid) }
            }
        } catch (_: Exception) {}

        return Post(
            id, senderId, senderName, senderProfilePic, text, imageUrl, audioUrl, videoUrl,
            timestamp, reactionsMap, commentList, viewsCount, isPrivate,
            title,
            try { JSONArray(tagsJson).let { array -> (0 until array.length()).map { array.getString(it) } } } catch (_: Exception) { emptyList() },
            try { JSONArray(taggedUserIdsJson).let { array -> (0 until array.length()).map { array.getString(it) } } } catch (_: Exception) { emptyList() },
            feeling, backgroundStyle, textAnimation,
            try { JSONArray(r2ObjectKeysJson).let { array -> (0 until array.length()).map { array.getString(it) } } } catch (_: Exception) { emptyList() },
            isReel, expiresAt,
            try { JSONArray(imageUrlsJson).let { array -> (0 until array.length()).map { array.getString(it) } } } catch (_: Exception) { emptyList() },
            mediaReactionMap
        )
    }

    companion object {
        fun fromPost(post: Post): CachedPost {
            val reactionsObj = JSONObject()
            post.reactions.forEach { (k, v) -> reactionsObj.put(k, v) }

            val commentsArr = JSONArray()
            post.comments.forEach { c ->
                val o = JSONObject().apply {
                    put("commentId", c.commentId)
                    put("senderId", c.senderId)
                    put("senderName", c.senderName)
                    put("text", c.text)
                    put("timestamp", c.timestamp)
                    put("reactions", JSONObject(c.reactions))
                    put("replyToId", c.replyToId)
                    put("replyToName", c.replyToName)
                }
                commentsArr.put(o)
            }

            val mediaReactionsObj = JSONObject()
            post.mediaReactions.forEach { (mediaKey, reactions) ->
                val child = JSONObject(); reactions.forEach { (uid, emoji) -> child.put(uid, emoji) }; mediaReactionsObj.put(mediaKey, child)
            }
            return CachedPost(
                post.id, post.senderId, post.senderName, post.senderProfilePic,
                post.text, post.imageUrl, post.audioUrl, post.videoUrl, post.timestamp,
                reactionsObj.toString(), commentsArr.toString(), post.viewsCount, post.isPrivate,
                post.title, JSONArray(post.tags).toString(), JSONArray(post.taggedUserIds).toString(), post.feeling,
                post.backgroundStyle, post.textAnimation, JSONArray(post.r2ObjectKeys).toString(), post.isReel, post.expiresAt,
                JSONArray(post.imageUrls).toString(), mediaReactionsObj.toString()
            )
        }
    }
}

@Entity(tableName = "cached_groups")
data class CachedGroup(
    @PrimaryKey val id: String,
    val name: String,
    val profileUrl: String,
    val membersJson: String, // List<String> JSON Array
    val createdAt: Long,
    val lastMessage: String,
    val createdBy: String
) {
    fun toGroup(): Group {
        val membersList = mutableListOf<String>()
        try {
            val array = JSONArray(membersJson)
            for (i in 0 until array.length()) {
                membersList.add(array.getString(i))
            }
        } catch (e: Exception) {}
        return Group(id, name, profileUrl, membersList, createdAt, lastMessage, createdBy)
    }

    companion object {
        fun fromGroup(g: Group): CachedGroup {
            val arr = JSONArray(g.members)
            return CachedGroup(g.id, g.name, g.profileUrl, arr.toString(), g.createdAt, g.lastMessage, g.createdBy)
        }
    }
}

@Entity(tableName = "cached_group_messages")
data class CachedGroupMessage(
    @PrimaryKey val messageId: String,
    val groupId: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val timestamp: Long,
    val imageUrl: String?,
    val voiceUrl: String?,
    val voiceDurationSec: Int?,
    val replyToId: String?,
    val replyToText: String?,
    val replyToSenderName: String?,
    val expiresAt: Long
) {
    fun toGroupMessage(): GroupMessage {
        return GroupMessage(
            messageId, groupId, senderId, senderName, text, timestamp,
            imageUrl, voiceUrl, voiceDurationSec, replyToId, replyToText,
            replyToSenderName, expiresAt
        )
    }

    companion object {
        fun fromGroupMessage(gm: GroupMessage): CachedGroupMessage {
            return CachedGroupMessage(
                gm.messageId, gm.groupId, gm.senderId, gm.senderName,
                gm.text, gm.timestamp, gm.imageUrl, gm.voiceUrl, gm.voiceDurationSec,
                gm.replyToId, gm.replyToText, gm.replyToSenderName, gm.expiresAt
            )
        }
    }
}


@Entity(tableName = "activity_notifications")
data class CachedActivityNotification(
    @PrimaryKey val id: String,
    val ownerId: String,
    val actorId: String,
    val actorName: String,
    val actorImageUrl: String,
    val type: String,
    val targetId: String,
    val text: String,
    val timestamp: Long,
    val isRead: Boolean
) {
    fun toModel() = ActivityNotification(
        id, ownerId, actorId, actorName, actorImageUrl, type,
        targetId, text, timestamp, isRead
    )

    companion object {
        fun fromModel(item: ActivityNotification) = CachedActivityNotification(
            item.id, item.ownerId, item.actorId, item.actorName,
            item.actorImageUrl, item.type, item.targetId, item.text,
            item.timestamp, item.isRead
        )
    }
}

// Room DAO

@Dao
interface CacheDao {
    @Query("SELECT * FROM cached_users")
    fun getAllUsers(): Flow<List<CachedUser>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUser(user: CachedUser)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUsers(users: List<CachedUser>)

    @Query("DELETE FROM cached_users")
    suspend fun clearUsers()


    @Query("SELECT * FROM cached_messages WHERE chatId = :chatId ORDER BY timestamp ASC")
    fun getMessagesForChat(chatId: String): Flow<List<CachedMessage>>

    /** Conversation ids ordered by their most recent cached message (newest first). */
    @Query("SELECT chatId FROM cached_messages GROUP BY chatId ORDER BY MAX(timestamp) DESC")
    fun getConversationChatIds(): Flow<List<String>>

    @Query("SELECT * FROM cached_messages ORDER BY timestamp ASC")
    fun getAllMessages(): Flow<List<CachedMessage>>

    /** Global search across every cached conversation (text and file names), newest first. */
    @Query("SELECT * FROM cached_messages WHERE text LIKE '%' || :query || '%' OR fileName LIKE '%' || :query || '%' ORDER BY timestamp DESC LIMIT 200")
    suspend fun searchMessages(query: String): List<CachedMessage>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(msg: CachedMessage)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(msgs: List<CachedMessage>)

    @Query("SELECT messageId, deliveredToRecipient, seenByRecipient FROM cached_messages WHERE messageId IN (:ids) AND (deliveredToRecipient = 1 OR seenByRecipient = 1)")
    suspend fun getReceiptRows(ids: List<String>): List<ReceiptRow>

    @Query("UPDATE cached_messages SET deliveredToRecipient = 1 WHERE messageId = :messageId")
    suspend fun markMessageDelivered(messageId: String): Int

    @Query("UPDATE cached_messages SET seenByRecipient = 1, deliveredToRecipient = 1 WHERE messageId = :messageId")
    suspend fun markMessageSeen(messageId: String): Int

    @Query("UPDATE cached_messages SET remoteVoiceUrl = NULL WHERE messageId = :messageId")
    suspend fun clearRemoteVoiceUrl(messageId: String)

    @Query("UPDATE cached_messages SET remoteFileUrl = NULL WHERE messageId = :messageId")
    suspend fun clearRemoteFileUrl(messageId: String)


    @Query("SELECT * FROM cached_stories ORDER BY timestamp DESC")
    fun getAllStories(): Flow<List<CachedStory>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStory(story: CachedStory)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStories(stories: List<CachedStory>)

    @Query("DELETE FROM cached_stories WHERE id = :storyId")
    suspend fun deleteStory(storyId: String)

    // v7.2 — story sticker responses (local-only; see CachedStickerResponse).
    @Query("SELECT * FROM story_sticker_responses WHERE storyId = :storyId ORDER BY timestamp ASC")
    fun getStickerResponses(storyId: String): Flow<List<CachedStickerResponse>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStickerResponse(response: CachedStickerResponse)

    @Query("DELETE FROM story_sticker_responses WHERE storyId = :storyId")
    suspend fun deleteStickerResponses(storyId: String)


    @Query("SELECT * FROM cached_posts ORDER BY timestamp DESC")
    fun getAllPosts(): Flow<List<CachedPost>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPost(post: CachedPost)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPosts(posts: List<CachedPost>)

    @Query("DELETE FROM cached_posts WHERE id = :postId")
    suspend fun deletePost(postId: String)


    @Query("SELECT * FROM cached_groups ORDER BY createdAt DESC")
    fun getAllGroups(): Flow<List<CachedGroup>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGroup(group: CachedGroup)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGroups(groups: List<CachedGroup>)


    @Query("SELECT * FROM cached_group_messages WHERE groupId = :groupId ORDER BY timestamp ASC")
    fun getGroupMessages(groupId: String): Flow<List<CachedGroupMessage>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGroupMessage(msg: CachedGroupMessage)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGroupMessages(msgs: List<CachedGroupMessage>)

    @Query("SELECT * FROM activity_notifications WHERE ownerId = :ownerId ORDER BY timestamp DESC")
    fun getNotifications(ownerId: String): Flow<List<CachedActivityNotification>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotification(notification: CachedActivityNotification)

    @Query("UPDATE activity_notifications SET isRead = 1 WHERE id = :notificationId")
    suspend fun markNotificationRead(notificationId: String)

    @Query("UPDATE activity_notifications SET isRead = 1 WHERE ownerId = :ownerId")
    suspend fun markAllNotificationsRead(ownerId: String)
}

// Room Database Definition

@Database(
    entities = [
        CachedUser::class,
        CachedMessage::class,
        CachedStory::class,
        CachedPost::class,
        CachedGroup::class,
        CachedGroupMessage::class,
        CachedActivityNotification::class,
        CachedStickerResponse::class
    ],
        version = 17,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cacheDao(): CacheDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN deliveredToRecipient INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN backgroundStyle TEXT NOT NULL DEFAULT 'glass'")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN textAnimation TEXT NOT NULL DEFAULT 'none'")
            }
        }
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN remoteVoiceUrl TEXT")
            }
        }
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN r2ObjectKeysJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN isReel INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN expiresAt INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN imageUrlsJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE cached_posts ADD COLUMN mediaReactionsJson TEXT NOT NULL DEFAULT '{}'")
            }
        }
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_users ADD COLUMN followersJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE cached_users ADD COLUMN followingJson TEXT NOT NULL DEFAULT '[]'")
            }
        }
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_users ADD COLUMN role TEXT NOT NULL DEFAULT 'user'")
            }
        }
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN fileUrl TEXT")
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN remoteFileUrl TEXT")
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN fileName TEXT")
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN fileMimeType TEXT")
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN fileSize INTEGER")
            }
        }
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_users ADD COLUMN isPremium INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cached_users ADD COLUMN premiumPlan TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE cached_users ADD COLUMN premiumUntil INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cached_users ADD COLUMN premiumApprovedAt INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_stories ADD COLUMN viewCountsJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("ALTER TABLE cached_stories ADD COLUMN spotlightUntil INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_messages ADD COLUMN expiresAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE cached_group_messages ADD COLUMN expiresAt INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_group_messages ADD COLUMN replyToId TEXT")
                db.execSQL("ALTER TABLE cached_group_messages ADD COLUMN replyToText TEXT")
                db.execSQL("ALTER TABLE cached_group_messages ADD COLUMN replyToSenderName TEXT")
            }
        }
        // v7.2 — story stickers. The new `stickersJson` column defaults to "[]"
        // so every pre-v17 story/highlight keeps its rows and simply has no
        // sticker; the responses table is new and starts empty. Nothing is
        // dropped or rewritten.
        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_stories ADD COLUMN stickersJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `story_sticker_responses` (" +
                        "`storyId` TEXT NOT NULL, `stickerId` TEXT NOT NULL, `voterId` TEXT NOT NULL, " +
                        "`voterName` TEXT NOT NULL, `optionIndex` INTEGER NOT NULL, " +
                        "`answerText` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`storyId`, `stickerId`, `voterId`))"
                )
            }
        }
        // Phase F (§8.4): Premium story highlights survive in the offline cache.
        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_stories ADD COLUMN highlighted INTEGER NOT NULL DEFAULT 0")
            }
        }
        // Phase B (§5): story music survives in the offline cache.
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_stories ADD COLUMN audioUrl TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE cached_stories ADD COLUMN audioTitle TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE cached_stories ADD COLUMN audioArtist TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE cached_stories ADD COLUMN audioProvider TEXT NOT NULL DEFAULT ''")
            }
        }

        /** True when the on-disk cache could not be opened and the in-memory fallback is in use. */
        @Volatile var diskCacheFailed = false
            private set

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                // Phase A (§1.5): a corrupt/unreadable cache must never crash the launch.
                // Room opens lazily: force the first open here so the failure is caught by
                // this try/catch, then keep the app alive on a session-only in-memory cache.
                INSTANCE ?: runCatching {
                    Room.databaseBuilder(
                        context.applicationContext,
                        AppDatabase::class.java,
                        "firechat_offline_cache_db"
                    ).addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17)
                        .fallbackToDestructiveMigration()
                        .build()
                        .also { it.openHelper.writableDatabase }
                }.onFailure { e ->
                    android.util.Log.e("AppDatabase", "On-disk cache unavailable, using in-memory cache", e)
                    diskCacheFailed = true
                }.getOrElse { getInMemoryDatabase(context) }
                    .also { INSTANCE = it }
            }
        }

        /** Session-only cache: same schema, nothing persisted. Used when the disk DB fails. */
        fun getInMemoryDatabase(context: Context): AppDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, AppDatabase::class.java)
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17)
                .build()
    }
}
