package com.koratime.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * أيقونات التبويبات مرسومة هنا بدل جلب مكتبة `material-icons-extended`.
 * تلك المكتبة تحمل أكثر من ثلاثة آلاف أيقونة لأجل ثلاث نحتاجها، فتُضخّم
 * ملف التثبيت وتدفعه إلى عشرة ملفات dex.
 *
 * كلها على شبكة ٢٤×٢٤ — نفس شبكة أيقونات مِتيريال — فتتناسق معها.
 * اللون هنا شكلي فقط؛ `Icon` يصبغ الأيقونة بلون التبويب.
 */
object KTIcons {

    /** كرة قدم: قرص مصمت بفواصل مفرَّغة، تبقى مقروءة في حجم التبويب الصغير. */
    val Ball: ImageVector by lazy {
        ImageVector.Builder(
            name = "KTBall",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                // الحدّ الخارجي
                moveTo(2.40f, 12.00f)
                arcTo(9.60f, 9.60f, 0.0f, true, true, 21.60f, 12.00f)
                arcTo(9.60f, 9.60f, 0.0f, true, true, 2.40f, 12.00f)
                close()
                // البنتاغون الأوسط مفرَّغ
                moveTo(12.00f, 8.85f)
                lineTo(15.00f, 11.03f)
                lineTo(13.85f, 14.55f)
                lineTo(10.15f, 14.55f)
                lineTo(9.00f, 11.03f)
                close()
                // خمسة فواصل من رؤوس البنتاغون نحو الحافة
                moveTo(12.62f, 9.00f)
                lineTo(12.62f, 3.00f)
                lineTo(11.38f, 3.00f)
                lineTo(11.38f, 9.00f)
                close()
                moveTo(15.04f, 11.66f)
                lineTo(20.75f, 9.81f)
                lineTo(20.37f, 8.63f)
                lineTo(14.66f, 10.48f)
                close()
                moveTo(13.26f, 14.79f)
                lineTo(16.79f, 19.65f)
                lineTo(17.79f, 18.92f)
                lineTo(14.26f, 14.06f)
                close()
                moveTo(9.74f, 14.06f)
                lineTo(6.21f, 18.92f)
                lineTo(7.21f, 19.65f)
                lineTo(10.74f, 14.79f)
                close()
                moveTo(9.34f, 10.48f)
                lineTo(3.63f, 8.63f)
                lineTo(3.25f, 9.81f)
                lineTo(8.96f, 11.66f)
                close()
            }
        }.build()
    }

    /** زر تشغيل داخل قرص. */
    val PlayCircle: ImageVector by lazy {
        ImageVector.Builder(
            name = "KTPlayCircle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                moveTo(2.00f, 12.00f)
                arcTo(10.00f, 10.00f, 0.0f, true, true, 22.00f, 12.00f)
                arcTo(10.00f, 10.00f, 0.0f, true, true, 2.00f, 12.00f)
                close()
                moveTo(9.90f, 7.30f)
                lineTo(16.70f, 12.00f)
                lineTo(9.90f, 16.70f)
                close()
            }
        }.build()
    }

    /** مقطع طولي بزرّ تشغيل مفرَّغ — تبويب المقاطع القصيرة. */
    val Clips: ImageVector by lazy {
        ImageVector.Builder(
            name = "KTClips",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                // البطاقة الطولية المصمتة
                moveTo(8.00f, 2.00f)
                lineTo(16.00f, 2.00f)
                arcTo(3.00f, 3.00f, 0.0f, false, true, 19.00f, 5.00f)
                lineTo(19.00f, 19.00f)
                arcTo(3.00f, 3.00f, 0.0f, false, true, 16.00f, 22.00f)
                lineTo(8.00f, 22.00f)
                arcTo(3.00f, 3.00f, 0.0f, false, true, 5.00f, 19.00f)
                lineTo(5.00f, 5.00f)
                arcTo(3.00f, 3.00f, 0.0f, false, true, 8.00f, 2.00f)
                close()
                // زرّ التشغيل مفرَّغ في الوسط
                moveTo(10.20f, 8.60f)
                lineTo(15.20f, 12.00f)
                lineTo(10.20f, 15.40f)
                close()
            }
        }.build()
    }

    /** شاشة وسهم خارج منها — إرسال البثّ إلى تطبيق آخر. */
    val SendToScreen: ImageVector by lazy {
        ImageVector.Builder(
            name = "KTSendToScreen",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // إطار الشاشة، مفتوح من أعلى اليمين ليمرّ السهم
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(13.0f, 4.0f)
                lineTo(4.5f, 4.0f)
                arcTo(1.5f, 1.5f, 0.0f, false, false, 3.0f, 5.5f)
                lineTo(3.0f, 16.5f)
                arcTo(1.5f, 1.5f, 0.0f, false, false, 4.5f, 18.0f)
                lineTo(19.5f, 18.0f)
                arcTo(1.5f, 1.5f, 0.0f, false, false, 21.0f, 16.5f)
                lineTo(21.0f, 11.0f)
            }
            // قاعدة الشاشة
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(8.5f, 21.0f)
                lineTo(15.5f, 21.0f)
            }
            // السهم الخارج نحو أعلى اليمين
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(15.0f, 3.0f)
                lineTo(21.0f, 3.0f)
                lineTo(21.0f, 9.0f)
                moveTo(21.0f, 3.0f)
                lineTo(14.0f, 10.0f)
            }
        }.build()
    }

    /** أربعة أسهم للخارج — ملء الشاشة. */
    val ExpandScreen: ImageVector by lazy { cornerArrows(outward = true) }

    /** أربعة أسهم للداخل — الخروج من ملء الشاشة. */
    val CollapseScreen: ImageVector by lazy { cornerArrows(outward = false) }

    /**
     * زوايا مرسومة من ضلعين وقطر. `outward` يقلب اتجاه الزوايا فتصير
     * الأسهم داخلة بدل خارجة، وهو الفرق بين التكبير والتصغير.
     */
    private fun cornerArrows(outward: Boolean): ImageVector =
        ImageVector.Builder(
            name = if (outward) "KTExpand" else "KTCollapse",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // الزوايا الأربع: (إشارة أفقية، إشارة رأسية) لكل ركن
            val corners = listOf(
                Triple(1f, 1f, 0), Triple(-1f, 1f, 1), Triple(1f, -1f, 2), Triple(-1f, -1f, 3)
            )
            corners.forEach { (sx, sy, _) ->
                // الركن الخارجي عند 3.5 والداخلي عند 10.5 من كل حافة
                val outerX = if (sx > 0) 3.5f else 20.5f
                val outerY = if (sy > 0) 3.5f else 20.5f
                val armX = if (sx > 0) 9.0f else 15.0f
                val armY = if (sy > 0) 9.0f else 15.0f
                val tipX = if (outward) outerX else armX
                val tipY = if (outward) outerY else armY
                val endX = if (outward) armX else outerX
                val endY = if (outward) armY else outerY

                path(
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = 2.0f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round
                ) {
                    // الضلعان الملتقيان عند الركن
                    moveTo(tipX + (endX - tipX) * 0.85f, tipY)
                    lineTo(tipX, tipY)
                    lineTo(tipX, tipY + (endY - tipY) * 0.85f)
                    // القطر الخارج من الركن
                    moveTo(tipX, tipY)
                    lineTo(endX, endY)
                }
            }
        }.build()

    /** صحيفة: إطار وصورة وأربعة أسطر. */
    val Newspaper: ImageVector by lazy {
        ImageVector.Builder(
            name = "KTNewspaper",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // الإطار
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.40f, 5.40f)
                lineTo(18.60f, 5.40f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 20.60f, 7.40f)
                lineTo(20.60f, 16.60f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 18.60f, 18.60f)
                lineTo(5.40f, 18.60f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 3.40f, 16.60f)
                lineTo(3.40f, 7.40f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 5.40f, 5.40f)
                close()
            }
            // مربّع الصورة
            path(fill = SolidColor(Color.Black)) {
                moveTo(6.90f, 8.40f)
                lineTo(10.90f, 8.40f)
                arcTo(0.70f, 0.70f, 0.0f, false, true, 11.60f, 9.10f)
                lineTo(11.60f, 11.30f)
                arcTo(0.70f, 0.70f, 0.0f, false, true, 10.90f, 12.00f)
                lineTo(6.90f, 12.00f)
                arcTo(0.70f, 0.70f, 0.0f, false, true, 6.20f, 11.30f)
                lineTo(6.20f, 9.10f)
                arcTo(0.70f, 0.70f, 0.0f, false, true, 6.90f, 8.40f)
                close()
            }
            // أسطر النصّ
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(14.20f, 8.90f)
                lineTo(17.80f, 8.90f)
                moveTo(14.20f, 11.50f)
                lineTo(17.80f, 11.50f)
                moveTo(6.20f, 14.60f)
                lineTo(17.80f, 14.60f)
                moveTo(6.20f, 16.60f)
                lineTo(14.20f, 16.60f)
            }
        }.build()
    }

    /** شريط سينمائي: إطار بثقوب على الجانبين — قنوات الأفلام. */
    val Film: ImageVector by lazy {
        ImageVector.Builder(
            name = "KTFilm",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                // الإطار المصمت
                moveTo(5.00f, 3.00f)
                lineTo(19.00f, 3.00f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 21.00f, 5.00f)
                lineTo(21.00f, 19.00f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 19.00f, 21.00f)
                lineTo(5.00f, 21.00f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 3.00f, 19.00f)
                lineTo(3.00f, 5.00f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 5.00f, 3.00f)
                close()
                // نافذة الصورة في الوسط مفرَّغة
                moveTo(7.60f, 5.00f)
                lineTo(16.40f, 5.00f)
                lineTo(16.40f, 19.00f)
                lineTo(7.60f, 19.00f)
                close()
                // ثقوب الشريط: ثلاثة على كل جانب
                for (top in listOf(5.40f, 10.40f, 15.40f)) {
                    moveTo(4.40f, top)
                    lineTo(6.20f, top)
                    lineTo(6.20f, top + 3.20f)
                    lineTo(4.40f, top + 3.20f)
                    close()
                    moveTo(17.80f, top)
                    lineTo(19.60f, top)
                    lineTo(19.60f, top + 3.20f)
                    lineTo(17.80f, top + 3.20f)
                    close()
                }
            }
        }.build()
    }

    /** تلفاز بقاعدة — القنوات العامة. */
    /** إطار وسهمان للخارج: تكبير الصورة حتى تغطّي الشاشة. */
    val FillScreen: ImageVector by lazy { aspectArrows(outward = true) }

    /** إطار وسهمان للداخل: الصورة كاملة بحجمها الأصلي. */
    val FitScreen: ImageVector by lazy { aspectArrows(outward = false) }

    private fun aspectArrows(outward: Boolean): ImageVector =
        ImageVector.Builder(
            name = if (outward) "KTFill" else "KTFit",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // إطار الشاشة العرضي
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.50f, 5.50f)
                lineTo(19.50f, 5.50f)
                arcTo(1.80f, 1.80f, 0.0f, false, true, 21.30f, 7.30f)
                lineTo(21.30f, 16.70f)
                arcTo(1.80f, 1.80f, 0.0f, false, true, 19.50f, 18.50f)
                lineTo(4.50f, 18.50f)
                arcTo(1.80f, 1.80f, 0.0f, false, true, 2.70f, 16.70f)
                lineTo(2.70f, 7.30f)
                arcTo(1.80f, 1.80f, 0.0f, false, true, 4.50f, 5.50f)
                close()
            }
            // سهمان أفقيان: للخارج نحو الحافتين أو للداخل نحو الوسط
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                if (outward) {
                    moveTo(9.0f, 9.5f); lineTo(6.5f, 12.0f); lineTo(9.0f, 14.5f)
                    moveTo(15.0f, 9.5f); lineTo(17.5f, 12.0f); lineTo(15.0f, 14.5f)
                    moveTo(6.5f, 12.0f); lineTo(17.5f, 12.0f)
                } else {
                    moveTo(6.0f, 9.5f); lineTo(8.5f, 12.0f); lineTo(6.0f, 14.5f)
                    moveTo(18.0f, 9.5f); lineTo(15.5f, 12.0f); lineTo(18.0f, 14.5f)
                    moveTo(5.5f, 12.0f); lineTo(8.5f, 12.0f)
                    moveTo(15.5f, 12.0f); lineTo(18.5f, 12.0f)
                }
            }
        }.build()

    val Tv: ImageVector by lazy {
        ImageVector.Builder(
            name = "KTTv",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // الشاشة
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.00f, 4.90f)
                lineTo(19.00f, 4.90f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 21.00f, 6.90f)
                lineTo(21.00f, 15.10f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 19.00f, 17.10f)
                lineTo(5.00f, 17.10f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 3.00f, 15.10f)
                lineTo(3.00f, 6.90f)
                arcTo(2.00f, 2.00f, 0.0f, false, true, 5.00f, 4.90f)
                close()
            }
            // القاعدة
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(8.00f, 20.20f)
                lineTo(16.00f, 20.20f)
                moveTo(12.00f, 17.10f)
                lineTo(12.00f, 20.20f)
            }
        }.build()
    }

    /**
     * تلفاز بهوائيّين وقاعدة — تبويب القنوات. بلا علامة تشغيل: الإطار مفرَّغ
     * حول شاشة ممتلئة، فيبقى واضحاً بلون واحد في الحالتين.
     */
    val TvTab: ImageVector by lazy {
        ImageVector.Builder(
            name = "KTTvTab",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // الهوائيان
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(8.30f, 2.60f)
                lineTo(12.00f, 6.10f)
                lineTo(15.70f, 2.60f)
            }
            // الإطار: مستطيل مدوّر مفرَّغ من داخله
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                moveTo(5.00f, 6.10f)
                lineTo(19.00f, 6.10f)
                arcTo(2.60f, 2.60f, 0.0f, false, true, 21.60f, 8.70f)
                lineTo(21.60f, 16.90f)
                arcTo(2.60f, 2.60f, 0.0f, false, true, 19.00f, 19.50f)
                lineTo(5.00f, 19.50f)
                arcTo(2.60f, 2.60f, 0.0f, false, true, 2.40f, 16.90f)
                lineTo(2.40f, 8.70f)
                arcTo(2.60f, 2.60f, 0.0f, false, true, 5.00f, 6.10f)
                close()
                moveTo(5.60f, 7.90f)
                lineTo(18.40f, 7.90f)
                arcTo(1.40f, 1.40f, 0.0f, false, true, 19.80f, 9.30f)
                lineTo(19.80f, 16.30f)
                arcTo(1.40f, 1.40f, 0.0f, false, true, 18.40f, 17.70f)
                lineTo(5.60f, 17.70f)
                arcTo(1.40f, 1.40f, 0.0f, false, true, 4.20f, 16.30f)
                lineTo(4.20f, 9.30f)
                arcTo(1.40f, 1.40f, 0.0f, false, true, 5.60f, 7.90f)
                close()
            }
            // الشاشة ممتلئة داخل الإطار بفاصل رفيع
            path(fill = SolidColor(Color.Black)) {
                moveTo(6.20f, 8.90f)
                lineTo(17.80f, 8.90f)
                arcTo(0.90f, 0.90f, 0.0f, false, true, 18.70f, 9.80f)
                lineTo(18.70f, 15.80f)
                arcTo(0.90f, 0.90f, 0.0f, false, true, 17.80f, 16.70f)
                lineTo(6.20f, 16.70f)
                arcTo(0.90f, 0.90f, 0.0f, false, true, 5.30f, 15.80f)
                lineTo(5.30f, 9.80f)
                arcTo(0.90f, 0.90f, 0.0f, false, true, 6.20f, 8.90f)
                close()
            }
            // القاعدة
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(8.50f, 21.80f)
                lineTo(15.50f, 21.80f)
            }
        }.build()
    }
}
