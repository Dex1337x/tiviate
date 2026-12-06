package app.tiviate.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text

/** Tiviate Mod: the colours of the dark app icon and its banner. */
object TiviateBrand {
    val Tile = Color(0xFF0B0E13)
    val TileEdge = Color(0xFF1A1F27)
    val PlayTop = Color(0xFF45C6FA)
    val PlayBottom = Color(0xFF2167E8)
    val Wordmark = Brush.horizontalGradient(listOf(Color(0xFFEAF6FF), Color(0xFF3CD3EA)))
}

/**
 * Tiviate Mod: the app's mark, drawn like the dark app icon: a near-black rounded tile with a blue play triangle.
 * Drawn, not a picture: sharp at every size and nothing to load.
 */
@Composable
fun TiviateMark(size: Dp, modifier: Modifier = Modifier) {
    // Vivate: a dark V on the app's colour (Settings → Appearance → Accent colour; Vivate blue by default).
    val accent = app.tiviate.ui.theme.ThemeState.accent
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val r = w * 0.22f
        drawRoundRect(Brush.linearGradient(listOf(accent, accent.copy(red = accent.red * 0.7f, green = accent.green * 0.7f, blue = accent.blue * 0.85f))), cornerRadius = CornerRadius(r, r))
        val v = Path().apply {
            moveTo(w * 0.24f, w * 0.27f)
            lineTo(w * 0.5f, w * 0.76f)
            lineTo(w * 0.76f, w * 0.27f)
        }
        drawPath(v, TiviateBrand.Tile, style = Stroke(width = w * 0.15f, join = StrokeJoin.Round, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

/** Tiviate Mod: the mark with the name beside it, as on the TV banner. */
@Composable
fun TiviateLogo(markSize: Dp, textSize: TextUnit, modifier: Modifier = Modifier, name: String = "Vivate") {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(markSize * 0.3f)) {
        TiviateMark(markSize)
        Text(name, style = TextStyle(brush = TiviateBrand.Wordmark, fontSize = textSize, fontWeight = FontWeight.Bold))
    }
}
