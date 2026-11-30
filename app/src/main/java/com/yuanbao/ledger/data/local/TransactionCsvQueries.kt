package com.yuanbao.ledger.data.local

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.sqlite.db.SimpleSQLiteQuery
import com.yuanbao.ledger.domain.TransactionCsvWriter
import java.io.Writer

internal const val CSV_PAGE_SIZE = 512
private const val SELECT = "SELECT t.occurredAt AS day, t.createdAt AS created, t.id AS bill, " +
    "t.type, c.name, t.amountInFen, t.note FROM transactions t " +
    "JOIN categories c ON c.id = t.categoryId WHERE t.ledgerId = ?"
private const val ORDER_AND_LIMIT = " ORDER BY day DESC, created DESC, bill ASC LIMIT $CSV_PAGE_SIZE"
internal const val FIRST_CSV_PAGE = SELECT + ORDER_AND_LIMIT
// Give the index a separate range for each key. A single OR can rescan a dense day on every page.
internal const val NEXT_CSV_PAGE =
    SELECT + " AND t.occurredAt = ? AND t.createdAt = ? AND t.id > ?" +
        " UNION ALL " + SELECT + " AND t.occurredAt = ? AND t.createdAt < ?" +
        " UNION ALL " + SELECT + " AND t.occurredAt < ?" + ORDER_AND_LIMIT

private data class PageKey(val day: String, val createdAt: Long, val id: Long)

internal fun AppDatabase.writeTransactionCsvSnapshot(
    ledgerId: Long, currencyCode: String, output: Writer, checkActive: () -> Unit
) {
    checkActive()
    val roomConnection = openHelper.writableDatabase
    val csv = TransactionCsvWriter(output, currencyCode)

    // SQLite transactions are thread-affine. Read and encode synchronously on this worker.
    if (Build.VERSION.SDK_INT >= 35 && roomConnection.isWriteAheadLoggingEnabled) {
        val flags = SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
        SQLiteDatabase.openDatabase(checkNotNull(roomConnection.path), null, flags).use { reader ->
            reader.beginTransactionReadOnly()
            try {
                writePages(ledgerId, csv, checkActive) { sql, args ->
                    reader.rawQuery(sql, args.map(Any::toString).toTypedArray())
                }
                reader.setTransactionSuccessful()
            } finally {
                reader.endTransaction()
            }
        }
    } else {
        // Older Android versions reserve the writer until the last page has been read.
        roomConnection.beginTransactionNonExclusive()
        try {
            writePages(ledgerId, csv, checkActive) { sql, args ->
                roomConnection.query(SimpleSQLiteQuery(sql, args))
            }
            roomConnection.setTransactionSuccessful()
        } finally {
            roomConnection.endTransaction()
        }
    }
}

private fun writePages(
    ledgerId: Long,
    csv: TransactionCsvWriter,
    checkActive: () -> Unit,
    query: (String, Array<out Any>) -> Cursor
) {
    var last: PageKey? = null
    do {
        checkActive()
        val key = last
        val page = if (key == null) query(FIRST_CSV_PAGE, arrayOf(ledgerId))
        else query(NEXT_CSV_PAGE, arrayOf(ledgerId, key.day, key.createdAt, key.id,
            ledgerId, key.day, key.createdAt, ledgerId, key.day))
        val rows = page.use { cursor ->
            while (cursor.moveToNext()) {
                checkActive()
                csv.write(cursor.getString(0), TransactionType.valueOf(cursor.getString(3)),
                    cursor.getString(4), cursor.getLong(5), cursor.getString(6))
            }
            val count = cursor.count
            if (count == CSV_PAGE_SIZE) {
                check(cursor.moveToLast())
                last = PageKey(cursor.getString(0), cursor.getLong(1), cursor.getLong(2))
            }
            count
        }
    } while (rows == CSV_PAGE_SIZE)
}
