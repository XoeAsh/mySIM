package top.isld.mysim

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Preview 专用。su 只负责读，副本由应用创建，SQLite 永远不打开系统原件。 */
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

    private const val CACHE = "mysim-telephony"
    private const val LIMIT = 64L * 1024 * 1024

    // 进程被强制结束时 finally 可能不执行，下次启动先清掉残留。
    @Synchronized
    fun clear(context: Context) {
        val dir = File(context.cacheDir, CACHE)
        if (dir.exists() && !dir.deleteRecursively()) throw Failure("临时副本清理失败，请清除应用缓存")
    }

    @Synchronized
    fun read(context: Context): List<SimDetails> {
        check(BuildConfig.BUILD_TYPE == "preview")
        clear(context)
        val dir = File(context.cacheDir, CACHE)
        if (!dir.mkdir()) throw Failure("无法创建私有缓存目录")
        try {
            val script = context.assets.open("read-telephony.sh").bufferedReader().use { it.readText() }
            val transfer = File(dir, "transfer")
            // Android 可给应用单独的挂载命名空间。UID 为 0 时也可能看不到电话提供程序。
            // 只有普通 su 找不到文件时，才用 KernelSU / Magisk 的全局挂载选项重试。
            val code = copyDatabase(listOf("su", "-c", script), transfer)
            val result = if (code == 41) copyDatabase(listOf("su", "-M", "-c", script), transfer) else code
            when (result) {
                0 -> Unit
                42 -> throw Failure("数据库过大或复制失败，请检查 Root 权限")
                43 -> throw Failure("读卡时系统正在更新数据库，请稍后重试")
                else -> if (code == 41) throw Failure("没有找到可读取的系统电话数据库")
                    else throw Failure("未取得 Root 权限，已切回普通读卡", denied = true)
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
            throw Failure("无法启动 su，已切回普通读卡", denied = true)
        }
        try {
            process.outputStream.close()
            if (!process.waitFor(45, TimeUnit.SECONDS)) throw Failure("Root 授权或读取超时，请重试")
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
            if (fields.isEmpty()) throw Failure("未找到支持的 SIM 资料字段")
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
