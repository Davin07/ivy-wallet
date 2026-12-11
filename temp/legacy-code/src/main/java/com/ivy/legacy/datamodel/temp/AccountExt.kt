package com.ivy.legacy.datamodel.temp

import com.ivy.data.db.entity.AccountEntity
import com.ivy.legacy.datamodel.Account

fun AccountEntity.toLegacyDomain(): Account = Account(
    name = name,
    currency = currency,
    color = color,
    icon = icon,
    orderNum = orderNum,
    includeInBalance = includeInBalance,
    isCreditCard = isCreditCard,
    statementDay = statementDay,
    isSynced = isSynced,
    isDeleted = isDeleted,
    id = id
)
