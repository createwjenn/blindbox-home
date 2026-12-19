package com.jenn.blindboxworld.content

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jenn.blindboxworld.R
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text

internal const val HOME_INTRO_WIDTH = 580
private data class IntroPage(val art: Int, val description: String, val title: String, val body: String)

private val pages = listOf(
    IntroPage(R.drawable.intro_home, "Isometric view of the Blindbox living room",
        "Welcome to your Blindbox Home!",
        "Hang out, listen to music, redecorate your space, and unlock exclusive 'SLOP' Blindbox characters, accessories, unique worlds and new furnitures by collecting items in the world games."),
    IntroPage(R.drawable.intro_draw, "Blindbox and accessory capsule in front of the gumball machine",
        "Daily draw to unlock 'SLOP' Blindbox characters and accessories",
        "Each draw costs 1 🪙 until you get your first character. After that, draw once a day for 1 🪙 or exchange 20 coins for an extra draw. Collect all 8 characters."),
    IntroPage(R.drawable.intro_world, "Tung’s silhouette in front of his mystery Bali world",
        "Each character has its unique world that YOU have to unlock to explore",
        "Once you unlock a character, go to its display stand and select \"Enter world\" to explore its world, collect unique items and earn coins!"),
    IntroPage(R.drawable.intro_decor, "Record player, designer lounge chair and potted plant",
        "Buy furniture and decorate your space",
        "You can move around furnitures, use them, and buy more furnitures from the furniture shop. Of course, you'd have to earn enough coins ;)"),
    IntroPage(R.drawable.intro_pinch, "Eyes aimed at a target and an index finger pinching the thumb",
        "Look at a spot and pinch to click to move there or select.",
        "Eye tracking and hand gestures are super convenient to use in this app! Same techniques apply in the character worlds."),
    IntroPage(R.drawable.intro_turn, "Left hand pointing right and right hand pointing left, with directional arrows",
        "Turn left or right",
        "Point to either side or move the right stick left or right. You can turn while moving. Look up or down with your head."),
)

@Composable
internal fun HomeIntro(page: Int, changePage: (Int) -> Unit, complete: () -> Unit, exit: () -> Unit) {
    val step = pages[page]
    Column(Modifier.width(HOME_INTRO_WIDTH.dp).height(606.dp)
        .background(Color.White, RoundedCornerShape(28.dp)).padding(horizontal = 28.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(step.art), step.description, Modifier.fillMaxWidth().height(206.dp))
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
            Text(step.title, style = PicoTheme.typography.titleLarge, color = Color.Black,
                textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 32.sp)
            Text(step.body, style = PicoTheme.typography.bodyLarge, color = Color.Black,
                textAlign = TextAlign.Center, fontSize = 20.sp, lineHeight = 25.sp)
        }
        WorldAction(if (page == pages.lastIndex) "Let's start playing" else "Next", primary = true) {
            if (page == pages.lastIndex) complete() else changePage(page + 1)
        }
        Spacer(Modifier.height(8.dp))
        WorldAction(if (page == 0) "Exit door" else "Previous") {
            if (page == 0) exit() else changePage(page - 1)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.semantics { contentDescription = "Page ${page + 1} of ${pages.size}" },
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            pages.indices.forEach { index ->
                Box(Modifier.width(if (index == page) 22.dp else 9.dp).height(9.dp)
                    .background(if (index == page) Color.Black else Color.LightGray, CircleShape))
            }
        }
    }
}
