package app.tiviate.data.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import java.io.File

/** The PC's database file, in Vivate's own folder (a fresh start: no older versions to migrate). */
object DesktopDatabase {
    lateinit var path: String
        private set

    fun create(folder: File): TiviateDatabase {
        folder.mkdirs()
        path = File(folder, "vivate.db").absolutePath
        return Room.databaseBuilder<TiviateDatabase>(
            name = path,
            factory = { Class.forName("app.tiviate.data.db.TiviateDatabase_Impl").getDeclaredConstructor().newInstance() as TiviateDatabase },
        )
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }
}
