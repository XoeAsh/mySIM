package top.isld.mysim

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.serialization.json.JsonElement

internal data class WalletState(
    val cards: List<Card>, val devices: DeviceBook, val library: Library = Library(),
    val damaged: List<JsonElement> = emptyList(),
)

/** 先验证旧 JSON，首次成功写入后才使用数据库。事务内卡片、设备、回收站一起提交。 */
internal class WalletStore(context: Context) : SQLiteOpenHelper(context, "wallet.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE metadata(k TEXT, part INTEGER, v BLOB NOT NULL, PRIMARY KEY(k,part))")
        db.execSQL("CREATE TABLE logos(id INTEGER PRIMARY KEY, data TEXT UNIQUE NOT NULL)")
        db.execSQL("CREATE TABLE profiles(id TEXT PRIMARY KEY, ordinal INTEGER, body BLOB NOT NULL, logo INTEGER)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = error("Unsupported wallet schema")

    fun load(): WalletState? {
        val db = readableDatabase
        val state = read(db) ?: return null
        val migrated = db.rawQuery("SELECT 1 FROM metadata WHERE k='handsets'", null).use { it.moveToFirst() }
        if (!migrated && state.damaged.isEmpty()) commit(state, emptyList())
        return state
    }

    private fun read(db: SQLiteDatabase): WalletState? {
        val chunks = mutableMapOf<String, java.io.ByteArrayOutputStream>()
        db.rawQuery("SELECT k,v FROM metadata ORDER BY k,part", null).use { rows ->
            while (rows.moveToNext()) chunks.getOrPut(rows.getString(0)) { java.io.ByteArrayOutputStream() }.write(rows.getBlob(1))
        }
        val meta = chunks.mapValues { it.value.toString("UTF-8") }
        if (meta.isEmpty()) return null
        val devices = decodeBook(JSON.parseToJsonElement(meta.getValue("devices")))
        val lib = JSON.decodeFromString(Library.serializer(), meta.getValue("library")).also { it.check() }
        val logos = db.rawQuery("SELECT id,data FROM logos", null).use { rows ->
            buildMap { while (rows.moveToNext()) put(rows.getLong(0), rows.getString(1)) }
        }
        val cards = db.rawQuery("SELECT id,body,logo FROM profiles ORDER BY ordinal", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val c = JSON.decodeFromString(Card.serializer(), rows.getBlob(1).decodeToString())
                    require(c.id == rows.getString(0))
                    val logo = if (rows.isNull(2)) "" else logos.getValue(rows.getLong(2))
                    add(devices.resolve(c.copy(logo = logo)).also(Backup::check))
                }
            }
        }
        val bad = JSON.decodeFromString<List<JsonElement>>(meta.getValue("damaged"))
        return WalletState(cards, devices, lib, bad)
    }

    fun commit(state: WalletState, previous: List<Card>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val initialized = db.rawQuery("SELECT 1 FROM metadata LIMIT 1", null).use { it.moveToFirst() }
            val before = if (initialized) previous.associateBy(Card::id) else emptyMap()
            val ids = state.cards.map { it.id }.toSet()
            for (key in before.keys - ids) db.delete("profiles", "id=?", arrayOf(key))
            val existing = db.rawQuery("SELECT id,data FROM logos", null).use { rows ->
                buildMap { while (rows.moveToNext()) put(rows.getString(1), rows.getLong(0)) }.toMutableMap()
            }
            state.cards.forEachIndexed { index, c ->
                if (c == before[c.id] && previous.getOrNull(index)?.id == c.id) return@forEachIndexed
                val ref = c.logo.takeIf { it.isNotEmpty() }?.let { logo ->
                    existing.getOrPut(logo) {
                        db.compileStatement("INSERT INTO logos(data) VALUES(?)").use {
                            it.bindString(1, logo)
                            it.executeInsert().also { id -> require(id > 0) }
                        }
                    }
                }
                val bytes = JSON.encodeToString(Card.serializer(), c.copy(logo = "")).toByteArray()
                // CursorWindow 在旧机上大小有限，拒绝写入无法重新打开的单条数据。
                require(bytes.size < 1024 * 1024)
                db.execSQL("INSERT OR REPLACE INTO profiles VALUES(?,?,?,?)", arrayOf(c.id, index, bytes, ref))
            }
            db.execSQL("DELETE FROM logos WHERE id NOT IN (SELECT logo FROM profiles WHERE logo IS NOT NULL)")
            fun put(k: String, v: String) {
                db.delete("metadata", "k=?", arrayOf(k))
                val data = v.toByteArray()
                val step = 256 * 1024
                for (offset in data.indices step step) {
                    db.execSQL("INSERT INTO metadata VALUES(?,?,?)", arrayOf(k, offset, data.copyOfRange(offset, minOf(offset + step, data.size))))
                }
            }
            put("handsets", "1")
            put("devices", JSON.encodeToString(DeviceBook.serializer(), state.devices))
            put("library", JSON.encodeToString(Library.serializer(), state.library))
            put("damaged", JSON.encodeToString(state.damaged))
            if (!initialized || previous.isEmpty()) check(read(db) == state)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
