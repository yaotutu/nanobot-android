package com.nanobot.android.core.persistence

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import com.nanobot.android.core.model.OutboundMedia
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 附件恢复所需的显示信息与完整发送载荷；恢复发送不再依赖可能已经失效的外部 Uri 权限。 */
@Serializable
data class ComposerDraftAttachment(
    val uri: String,
    val name: String,
    val mimeType: String,
    val bytes: Long,
    val outbound: OutboundMedia,
)

/**
 * 单个 Composer 草稿的完整可编辑内容。
 *
 * 草稿与已入队内容共用载荷格式，但投递状态只由消息队列保存。
 */
@Serializable
data class DirectDraftDelivery(val sessionKey: String, val turnId: String)

@Serializable
data class ComposerDraftPayload(
    val text: String,
    val cursorPosition: Int,
    val quotedContext: String? = null,
    val attachments: List<ComposerDraftAttachment> = emptyList(),
    val sessionKey: String? = null,
    val chatId: String? = null,
    val directDelivery: DirectDraftDelivery? = null,
)

data class ComposerDraftRecord(
    val scopeKey: String,
    val revision: Long,
    val payload: ComposerDraftPayload,
)

/** 用长度标记隔离认证主体，旧版本的无归属键不会落入任何登录范围。 */
fun composerProfileKey(profileId: String, scopeKey: String): String {
    require(profileId.isNotBlank())
    return "profile:${profileId.length}:$profileId:$scopeKey"
}

/** 每个会话作用域最多一条草稿；revision 用来阻止较慢的旧保存覆盖较新的输入。 */
interface ComposerDraftStore {
    suspend fun load(scopeKey: String): ComposerDraftRecord?
    suspend fun save(scopeKey: String, revision: Long, payload: ComposerDraftPayload)
    suspend fun delete(scopeKey: String, expectedRevision: Long? = null): Boolean
    /** 只删除离开的认证主体的正文、附件和队列，不影响此时已经激活的新身份。 */
    suspend fun deleteProfile(profileId: String)
}

@Entity(tableName = "composer_drafts")
data class ComposerDraftEntity(
    @PrimaryKey val scopeKey: String,
    val revision: Long,
    val payloadJson: String,
)

@Dao
abstract class ComposerDraftDao {
    // 删除哨兵保留键但不包含正文，避免晚到的草稿保存或队列更新复活已删除会话。
    @Query("SELECT revision FROM composer_drafts WHERE scopeKey = :scopeKey AND revision < 9223372036854775807")
    protected abstract suspend fun loadRevision(scopeKey: String): Long?

    @Query("SELECT substr(payloadJson, :offset, :size) FROM composer_drafts WHERE scopeKey = :scopeKey")
    protected abstract suspend fun loadPayloadChunk(scopeKey: String, offset: Int, size: Int): String

