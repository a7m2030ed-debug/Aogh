package com.koratime.matches

import androidx.compose.ui.graphics.Color
import com.koratime.ui.KT
import com.koratime.ui.ThemeMode

/**
 * ألوان تبويب المباريات وصفحة المباراة: خلفية سوداء وبطاقات رمادية ولون
 * أزرق للتحديد، بنفس أسماء ألوان KT حتى يُبدَّل أحدهما بالآخر في الشاشات.
 */
object MS {
    val bg: Color get() = if (ThemeMode.dark) Color(0xFF000000) else Color(0xFFF2F3F5)
    val bgSoft: Color get() = if (ThemeMode.dark) Color(0xFF111215) else Color(0xFFEAECEF)
    /** الأشرطة العلوية وشريط التبويبات السفلي. */
    val bar: Color get() = if (ThemeMode.dark) Color(0xFF141519) else Color(0xFFFFFFFF)
    val card: Color get() = if (ThemeMode.dark) Color(0xFF1C1D22) else Color(0xFFFFFFFF)
    val cardHigh: Color get() = if (ThemeMode.dark) Color(0xFF27282E) else Color(0xFFECEEF1)
    val accent: Color get() = if (ThemeMode.dark) Color(0xFF2D8CFF) else Color(0xFF1877F2)
    val accentDim: Color get() = if (ThemeMode.dark) Color(0xFF1F5FB0) else Color(0xFF8DB8F3)
    val live: Color get() = KT.live
    val gold: Color get() = KT.gold
    val win: Color get() = if (ThemeMode.dark) Color(0xFF2FBF71) else Color(0xFF1E9E5A)
    val text: Color get() = if (ThemeMode.dark) Color(0xFFF2F2F2) else Color(0xFF121317)
    val textSecondary: Color get() = if (ThemeMode.dark) Color(0xFFA2A3AA) else Color(0xFF5F626B)
    val textFaint: Color get() = if (ThemeMode.dark) Color(0xFF6F7077) else Color(0xFF8A8D95)
    val hairline: Color get() = if (ThemeMode.dark) Color(0xFF2A2B31) else Color(0xFFDFE1E6)
    /** رأس صفحة المباراة: كحلي يذوب في الأسود. */
    val headerTop: Color get() = if (ThemeMode.dark) Color(0xFF1A2846) else Color(0xFFD9E5F8)
    val headerBottom: Color get() = if (ThemeMode.dark) Color(0xFF0A0D14) else Color(0xFFF2F3F5)
    val pitch = Color(0xFF2F7D3B)
    val pitchStripe = Color(0xFF358A42)
}
