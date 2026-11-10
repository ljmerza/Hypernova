package com.prudnikweb.hypernova.ui.files

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.data.files.CarriesRefusal
import com.prudnikweb.hypernova.data.files.Refusal

val testLook = FilesLook(
    ink = Color(0xFF111111),
    muted = Color(0xFF555555),
    faint = Color(0xFF999999),
    accent = Color(0xFF2266DD),
    warning = Color(0xFFCC8800),
    danger = Color(0xFFCC2222),
    rule = Color(0xFFDDDDDD),
    heading = TextStyle(fontSize = 18.sp),
    body = TextStyle(fontSize = 15.sp),
    small = TextStyle(fontSize = 13.sp),
    code = TextStyle(fontSize = 13.sp, fontFamily = FontFamily.Monospace),
    side = 16.dp,
)

class Refused(override val refusal: Refusal) : Exception(refusal.message), CarriesRefusal

fun refused(
    code: String?,
    status: Int = 400,
    reached: Boolean = true,
    message: String = "The server said no",
    size: Long? = null,
    max: Long? = null,
    projectsRoot: String? = null,
    setting: String? = null,
    viewOnly: Boolean = false,
) = Refused(Refusal(message, status, code, reached, size, max, projectsRoot, setting, viewOnly))

fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