    /** 附件和队列可能超过 Android CursorWindow；同一事务分段读，保持 revision 和正文一致。 */
    @Transaction
    open suspend fun load(scopeKey: String): ComposerDraftEntity? {
        val revision = loadRevision(scopeKey) ?: return null
        val chunkSize = 128 * 1024
        val payload = StringBuilder()
        var offset = 1
        while (true) {
            val chunk = loadPayloadChunk(scopeKey, offset, chunkSize)
            payload.append(chunk)
            // SQLite substr 按 Unicode 码点计数，不能使用 UTF-16 的 Kotlin String.length 判断尾段。
            if (chunk.codePointCount(0, chunk.length) < chunkSize) break
            offset += chunkSize
        }
        return ComposerDraftEntity(scopeKey, revision, payload.toString())
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertIgnoringConflict(entity: ComposerDraftEntity): Long

    @Query(
        """
        UPDATE composer_drafts
        SET revision = :revision, payloadJson = :payloadJson
        WHERE scopeKey = :scopeKey AND revision <= :revision
        """
    )
    protected abstract suspend fun updateIfNotNewer(
        scopeKey: String,
        revision: Long,
        payloadJson: String,
    ): Int

    /** 新旧保存可能因 debounce 交错；插入后再按 revision 条件更新，旧协程永远不能回滚新草稿。 */
    @Transaction
    open suspend fun save(entity: ComposerDraftEntity) {
        insertIgnoringConflict(entity)
        updateIfNotNewer(entity.scopeKey, entity.revision, entity.payloadJson)
    }

    /** 同一事务移交草稿；杀进程不能留下草稿和队列两份可发送副本。 */
    @Transaction
    open suspend fun handOffDraft(entity: ComposerDraftEntity, draftKey: String, revision: Long) {
        check(delete(draftKey, revision) == 1) { "draft_changed" }
        save(entity)
        // 删除已占据目标队列键时，回滚整个移交，不消费草稿。
        check(loadRevision(entity.scopeKey) == entity.revision) { "queue_changed" }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun replaceDeletedScopes(entities: List<ComposerDraftEntity>)

    /** 在一次事务中抹掉会话正文并占据对应键，保留其他身份及新主题的草稿。 */
    @Transaction
    open suspend fun retireSession(profileId: String, sessionKey: String, chatId: String?) {
        val scopes = listOfNotNull(
            "queue:$sessionKey",
            chatId?.let { "session:$sessionKey:$it" },
        )
        replaceDeletedScopes(scopes.map {
            ComposerDraftEntity(composerProfileKey(profileId, it), Long.MAX_VALUE, "")
        })
    }

    @Query("DELETE FROM composer_drafts WHERE scopeKey = :scopeKey AND revision < 9223372036854775807")
    abstract suspend fun delete(scopeKey: String): Int

    @Query("DELETE FROM composer_drafts WHERE scopeKey = :scopeKey AND revision = :expectedRevision")
    abstract suspend fun delete(scopeKey: String, expectedRevision: Long): Int

    @Query("DELETE FROM composer_drafts WHERE substr(scopeKey, 1, length(:prefix)) = :prefix")
    abstract suspend fun deleteProfile(prefix: String)
}

@Database(entities = [ComposerDraftEntity::class], version = 1, exportSchema = false)
abstract class NanobotDatabase : RoomDatabase() {
    abstract fun composerDraftDao(): ComposerDraftDao
}

@Singleton
internal class RoomComposerDraftStore(
    private val dao: ComposerDraftDao,
    private val json: Json,
) : ComposerDraftStore {
    override suspend fun load(scopeKey: String): ComposerDraftRecord? {
        val entity = dao.load(scopeKey) ?: return null
        return runCatching {
                ComposerDraftRecord(
                    scopeKey = entity.scopeKey,
                    revision = entity.revision,
                    payload =
                        json.decodeFromString(
                            ComposerDraftPayload.serializer(),
                            entity.payloadJson,
                        ),
                )
            }
            .getOrElse {
                // 损坏记录必须按读取到的 revision 条件删除，而不能只返回 null。否则新 ViewModel
                // 会从较小 revision 重新计数，后续保存会持续被这条无法解码的高 revision 记录拒绝，
                // 用户看似可以输入，但进程重启后永远无法恢复新草稿。条件删除还能避免误删并发写入的新值。
                dao.delete(scopeKey, entity.revision)
                null
            }
    }

    override suspend fun save(
        scopeKey: String,
        revision: Long,
        payload: ComposerDraftPayload,
    ) {
        dao.save(
            ComposerDraftEntity(
                scopeKey = scopeKey,
                revision = revision,
                payloadJson = json.encodeToString(ComposerDraftPayload.serializer(), payload),
            )
        )
    }

    override suspend fun delete(scopeKey: String, expectedRevision: Long?): Boolean =
        if (expectedRevision == null) {
            dao.delete(scopeKey) > 0
        } else {
            dao.delete(scopeKey, expectedRevision) > 0
        }

    override suspend fun deleteProfile(profileId: String) {
        dao.deleteProfile(composerProfileKey(profileId, ""))
    }
}

@Module
@InstallIn(SingletonComponent::class)
object ComposerDraftPersistenceModule {
    @Provides
    @Singleton
    internal fun provideNanobotDatabase(
        @ApplicationContext context: Context,
    ): NanobotDatabase =
        Room.databaseBuilder(
                context,
                NanobotDatabase::class.java,
                "nanobot-composer-drafts.db",
            )
            .build()

    @Provides
    fun provideComposerDraftDao(database: NanobotDatabase): ComposerDraftDao =
        database.composerDraftDao()

    @Provides
    @Singleton
    fun provideComposerDraftStore(
        dao: ComposerDraftDao,
        json: Json,
    ): ComposerDraftStore = RoomComposerDraftStore(dao, json)
}
