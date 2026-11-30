package com.yuanbao.ledger.data.local

import androidx.room.TypeConverter
import java.time.LocalDate

class Converters {
    @TypeConverter fun fromLocalDate(value: LocalDate): String = value.toString()
    @TypeConverter fun toLocalDate(value: String): LocalDate = LocalDate.parse(value)
    @TypeConverter fun fromType(value: TransactionType): String = value.name
    @TypeConverter fun toType(value: String): TransactionType = TransactionType.valueOf(value)
    @TypeConverter fun fromAssetKind(value: AssetKind): String = value.name
    @TypeConverter fun toAssetKind(value: String): AssetKind = AssetKind.valueOf(value)
    @TypeConverter fun fromAccountType(value: AccountType): String = value.name
    @TypeConverter fun toAccountType(value: String): AccountType = AccountType.valueOf(value)
}
