package app.tiviate.data.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject

/**
 * Vivate: plain SQL on the database (backups, profiles, the search index), the same calls on Android and the PC.
 * This is Android's side, on the support database Room keeps.
 */
class DbSql(private val db: TiviateDatabase) {
    private val sql get() = db.openHelper.writableDatabase

    fun exec(statement: String, args: Array<out Any?> = emptyArray()) {
        if (args.isEmpty()) sql.execSQL(statement) else sql.execSQL(statement, args)
    }

    /** Every row of [query] as JSON objects (column name to value; no blobs). */
    fun rows(query: String, args: Array<out Any?> = emptyArray()): JSONArray = sql.query(query, args).use { c ->
        val arr = JSONArray()
        while (c.moveToNext()) {
            val o = JSONObject()
            for (i in 0 until c.columnCount) {
                val name = c.getColumnName(i)
                when (c.getType(i)) {
                    Cursor.FIELD_TYPE_NULL -> o.put(name, JSONObject.NULL)
                    Cursor.FIELD_TYPE_INTEGER -> o.put(name, c.getLong(i))
                    Cursor.FIELD_TYPE_FLOAT -> o.put(name, c.getDouble(i))
                    Cursor.FIELD_TYPE_STRING -> o.put(name, c.getString(i))
                    else -> Unit
                }
            }
            arr.put(o)
        }
        arr
    }

    fun columns(table: String): Set<String> =
        sql.query("PRAGMA table_info(`$table`)").use { c -> buildSet { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) } }

    /** Inserts (or replaces) one row; values are null, Long, Double or String. */
    fun insert(table: String, values: Map<String, Any?>) {
        val cv = ContentValues()
        for ((k, v) in values) when (v) {
            null -> cv.putNull(k)
            is Long -> cv.put(k, v)
            is Int -> cv.put(k, v.toLong())
            is Double -> cv.put(k, v)
            is Boolean -> cv.put(k, if (v) 1L else 0L)
            else -> cv.put(k, v.toString())
        }
        sql.insert(table, SQLiteDatabase.CONFLICT_REPLACE, cv)
    }

    /** [block] in one transaction: all of it is written, or none. */
    fun <T> transaction(block: () -> T): T {
        val s = sql
        s.beginTransaction()
        try {
            val r = block()
            s.setTransactionSuccessful()
            return r
        } finally {
            s.endTransaction()
        }
    }
}

fun TiviateDatabase.sql() = DbSql(this)
