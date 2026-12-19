package com.koratime.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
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
 * شاشة البداية: صورة ملعب وجماهير ولاعبين تملأ الشاشة كلها، تقترب ببطء،
 * وفي أسفلها الكرة الصغيرة واسم التطبيق فوق تدرّج داكن. تبقى لحظة ثم تختفي،
 * ولمسة واحدة تتخطّاها. التطبيق يحمّل خلفها في الأثناء.
 */
@Composable
fun SplashOverlay(visible: Boolean, onSkip: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(tween(450))
    ) {
        var started by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { started = true }

        // الصورة تظهر من خلفية التطبيق الداكنة ثم تقترب ببطء طوال ظهورها
        val photoAlpha by animateFloatAsState(
            targetValue = if (started) 1f else 0f,
            animationSpec = tween(durationMillis = 350),
            label = "splashPhoto"
        )
        val zoom by animateFloatAsState(
            targetValue = if (started) 1.08f else 1f,
            animationSpec = tween(durationMillis = 3_600, easing = LinearEasing),
            label = "splashZoom"
        )
        val textAlpha by animateFloatAsState(
            targetValue = if (started) 1f else 0f,
            animationSpec = tween(durationMillis = 550, delayMillis = 250),
            label = "splashText"
        )
        val textLift by animateFloatAsState(
            targetValue = if (started) 0f else 16f,
            animationSpec = tween(durationMillis = 650, delayMillis = 250),
            label = "splashLift"
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(KT.bg)
                // لمسة واحدة تدخل التطبيق فوراً، ولا تمرّ اللمسات إلى ما خلفها
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onSkip
                )
        ) {
            Image(
                painter = painterResource(R.drawable.splash_photo),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = photoAlpha
                        scaleX = zoom
                        scaleY = zoom
                    }
            )

            // تدرّج داكن في الأسفل حتى يُقرأ الاسم فوق أي جزء من الصورة
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.5f)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.55f to KT.bg.copy(alpha = 0.75f),
                            1f to KT.bg
                        )
                    )
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 56.dp)
                    .graphicsLayer {
                        alpha = textAlpha
                        translationY = textLift * density
                    }
            ) {
                Image(
                    painter = painterResource(R.drawable.splash_emblem),
                    contentDescription = null,
                    modifier = Modifier.size(92.dp)
                )
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = KT.text)) { append(stringResource(R.string.brand_first)) }
                        append(" ")
                        withStyle(SpanStyle(color = KT.accent)) { append(stringResource(R.string.brand_second)) }
                    },
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Black
                )
                Text(
                    stringResource(R.string.splash_tagline),
                    fontSize = 14.sp,
                    color = KT.text.copy(alpha = 0.8f)
                )
            }
        }
    }
}
