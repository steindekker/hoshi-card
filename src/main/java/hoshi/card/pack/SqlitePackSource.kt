package hoshi.card.pack

import android.database.sqlite.SQLiteDatabase
import hoshi.card.internal.CardJson
import java.io.File

/** Read-only SQLite view of a pack file (schema: [EnrichmentPackFormat]). */
class SqlitePackSource(file: File) : PackSource {
    private val db = SQLiteDatabase.openDatabase(
        file.absolutePath,
        null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
    )

    override val meta: PackMeta = run {
        val values = mutableMapOf<String, Any>()
        db.rawQuery("SELECT key, value FROM meta", null).use { cursor ->
            while (cursor.moveToNext()) {
                val key = cursor.getString(0)
                values[key] = if (key == "zdict") cursor.getBlob(1) else cursor.getString(1)
            }
        }
        PackMeta(
            format = (values["format"] as? String)?.toIntOrNull() ?: 0,
            version = values["version"] as? String ?: "",
            builtAt = values["built_at"] as? String ?: "",
            entries = (values["entries"] as? String)?.toIntOrNull() ?: 0,
            zdict = values["zdict"] as? ByteArray ?: ByteArray(0),
            defaults = (values["defaults"] as? String)?.let { CardJson.decodeFromString<Map<String, String>>(it) }.orEmpty(),
            fallbackKeys = (values["fallback_keys"] as? String)?.let { CardJson.decodeFromString<List<String>>(it) }.orEmpty().toSet(),
            keys = (values["keys"] as? String)?.let { CardJson.decodeFromString<List<String>>(it) }.orEmpty(),
        )
    }

    override fun row(term: String, reading: String): PackRow? =
        db.rawQuery(
            "SELECT reading, data FROM entries WHERE term = ? ORDER BY reading = ? DESC, rowid LIMIT 1",
            arrayOf(term, reading),
        ).use { cursor ->
            if (cursor.moveToFirst()) PackRow(cursor.getString(0), cursor.getBlob(1)) else null
        }

    override fun close() = db.close()
}
