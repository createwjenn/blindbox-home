package com.jenn.blindboxworld.content

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jenn.blindboxworld.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text

// The home and world introductions define the palette for action cards throughout the app.
internal val cardInk = Color(0xFF000000) // design-style: fixed-figma-color Requested black text and primary actions.
internal val cardSurface = Color(0xFFFFFFFF) // design-style: fixed-figma-color Requested white cards.
internal val cardSecondary = Color(0xFFECECEE) // design-style: fixed-figma-color Requested light grey secondary treatment.
internal const val WORLD_WELCOME_DP = 520

@Composable
internal fun WorldWelcome(figure: String, start: () -> Unit, back: () -> Unit) {
    val subtitle = buildAnnotatedString {
        append("Collect all ")
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$WORLD_PICKUPS items") }
        append(" to complete the game and earn coins\u00a0")
        appendInlineContent("coin", "\uFFFC")
        append(" for your home. The faster you are, the more you earn.")
    }
    val coin = InlineTextContent(Placeholder(20.sp, 20.sp, PlaceholderVerticalAlign.TextCenter)) {
        Image(painterResource(R.drawable.shop_coin), null, Modifier.fillMaxSize())
    }
    Column(
        Modifier.width(WORLD_WELCOME_DP.dp).background(Color.White, RoundedCornerShape(28.dp)).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Image(painterResource(worldPickupArt(figure)), infoOf(figure).collectible, Modifier.size(132.dp))
        Text("Welcome to ${nameOf(figure)}’s world!", style = PicoTheme.typography.titleLarge,
            fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold,
            color = Color.Black, textAlign = TextAlign.Center)
        BasicText(subtitle, style = PicoTheme.typography.bodyLarge.copy(color = Color.Black,
            fontSize = 20.sp, lineHeight = 26.sp, textAlign = TextAlign.Center),
            inlineContent = mapOf("coin" to coin))
        Row(Modifier.background(cardSecondary, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaintingLock(Color.Black, Modifier.size(18.dp))
            Text("Complete <${PAINTING_TIME_MS / 1000}s to unlock secret painting", color = Color.Black, fontSize = 16.sp)
        }
        WorldAction("Start playing", primary = true, action = start)
        WorldAction("Return to home", action = back)
    }
}

@Composable
internal fun WorldAction(label: String, primary: Boolean = false, action: () -> Unit) {
    Button(onClick = action, modifier = Modifier.fillMaxWidth().height(52.dp).spatialHoverEffect(), shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(containerColor = if (primary) Color.Black else cardSecondary,
            contentColor = if (primary) Color.White else Color.Black)) {
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}
