package app.tiviate.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase

/** Vivate: Android's database file, with its migrations from older versions. */
fun createDatabase(context: Context): TiviateDatabase =
    Room.databaseBuilder(context, TiviateDatabase::class.java, "tiviate.db")
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        .addMigrations(*Migrations.ALL)
        // Only a downgrade (older app over newer data) may start fresh; upgrades always migrate.
        .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
        .build()
