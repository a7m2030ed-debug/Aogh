package app.rafeeq.ui

import androidx.activity.compose.LocalActivity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.rafeeq.R

val CardShape = RoundedCornerShape(20.dp)

@Composable
fun Glyph(@DrawableRes id: Int, label: String? = null, size: Dp = 24.dp, tint: Color = MaterialTheme.colorScheme.onSurface) =
    Icon(painterResource(id), label, Modifier.size(size), tint)

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val body = @Composable { Column(Modifier.fillMaxWidth().padding(padding), content = content) }
    if (onClick != null) Surface(onClick, modifier, shape = CardShape, color = color) { body() }
    else Surface(modifier, shape = CardShape, color = color) { body() }
}

@Composable
fun Badge(color: Color, size: Dp = 44.dp, content: @Composable BoxScope.() -> Unit) =
    Surface(shape = CircleShape, color = color) { Box(Modifier.size(size), Alignment.Center, content = content) }

@Composable
fun SectionTitle(text: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun BackBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Glyph(R.drawable.ic_back, "رجوع") }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
        actions()
    }
}

/** رموز شريط الحالة (الساعة والبطارية) فاتحة فوق رأس داكن، وتعود لما يناسب المظهر عند الخروج. */
@Composable
fun StatusBarIcons(light: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val dark = isSystemInDarkTheme()
    DisposableEffect(window, light, dark) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = !light && !dark
        onDispose { bars.isAppearanceLightStatusBars = !dark }
    }
}
