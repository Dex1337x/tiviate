package app.tiviate.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.SQLITE_DATA_TEXT
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import org.json.JSONArray
import org.json.JSONObject

/**
 * The PC's side of plain SQL (Android's is app/.../data/db/DbSql.kt): its own connection to the same database
 * file, and Room is told afterwards so its lists refresh.
 */
class DbSql(private val db: TiviateDatabase) {
    private fun <T> use(block: (SQLiteConnection) -> T): T {
        current.get()?.let { return block(it) }
        val c = BundledSQLiteDriver().open(DesktopDatabase.path)
        try {
            c.execSQL("PRAGMA busy_timeout = 10000")
            return block(c)
        } finally {
            c.close()
            db.invalidationTracker.refreshAsync()
        }
    }

    fun exec(statement: String, args: Array<out Any?> = emptyArray()) = use { c ->
        c.prepare(statement).use { s -> bindAll(s, args); while (s.step()) Unit }
    }

    fun rows(query: String, args: Array<out Any?> = emptyArray()): JSONArray = use { c ->
        c.prepare(query).use { s ->
            bindAll(s, args)
            val arr = JSONArray()
            while (s.step()) {
                val o = JSONObject()
                for (i in 0 until s.getColumnCount()) {
                    val name = s.getColumnName(i)
                    when (s.getColumnType(i)) {
                        SQLITE_DATA_NULL -> o.put(name, JSONObject.NULL)
                        SQLITE_DATA_INTEGER -> o.put(name, s.getLong(i))
                        SQLITE_DATA_FLOAT -> o.put(name, s.getDouble(i))
                        SQLITE_DATA_TEXT -> o.put(name, s.getText(i))
                        else -> Unit
                    }
                }
                arr.put(o)
            }
            arr
        }
    }

    fun columns(table: String): Set<String> = use { c ->
        c.prepare("PRAGMA table_info(`$table`)").use { s -> buildSet { while (s.step()) add(s.getText(1)) } }
    }

    fun insert(table: String, values: Map<String, Any?>) {
        val keys = values.keys.toList()
        exec(
            "INSERT OR REPLACE INTO `$table` (" + keys.joinToString { "`$it`" } + ") VALUES (" + keys.joinToString { "?" } + ")",
            keys.map { values[it] }.toTypedArray(),
        )
    }

    fun <T> transaction(block: () -> T): T = use { c ->
        current.set(c)
        try {
            c.execSQL("BEGIN IMMEDIATE")
            val r = runCatching { block() }
            if (r.isSuccess) c.execSQL("COMMIT") else c.execSQL("ROLLBACK")
            r.getOrThrow()
        } finally {
            current.remove()
        }
    }

    private companion object {
        val current = ThreadLocal<SQLiteConnection?>()
    }
}

fun TiviateDatabase.sql() = DbSql(this)
