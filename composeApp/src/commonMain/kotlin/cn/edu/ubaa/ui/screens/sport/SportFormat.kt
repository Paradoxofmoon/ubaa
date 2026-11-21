package cn.edu.ubaa.ui.screens.sport

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*

internal fun formatFee(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

internal fun sportDateLabel(date: String): String =
    if (date.length >= 10) "${date.substring(5, 7)}/${date.substring(8, 10)}" else date
