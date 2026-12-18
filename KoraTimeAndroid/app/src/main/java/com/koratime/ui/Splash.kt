package com.koratime.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koratime.R

/**
 * شاشة البداية: الكرة المصنوعة من صور الملاعب وتحتها اسم التطبيق.
 *
 * الكرة في وسط الشاشة تماماً وبمقاس كرة شاشة النظام في أندرويد 12+
 * (splash_icon)، فينتقل الجهاز من شاشة النظام إلى هذه بلا قفزة، ثم يظهر
 * الاسم تحتها وتختفي الشاشة كلها بعد لحظة. التطبيق يحمّل خلفها في الأثناء.
 */
@Composable
fun SplashOverlay(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(tween(450))
    ) {
        var revealed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { revealed = true }
        val textAlpha by animateFloatAsState(
            targetValue = if (revealed) 1f else 0f,
            animationSpec = tween(durationMillis = 550, delayMillis = 150),
            label = "splashText"
        )
        val textLift by animateFloatAsState(
            targetValue = if (revealed) 0f else 14f,
            animationSpec = tween(durationMillis = 650, delayMillis = 150),
            label = "splashLift"
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(KT.bg)
                // الشاشة فوق التطبيق: لا تمرّ اللمسات إلى ما خلفها
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { }
        ) {
            Image(
                painter = painterResource(R.drawable.splash_emblem),
                contentDescription = null,
                modifier = Modifier.align(Alignment.Center).size(230.dp)
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = 168.dp)
                    .graphicsLayer {
                        alpha = textAlpha
                        translationY = textLift * density
                    }
            ) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = KT.text)) { append(stringResource(R.string.brand_first)) }
                        append(" ")
                        withStyle(SpanStyle(color = KT.accent)) { append(stringResource(R.string.brand_second)) }
                    },
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Black
                )
                Text(
                    stringResource(R.string.splash_tagline),
                    fontSize = 13.sp,
                    color = KT.textSecondary
                )
            }
        }
    }
}
