package app.tiviate.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        PlaylistEntity::class, ChannelEntity::class, ChannelFts::class, FavoriteEntity::class,
        HistoryEntity::class, EpgSourceEntity::class, EpgChannelEntity::class, ProgrammeEntity::class,
        GroupPrefEntity::class, CustomGroupEntity::class, CustomGroupMemberEntity::class,
        MovieEntity::class, SeriesEntity::class, WatchProgressEntity::class, RecordingEntity::class,
        VodMarkEntity::class, TitlePrefEntity::class, MetaCacheEntity::class, ProfileEntity::class, KidsGroupEntity::class,
    ],
    version = 10,
    exportSchema = true,
)
abstract class TiviateDatabase : RoomDatabase() {
    abstract fun playlists(): PlaylistDao
    abstract fun channels(): ChannelDao
    abstract fun favorites(): FavoriteDao
    abstract fun history(): HistoryDao
    abstract fun epg(): EpgDao
    abstract fun organise(): OrganiseDao
    abstract fun vod(): VodDao
    abstract fun recordings(): RecordingDao
    abstract fun profiles(): ProfileDao
    /** Vivate: hand-built queries (their type differs between Android and the PC). */
    abstract fun raw(): ChannelRawDao
    /** The sync's blocking writes: use [blocking] (blocking on every platform). */
    abstract fun blockingRoom(): BlockingRoomDao
}
