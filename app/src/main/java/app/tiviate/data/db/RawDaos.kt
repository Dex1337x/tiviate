package app.tiviate.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.RawQuery
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery

/*
 * Vivate: the platform's own part of the database. Hand-built queries are a different type on Android
 * (SupportSQLiteQuery) and on the PC (RoomRawQuery), so their DAOs and [dbQuery] live beside each app and the
 * shared code only calls them.
 */

typealias DbQuery = SupportSQLiteQuery

fun dbQuery(sql: String, args: Array<out Any?> = emptyArray()): DbQuery = SimpleSQLiteQuery(sql, args)

@Dao
interface ChannelRawDao {
    @RawQuery(observedEntities = [ChannelEntity::class, FavoriteEntity::class, HistoryEntity::class, GroupPrefEntity::class, CustomGroupMemberEntity::class])
    fun pageRaw(query: SupportSQLiteQuery): PagingSource<Int, ChannelEntity>

    /**
     * For lists that only read the channel and group tables (All channels and the provider's groups in any
     * order but "most watched"): saving watch history or a favourite doesn't reload them.
     */
    @RawQuery(observedEntities = [ChannelEntity::class, GroupPrefEntity::class])
    fun pageChannelsRaw(query: SupportSQLiteQuery): PagingSource<Int, ChannelEntity>

    @RawQuery suspend fun idsRaw(query: SupportSQLiteQuery): List<Long>

    @RawQuery suspend fun listRaw(query: SupportSQLiteQuery): List<ChannelEntity>

    /** Sports, step 2 (built in SportsFinder: Room's compile-time check of its many LIKEs never finishes). */
    @RawQuery suspend fun programmesRaw(query: SupportSQLiteQuery): List<ProgrammeEntity>
}
