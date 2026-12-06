package app.tiviate.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

/** Tiviate Mod: a line-up's badge: its two letters on its own colour. */
@Composable
fun LineupBadge(lineup: app.tiviate.data.Lineups.Lineup, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(Color(lineup.colour), RoundedCornerShape(size * 0.25f)), contentAlignment = Alignment.Center) {
        Text(lineup.badge, style = TextStyle(color = Color.White, fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.Bold))
    }
}
