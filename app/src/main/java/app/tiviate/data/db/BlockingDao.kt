package app.tiviate.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert

/** Vivate: the sync's blocking writes (Android allows them; the PC's DAOs must suspend), beside each app. */
@Dao
interface BlockingRoomDao {
    @Query(
        """SELECT id, stableKey, epgRef, logoFallback, name, hidden, customSort, addedAt, epgOverride, renamed, ownNumber
           FROM channel WHERE playlistId = :playlistId AND stableKey IN (:keys)""",
    )
    fun storedBlocking(playlistId: Long, keys: List<String>): List<StoredChannelRow>

    @Update fun updateAllBlocking(rows: List<ChannelEntity>)

    @Insert fun insertNewBlocking(rows: List<ChannelEntity>)

    /**
     * Writes one sync batch (≤ 900 rows, the SQLite variable limit). Channels already stored are
     * updated in place: they keep their id (stable list keys) and guide link until the guide relinks,
     * and the search index stays in step (REPLACE's implicit delete skips the FTS trigger).
     */
    @Transaction
    fun upsertBlocking(playlistId: Long, rows: List<ChannelEntity>) {
        val stored = storedBlocking(playlistId, rows.map { it.stableKey }).associateBy { it.stableKey }
        val (known, fresh) = rows.partition { it.stableKey in stored }
        updateAllBlocking(
            known.map { r ->
                stored.getValue(r.stableKey).let { s ->
                    r.copy(
                        id = s.id, epgRef = s.epgRef, logoFallback = s.logoFallback,
                        name = if (s.renamed) s.name else r.name, renamed = s.renamed,
                        hidden = s.hidden, customSort = s.customSort, addedAt = s.addedAt.takeIf { it > 0 } ?: r.addedAt,
                        epgOverride = s.epgOverride, number = s.ownNumber ?: r.number, ownNumber = s.ownNumber,
                    )
                }
            },
        )
        insertNewBlocking(fresh)
    }
    @Query("UPDATE channel SET epgRef = :epgRef, logoFallback = :logoFallback WHERE id = :id")
    fun setEpgBlocking(id: Long, epgRef: String?, logoFallback: String?)
    @Query("SELECT EXISTS(SELECT 1 FROM channel WHERE playlistId = :playlistId AND groupName IS NOT NULL)")
    fun hasGroupsBlocking(playlistId: Long): Boolean
    /** Blocking variant for the streaming XMLTV parser callbacks. */
    @Insert fun insertProgrammesBlocking(rows: List<ProgrammeEntity>)
    @Upsert fun upsertMoviesBlocking(rows: List<MovieEntity>)
    @Upsert fun upsertSeriesBlocking(rows: List<SeriesEntity>)

    @Query("DELETE FROM movie WHERE playlistId = :playlistId AND syncStamp != :keep") fun deleteStaleMoviesBlocking(playlistId: Long, keep: Long): Int
    @Query("DELETE FROM series WHERE playlistId = :playlistId AND syncStamp != :keep") fun deleteStaleSeriesBlocking(playlistId: Long, keep: Long): Int
}

typealias BlockingDao = BlockingRoomDao

fun TiviateDatabase.blocking(): BlockingDao = blockingRoom()

/** Several blocking writes in one transaction. */
fun <T> TiviateDatabase.blockingTransaction(block: () -> T): T = runInTransaction<T> { block() }
