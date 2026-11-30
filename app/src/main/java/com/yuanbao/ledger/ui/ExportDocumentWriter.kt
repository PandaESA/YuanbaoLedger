package com.yuanbao.ledger.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import org.json.JSONObject

internal enum class ExportWriteResult { WRITING, SUCCESS, FAILED, INCOMPLETE }
internal data class ExportWriteRecord(val destination: Uri, val result: ExportWriteResult)
internal class ExportDocumentWriteException(cause: Exception, val partialDocumentMayRemain: Boolean, val snapshotMayBeDiscarded: Boolean) : IOException("Unable to write newly created export document", cause)

/** Only for destinations returned by CreateDocument, which creates a new document. */
internal object ExportDocumentWriter {
    private const val TTL = 7L * 24 * 60 * 60 * 1000
    private fun recordFile(context: Context, source: File): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(source.canonicalPath.toByteArray(Charsets.UTF_8))
        val key = digest.joinToString("") { "%02x".format(java.util.Locale.ROOT, it.toInt() and 255) }
        return File(File(context.noBackupFilesDir, "export-writes"), "$key.json")
    }
    fun recovered(context: Context, source: File): ExportWriteRecord? {
        return try {
            val file = recordFile(context, source)
            if (!file.exists() && !File(file.path + ".bak").exists()) return null
            val json = JSONObject(AtomicFile(file).openRead().use { it.readBytes().toString(Charsets.UTF_8) })
            check(json.getInt("version") == 1)
            val uri = Uri.parse(json.getString("destination"))
            check(uri.scheme == "content")
            ExportWriteRecord(uri, ExportWriteResult.valueOf(json.getString("result")))
        } catch (error: Exception) {
            android.util.Log.w("ExportWrite", "Unable to recover export metadata", error)
            null
        }
    }
    private fun record(context: Context, source: File, uri: Uri, result: ExportWriteResult): Boolean {
        var atomic: AtomicFile? = null
        var stream: java.io.FileOutputStream? = null
        return try {
            val file = recordFile(context, source)
            val directory = file.parentFile!!
            check(directory.isDirectory || directory.mkdirs())
            if (result == ExportWriteResult.WRITING) directory.listFiles()?.filter { it.isFile && System.currentTimeMillis() - it.lastModified() > TTL }?.forEach { it.delete() }
            atomic = AtomicFile(file)
            stream = atomic.startWrite()
            stream.write(JSONObject().put("version", 1).put("destination", uri.toString()).put("result", result.name).toString().toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
            true
        } catch (error: Exception) {
            atomic?.failWrite(stream)
            android.util.Log.w("ExportWrite", "Unable to checkpoint export metadata", error)
            false
        }
    }
    /** Returns whether a durable outcome allows removing the cached snapshot. */
    fun writeNewDocument(context: Context, source: File, uri: Uri): Boolean {
        var opened = false
        try {
            require(uri.scheme == "content")
            check(record(context, source, uri, ExportWriteResult.WRITING)) { "Cannot checkpoint export before writing" }
            context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                opened = true
                source.inputStream().use { it.copyTo(output) }
            } ?: error("无法创建导出文件")
            return record(context, source, uri, ExportWriteResult.SUCCESS)
        } catch (error: Exception) {
            val incomplete = removeNewPartialDocument(context, uri, opened)
            val checkpointed = record(context, source, uri, if (incomplete) ExportWriteResult.INCOMPLETE else ExportWriteResult.FAILED)
            throw ExportDocumentWriteException(error, incomplete, checkpointed)
        }
    }
    fun abandonNewDocument(context: Context, source: File, uri: Uri): ExportWriteResult {
        val incomplete = removeNewPartialDocument(context, uri, true)
        val result = if (incomplete) ExportWriteResult.INCOMPLETE else ExportWriteResult.FAILED
        record(context, source, uri, result)
        return result
    }
    /** A non-document URI is never deleted. Provider refusal is surfaced to the user. */
    private fun removeNewPartialDocument(context: Context, uri: Uri, opened: Boolean): Boolean {
        return try {
            if (!DocumentsContract.isDocumentUri(context, uri)) return opened
            val flags = context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use {
                if (it.moveToFirst()) it.getInt(0) else 0
            } ?: 0
            if (flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE == 0) return true
            !DocumentsContract.deleteDocument(context.contentResolver, uri)
        } catch (_: FileNotFoundException) {
            false // The newly created target has already gone away.
        } catch (error: Exception) {
            android.util.Log.w("ExportWrite", "Unable to remove incomplete export", error)
            true
        }
    }
}
