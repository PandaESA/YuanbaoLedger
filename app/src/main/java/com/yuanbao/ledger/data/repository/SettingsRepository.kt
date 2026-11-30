package com.yuanbao.ledger.data.repository

import android.content.Context
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SharedPreferencesSettingsRepository @Inject constructor(
    @ApplicationContext context: Context
) : SettingsRepository {
    private val preferences = context.getSharedPreferences("yuanbao-settings", Context.MODE_PRIVATE)

    override fun defaultTransactionType(): TransactionType = runCatching {
        TransactionType.valueOf(preferences.getString(KEY_DEFAULT_TYPE, TransactionType.EXPENSE.name)!!)
    }.getOrDefault(TransactionType.EXPENSE)

    override fun setDefaultTransactionType(type: TransactionType) {
        preferences.edit().putString(KEY_DEFAULT_TYPE, type.name).apply()
    }

    override fun themeColor(): Long = preferences.getLong(KEY_THEME_COLOR, DEFAULT_THEME_COLOR)

    override fun setThemeColor(color: Long) {
        preferences.edit().putLong(KEY_THEME_COLOR, color).apply()
    }

    private companion object {
        const val KEY_DEFAULT_TYPE = "default_transaction_type"
        const val KEY_THEME_COLOR = "theme_color"
        const val DEFAULT_THEME_COLOR = 0xFFFFD83DL
    }
}
