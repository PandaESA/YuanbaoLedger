package com.yuanbao.ledger

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.CategoryEntity
import com.yuanbao.ledger.data.local.LedgerEntity
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.data.repository.RoomCategoryRepository
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DefaultCategorySeedTest {
    private lateinit var database: AppDatabase

    @Before
    fun createDatabase() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            AppDatabase::class.java
        ).build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun seedsReferenceCategoriesOnceForANewInstall() = runBlocking {
        val repository = RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao())

        repository.ensureDefaultLedger()
        repository.ensureDefaultLedger()

        assertEquals(
            listOf(
                "餐饮", "饮料", "购物", "日用", "交通", "蔬菜", "水果", "零食", "运动", "娱乐", "通讯", "服饰",
                "美容", "住房", "居家", "孩子", "长辈", "社交", "旅行", "烟酒", "数码", "汽车", "医疗", "书籍",
                "学习", "宠物", "礼金", "礼物", "办公", "维修", "捐赠", "彩票", "亲友", "快递", "花呗还款", "设置"
            ),
            database.categoryDao().getGlobalForType(TransactionType.EXPENSE).map { it.name }
        )
        assertEquals(
            listOf("工资", "兼职", "理财", "礼金", "其它", "设置"),
            database.categoryDao().getGlobalForType(TransactionType.INCOME).map { it.name }
        )
        assertEquals(1, database.ledgerDao().observeAll().first().size)
    }

    @Test
    fun yearBillSummariesIncludeAllYearsAndKeepLedgersSeparate() = runBlocking {
        RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao()).ensureDefaultLedger()
        val ledger = database.ledgerDao().getSelected()!!.id
        val other = database.ledgerDao().insert(LedgerEntity(name = "其他账本"))
        val expense = database.categoryDao().getGlobalForType(TransactionType.EXPENSE).first().id
        val income = database.categoryDao().getGlobalForType(TransactionType.INCOME).first().id
        suspend fun add(ledgerId: Long, categoryId: Long, type: TransactionType, amount: Long, date: String) {
            database.transactionDao().insert(com.yuanbao.ledger.data.local.TransactionEntity(ledgerId = ledgerId, categoryId = categoryId, type = type, amountInFen = amount, occurredAt = java.time.LocalDate.parse(date)))
        }
        add(ledger, income, TransactionType.INCOME, 12001, "2025-12-31")
        add(ledger, expense, TransactionType.EXPENSE, 2302, "2025-01-01")
        add(ledger, expense, TransactionType.EXPENSE, 4503, "2026-01-01")
        add(other, income, TransactionType.INCOME, 99999, "2026-01-01")
        val summaries = database.transactionDao().observeYearSummaries(ledger).first()
        assertEquals(listOf(2026, 2025), summaries.map { it.year })
        assertEquals(-4503L, summaries[0].balanceInFen)
        assertEquals(9699L, summaries[1].balanceInFen)
        assertEquals(12001L, summaries.sumOf { it.incomeInFen })
        assertEquals(6805L, summaries.sumOf { it.expenseInFen })
    }

    @Test
    fun reportDayCountsIncludeAllHistoryButExcludeOtherLedgersAndFutureDates() = runBlocking {
        RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao()).ensureDefaultLedger()
        val ledger = database.ledgerDao().getSelected()!!.id
        val other = database.ledgerDao().insert(LedgerEntity(name = "隔离账本"))
        val category = database.categoryDao().getGlobalForType(TransactionType.EXPENSE).first().id
        suspend fun add(id: Long, date: String) = database.transactionDao().insert(com.yuanbao.ledger.data.local.TransactionEntity(
            ledgerId = id, categoryId = category, type = TransactionType.EXPENSE, amountInFen = 100, occurredAt = java.time.LocalDate.parse(date)
        ))
        add(ledger, "2020-01-01")
        add(ledger, "2025-12-31")
        add(ledger, "2026-01-01")
        add(ledger, "2026-01-01")
        add(ledger, "2026-01-02")
        add(other, "2026-01-01")
        val asOf = java.time.LocalDate.parse("2026-01-01")
        val days = database.transactionDao().observeDayCounts(ledger, asOf).first()
        assertEquals(listOf(2L, 1L, 1L), days.map { it.transactionCount })
        assertEquals(com.yuanbao.ledger.domain.ReportAchievements(2, 3, 4), com.yuanbao.ledger.domain.reportAchievements(days, asOf))
    }

    @Test
    fun addsMissingDefaultsToAnExistingInstallWithoutChangingItsOrder() = runBlocking {
        val ledgerDao = database.ledgerDao()
        val categoryDao = database.categoryDao()
        ledgerDao.insert(LedgerEntity(name = "个人", isSelected = true))
        categoryDao.insertAll(
            listOf(
                CategoryEntity(name = "交通", type = TransactionType.EXPENSE, iconKey = "行", sortOrder = 1),
                CategoryEntity(name = "餐饮", type = TransactionType.EXPENSE, iconKey = "餐", sortOrder = 2)
            )
        )
        val repository = RoomLedgerRepository(database, ledgerDao, categoryDao)

        repository.ensureDefaultLedger()

        val seeded = categoryDao.getGlobalForType(TransactionType.EXPENSE)
        assertEquals(listOf("交通", "餐饮"), seeded.take(2).map { it.name })
        assertEquals(36, seeded.size)
        assertEquals(1, seeded.count { it.name == "餐饮" })
        assertTrue(seeded.last().name == "设置")
    }

    @Test
    fun disabledCategoriesCanBeRestoredAndStayOutOfTheRecordPicker() = runBlocking {
        val ledgerRepository = RoomLedgerRepository(database, database.ledgerDao(), database.categoryDao())
        ledgerRepository.ensureDefaultLedger()
        val ledgerId = database.ledgerDao().getSelected()!!.id
        val categoryDao = database.categoryDao()
        val meal = categoryDao.getGlobalForType(TransactionType.EXPENSE).first { it.name == "餐饮" }
        val categoryRepository = RoomCategoryRepository(database, categoryDao)

        categoryRepository.setCategoryEnabled(ledgerId, TransactionType.EXPENSE, meal.id, enabled = false)

        assertFalse(categoryDao.getForLedger(ledgerId, TransactionType.EXPENSE).any { it.id == meal.id })
        assertFalse(categoryDao.getManagedForLedger(ledgerId, TransactionType.EXPENSE).first { it.id == meal.id }.isEnabled)

        categoryRepository.setCategoryEnabled(ledgerId, TransactionType.EXPENSE, meal.id, enabled = true)

        assertTrue(categoryDao.getForLedger(ledgerId, TransactionType.EXPENSE).any { it.id == meal.id })
    }
}
