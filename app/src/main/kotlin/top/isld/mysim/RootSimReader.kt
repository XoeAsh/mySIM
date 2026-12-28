package top.isld.mysim

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** su 只负责读，副本由应用创建，SQLite 永远不打开系统原件。 */
internal object RootSimReader {
    class Failure(val reason: String, val denied: Boolean = false) : Exception(reason)

    fun hasRoot(): Boolean = runCatching {
        val p = ProcessBuilder("su", "-c", "id -u").redirectError(File("/dev/null")).start()
        try {
            p.outputStream.close()
            p.waitFor(45, TimeUnit.SECONDS) && p.exitValue() == 0 &&
                p.inputStream.bufferedReader().use { it.readText().trim() == "0" }
        } finally {
            p.inputStream.close()
            if (p.isAlive) p.destroyForcibly()
        }
    }.getOrDefault(false)

    // 手机上的属性有两种编号方式。各来源不一致时保留空值，避免把另一卡槽的 IMEI 填入。
    fun imeis(slots: List<Int>): Map<Int, String> = runCatching {
        require(slots.all { it in 0..7 })
        val script = """
            for s in ${slots.joinToString(" ")}; do
                n=$((${'$'}s + 1))
                for key in ro.ril.miui.imei${'$'}s persist.radio.imei${'$'}n persist.vendor.radio.imei${'$'}n ro.ril.oem.imei${'$'}n ro.vendor.oem.imei${'$'}n; do
                    value=$(getprop "${'$'}key")
                    [ -z "${'$'}value" ] || echo "${'$'}s ${'$'}value"
                done
                cmd phone get-imei -s "${'$'}s" 2>/dev/null | while read -r line; do echo "${'$'}s ${'$'}{line##* }"; done
            done
        """.trimIndent()
        val p = ProcessBuilder("su", "-c", script).redirectError(File("/dev/null")).start()
        try {
            p.outputStream.close()
            if (!p.waitFor(6, TimeUnit.SECONDS)) return emptyMap()
            parseImeis(p.inputStream.bufferedReader().readLines(), slots)
        } finally {
            if (p.isAlive) p.destroyForcibly()
            p.inputStream.close()
        }
    }.getOrDefault(emptyMap())

    internal fun parseImeis(lines: List<String>, slots: List<Int>) = buildMap {
        for (slot in slots) {
            val values = lines.filter { it.startsWith("$slot ") }.map { it.substringAfter(' ').trim() }
                .filter(::validImei).distinct()
            values.singleOrNull()?.let { put(slot, it) }
        }
    }

    private const val CACHE = "mysim-telephony"
    private const val LIMIT = 64L * 1024 * 1024

    // 进程被强制结束时 finally 可能不执行，下次启动先清掉残留。
    @Synchronized
    fun clear(context: Context) {
        val dir = File(context.cacheDir, CACHE)
        if (dir.exists() && !dir.deleteRecursively()) throw Failure(tr("临时副本清理失败，请清除应用缓存"))
    }

    @Synchronized
    fun read(context: Context): List<SimDetails> {
        clear(context)
        val dir = File(context.cacheDir, CACHE)
        if (!dir.mkdir()) throw Failure(tr("无法创建私有缓存目录"))
        try {
            val script = context.assets.open("read-telephony.sh").bufferedReader().use { it.readText() }
            val transfer = File(dir, "transfer")
            // Android 可给应用单独的挂载命名空间。UID 为 0 时也可能看不到电话提供程序。
            // 只有普通 su 找不到文件时，才用 KernelSU / Magisk 的全局挂载选项重试。
            val code = copyDatabase(listOf("su", "-c", script), transfer)
            val result = if (code == 41) copyDatabase(listOf("su", "-M", "-c", script), transfer) else code
            when (result) {
                0 -> Unit
                42 -> throw Failure(tr("数据库过大或复制失败，请检查 Root 权限"))
                43 -> throw Failure(tr("读卡时系统正在更新数据库，请稍后重试"))
                else -> if (code == 41) throw Failure(tr("没有找到可读取的系统电话数据库"))
                    else throw Failure(tr("未取得 Root 权限，已切回普通读卡"), denied = true)
            }
            transfer.inputStream().buffered().use { unpack(it, dir) }
            transfer.delete()
            return query(File(dir, "telephony.db"))
        } finally {
            clear(context)
        }
    }

    private fun copyDatabase(command: List<String>, transfer: File): Int {
        val process = try {
            ProcessBuilder(command).redirectOutput(transfer).redirectError(File("/dev/null")).start()
        } catch (_: java.io.IOException) {
            throw Failure(tr("无法启动 su，已切回普通读卡"), denied = true)
        }
        try {
            process.outputStream.close()
            if (!process.waitFor(45, TimeUnit.SECONDS)) throw Failure(tr("Root 授权或读取超时，请重试"))
            return process.exitValue()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    internal fun unpack(input: InputStream, dir: File) {
        val buffer = ByteArray(32768)
        for (suffix in listOf("", "-wal", "-journal")) {
            var size = 0L
            var digits = 0
            while (true) {
                val c = input.read()
                if (c == 10 && digits > 0) break
                require(c in 48..57 && ++digits <= 8)
                size = size * 10 + c - 48
            }
            require(size <= LIMIT && (suffix.isNotEmpty() || size >= 100))
            if (size == 0L) continue
            File(dir, "telephony.db$suffix").outputStream().use { output ->
                while (size > 0) {
                    val n = input.read(buffer, 0, minOf(size.toInt(), buffer.size))
                    require(n > 0)
                    output.write(buffer, 0, n)
                    size -= n
                }
            }
        }
        require(input.read() == -1)
    }

    private fun query(file: File): List<SimDetails> {
        val flags = SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        return SQLiteDatabase.openDatabase(file.path, null, flags).use { db ->
            val columns = db.rawQuery("PRAGMA table_info(siminfo)", null).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(1).lowercase()) }
            }
            val fields = SimInfoRows.columns.filter { it in columns }
            if (fields.isEmpty()) throw Failure(tr("未找到支持的 SIM 资料字段"))
            val rows = mutableListOf<SimDetails>()
            db.query("siminfo", fields.toTypedArray(), null, null, null, null, null).use { cursor ->
                while (cursor.moveToNext()) {
                    val values = buildMap {
                        fields.forEachIndexed { i, key -> if (!cursor.isNull(i)) put(key, cursor.getString(i)) }
                    }
                    rows.add(SimInfoRows.parse(values))
                }
            }
            return rows.sortedBy { if (it.enabled) it.slot else Int.MAX_VALUE }
        }
    }
}
