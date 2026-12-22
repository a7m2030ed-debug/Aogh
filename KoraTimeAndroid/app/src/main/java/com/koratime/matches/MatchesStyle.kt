package com.koratime.matches

import androidx.compose.ui.graphics.Color
import com.koratime.ui.KT

/**
 * ألوان تبويب المباريات وصفحة المباراة: خلفية سوداء وبطاقات رمادية ولون
 * أزرق للتحديد، بنفس أسماء ألوان KT حتى يُبدَّل أحدهما بالآخر في الشاشات.
 */
object MS {
    val bg = Color(0xFF000000)
    val bgSoft = Color(0xFF111215)
    /** الأشرطة العلوية وشريط التبويبات السفلي. */
    val bar = Color(0xFF141519)
    val card = Color(0xFF1C1D22)
    val cardHigh = Color(0xFF27282E)
    val accent = Color(0xFF2D8CFF)
    val accentDim = Color(0xFF1F5FB0)
    val live = KT.live
    val gold = KT.gold
    val win = Color(0xFF2FBF71)
    val text = Color(0xFFF2F2F2)
    val textSecondary = Color(0xFFA2A3AA)
    val textFaint = Color(0xFF6F7077)
    val hairline = Color(0xFF2A2B31)
    /** رأس صفحة المباراة: كحلي يذوب في الأسود. */
    val headerTop = Color(0xFF1A2846)
    val headerBottom = Color(0xFF0A0D14)
    val pitch = Color(0xFF2F7D3B)
    val pitchStripe = Color(0xFF358A42)
}
