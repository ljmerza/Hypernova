package com.prudnikweb.hypernova.ui.usage

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

enum class WindowKind { Short, Week, ModelWeek }

data class UsageWindowRow(
    val kind: WindowKind,
    val name: String,
    val used: Float,
    val resetsAtMs: Long?,
    val limited: Boolean = false,
)

data class UsageSection(
    val id: String,
    val title: String,
    val place: String?,
    val plan: String?,
    val note: String? = null,
    val rows: List<UsageWindowRow>,
)

fun interface UsageClock { fun resetWords(atMs: Long, nowMs: Long): String }

data class UsageLook(
    val ink: Color, val muted: Color, val faint: Color, val bar: Color, val barTrack: Color,
    val warn: Color, val danger: Color, val rule: Color,
    val title: TextStyle, val body: TextStyle, val small: TextStyle, val figure: TextStyle,
)

data class Pace(val dayOfWindow: Int, val daysInWindow: Int, val overPercent: Int, val runsOutAtMs: Long?)
