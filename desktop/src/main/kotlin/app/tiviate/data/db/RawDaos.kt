package app.tiviate.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.RawQuery
import androidx.room.RoomRawQuery
import androidx.sqlite.SQLiteStatement

/* The PC's side of the hand-built queries (Android's is app/.../data/db/RawDaos.kt). */

typealias DbQuery = RoomRawQuery

fun dbQuery(sql: String, args: Array<out Any?> = emptyArray()): DbQuery = RoomRawQuery(sql) { s -> bindAll(s, args) }

internal fun bindAll(s: SQLiteStatement, args: Array<out Any?>) {
    args.forEachIndexed { i, v ->
        val at = i + 1
        when (v) {
            null -> s.bindNull(at)
            is Long -> s.bindLong(at, v)
            is Int -> s.bindLong(at, v.toLong())
            is Short -> s.bindLong(at, v.toLong())
            is Boolean -> s.bindLong(at, if (v) 1L else 0L)
            is Double -> s.bindDouble(at, v)
            is Float -> s.bindDouble(at, v.toDouble())
            is ByteArray -> s.bindBlob(at, v)
            else -> s.bindText(at, v.toString())
        }
    }
}

@Dao
interface ChannelRawDao {
    @RawQuery(observedEntities = [ChannelEntity::class, FavoriteEntity::class, HistoryEntity::class, GroupPrefEntity::class, CustomGroupMemberEntity::class])
    fun pageRaw(query: RoomRawQuery): PagingSource<Int, ChannelEntity>

    @RawQuery(observedEntities = [ChannelEntity::class, GroupPrefEntity::class])
    fun pageChannelsRaw(query: RoomRawQuery): PagingSource<Int, ChannelEntity>

    @RawQuery suspend fun idsRaw(query: RoomRawQuery): List<Long>

    @RawQuery suspend fun listRaw(query: RoomRawQuery): List<ChannelEntity>

    @RawQuery suspend fun programmesRaw(query: RoomRawQuery): List<ProgrammeEntity>
}
