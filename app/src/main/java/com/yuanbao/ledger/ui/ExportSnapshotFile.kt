package com.yuanbao.ledger.ui

import android.content.Context
import android.system.Os
import java.io.File
import java.io.OutputStream
import java.util.UUID

/** A private staging file becomes visible to the picker only after it is closed. */
internal object ExportSnapshotFile {
    private const val TTL = 7L * 24 * 60 * 60 * 1000
    fun target(context: Context, directory: String, prefix: String, extension: String): File =
        File(File(context.cacheDir, directory), "$prefix${UUID.randomUUID()}.$extension")
    fun pending(file: File): File = File(file.path + ".part")

    inline fun create(file: File, validate: (File) -> Unit = {}, producer: (OutputStream) -> Unit): File {
        val directory = requireNotNull(file.parentFile)
        check(directory.isDirectory || directory.mkdirs()) { "无法创建导出目录" }
        directory.listFiles()?.filter { it.isFile && System.currentTimeMillis() - it.lastModified() > TTL }?.forEach { it.delete() }
        check(!file.exists()) { "导出快照已存在" }
        val partial = pending(file)
        var committed = false
        try {
            partial.outputStream().use { output ->
                producer(output)
                output.flush()
                output.fd.sync()
            }
            validate(partial)
            Os.rename(partial.path, file.path)
            committed = true
            return file
        } finally { if (!committed) discard(file) }
    }

    fun discard(file: File) { pending(file).delete(); file.delete() }

    /** Legacy generation paths are uncommitted; new paths identify the staging file. */
    fun recover(generating: File?): File? {
        if (generating == null) return null
        if (!generating.name.endsWith(".part")) { generating.delete(); return null }
        val complete = File(generating.path.removeSuffix(".part"))
        if (complete.isFile && complete.length() > 0) {
            generating.delete()
            return complete
        }
        discard(complete)
        return null
    }
}
