package com.yuanbao.ledger

import android.os.Bundle
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.yuanbao.ledger.data.local.AccountType
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.AssetEntity
import com.yuanbao.ledger.data.local.AssetKind
import com.yuanbao.ledger.data.local.AssetSnapshotEntity
import com.yuanbao.ledger.data.local.LedgerEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Prepares independent targets for the host test. The selected ledger stays selected. */
class CsvImportProcessFixture {
    @Test fun manageFixture() {
        val arguments = InstrumentationRegistry.getArguments()
        val action = arguments.getString("csvImportProcessAction")
        assumeTrue(action == "seed" || action == "cleanup")
        val tag = requireNotNull(arguments.getString("csvImportProcessTag"))
        require(tag.matches(Regex("[0-9]{8}-[0-9]{6}-[0-9]{6}")))
        val names = mapOf("bills" to "验收账单-${tag.takeLast(6)}", "backup" to "验收备份-${tag.takeLast(6)}")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val database = AppDatabase.builder(instrumentation.targetContext, "yuanbao-ledger.db").build()
        val result = try {
            runBlocking {
                database.withTransaction {
                    val dao = database.ledgerDao()
                    val selected = requireNotNull(dao.getSelected())
                    val existing = dao.observeAll().first().filter { it.name in names.values }
                    check(existing.none { it.isSelected })
                    val output = JSONObject().put("selectedId", selected.id).put("selectedName", selected.name)
                    if (action == "seed") {
                        check(existing.isEmpty())
                        for ((format, name) in names) {
                            val id = dao.insert(LedgerEntity(name = name, note = "恢复前备注", coverColor = 0xFF123456))
                            database.assetDao().insert(AssetEntity(ledgerId = id, name = "旧账户",
                                kind = AssetKind.ASSET, balanceInFen = 12300, createdAt = 100,
                                accountType = AccountType.CASH))
                            database.assetSnapshotDao().insert(AssetSnapshotEntity(ledgerId = id, capturedAt = 100,
                                totalAssetsInFen = 12300, totalLiabilitiesInFen = 0))
                            output.put(format, JSONObject().put("id", id).put("name", name))
                        }
                    } else {
                        for (ledger in existing) {
                            database.transactionDao().deleteForLedger(ledger.id)
                            database.openHelper.writableDatabase.execSQL(
                                "DELETE FROM memo_history WHERE ledgerId = ?", arrayOf(ledger.id))
                            check(dao.delete(ledger.id) == 1)
                        }
                        output.put("removedLedgers", existing.size)
                    }
                    check(dao.getSelected()?.id == selected.id)
                    output
                }
            }
        } finally {
            database.close()
        }
        instrumentation.addResults(Bundle().apply { putString("csvImportProcessFixture", result.toString()) })
    }
}
