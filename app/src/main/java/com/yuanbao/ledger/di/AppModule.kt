package com.yuanbao.ledger.di

import android.content.Context
import com.yuanbao.ledger.data.local.AppDatabase
import com.yuanbao.ledger.data.local.AssetDao
import com.yuanbao.ledger.data.local.AssetSnapshotDao
import com.yuanbao.ledger.data.local.BudgetDao
import com.yuanbao.ledger.data.local.CategoryDao
import com.yuanbao.ledger.data.local.LedgerDao
import com.yuanbao.ledger.data.local.TransactionDao
import com.yuanbao.ledger.data.repository.RoomCategoryRepository
import com.yuanbao.ledger.data.repository.RoomBudgetRepository
import com.yuanbao.ledger.data.repository.RoomAssetRepository
import com.yuanbao.ledger.data.repository.SharedPreferencesSettingsRepository
import com.yuanbao.ledger.data.repository.RoomLedgerRepository
import com.yuanbao.ledger.data.repository.RoomTransactionRepository
import com.yuanbao.ledger.domain.CategoryRepository
import com.yuanbao.ledger.domain.BudgetRepository
import com.yuanbao.ledger.domain.AssetRepository
import com.yuanbao.ledger.domain.SettingsRepository
import com.yuanbao.ledger.domain.LedgerRepository
import com.yuanbao.ledger.domain.TransactionRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds abstract fun bindLedgerRepository(impl: RoomLedgerRepository): LedgerRepository
    @Binds abstract fun bindCategoryRepository(impl: RoomCategoryRepository): CategoryRepository
    @Binds abstract fun bindBudgetRepository(impl: RoomBudgetRepository): BudgetRepository
    @Binds abstract fun bindAssetRepository(impl: RoomAssetRepository): AssetRepository
    @Binds abstract fun bindSettingsRepository(impl: SharedPreferencesSettingsRepository): SettingsRepository
    @Binds abstract fun bindTransactionRepository(impl: RoomTransactionRepository): TransactionRepository
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides @Singleton fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        AppDatabase.builder(context, "yuanbao-ledger.db").build()
    @Provides fun provideLedgerDao(db: AppDatabase): LedgerDao = db.ledgerDao()
    @Provides fun provideCategoryDao(db: AppDatabase): CategoryDao = db.categoryDao()
    @Provides fun provideTransactionDao(db: AppDatabase): TransactionDao = db.transactionDao()
    @Provides fun provideBudgetDao(db: AppDatabase): BudgetDao = db.budgetDao()
    @Provides fun provideAssetDao(db: AppDatabase): AssetDao = db.assetDao()
    @Provides fun provideAssetSnapshotDao(db: AppDatabase): AssetSnapshotDao = db.assetSnapshotDao()
}
