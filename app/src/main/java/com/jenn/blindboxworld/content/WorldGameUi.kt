package com.jenn.blindboxworld.content

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import com.pico.spatial.ui.design.ButtonDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.delay
import java.util.Locale

internal enum class RoundPhase { INTRO, PLAYING, PAUSED, FINISHED }

internal class WorldRound(private val now: () -> Long = SystemClock::elapsedRealtime) {
    var phase by mutableStateOf(RoundPhase.INTRO)
        private set
    private var banked = 0L
    private var started = 0L
    private var lastDestinationTime = 0L
    var actionsVisible by mutableStateOf(false)
        private set

    fun destinationSelected() {
        if (phase == RoundPhase.PLAYING) {
            lastDestinationTime = now()
            actionsVisible = false
        }
    }

    fun updateIdleActions() {
        actionsVisible = phase == RoundPhase.PLAYING && now() - lastDestinationTime >= 10_000L
    }

    val elapsed get() = banked + if (phase == RoundPhase.PLAYING) now() - started else 0L
    fun reward() = worldRewardCoins(elapsed)

    var preview by mutableStateOf(false)
    fun reset() { preview = false; banked = 0L; actionsVisible = false; phase = RoundPhase.INTRO }
    fun play() {
        if (phase != RoundPhase.INTRO && phase != RoundPhase.PAUSED) return
        started = now()
        lastDestinationTime = started
        actionsVisible = false
        phase = RoundPhase.PLAYING
    }
    fun stop(next: RoundPhase) {
        if (phase != RoundPhase.PLAYING) return
        banked = elapsed
        actionsVisible = false
        phase = next
    }
}

internal fun clockText(ms: Long) = String.format(Locale.ROOT, "%02d:%02d.%d", ms / 60000, ms / 1000 % 60, ms / 100 % 10)

@Composable
internal fun ActionCard(width: Int = 320, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        Modifier.width(width.dp)
            .background(cardSurface, shape)
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
internal fun CardAction(label: String, primary: Boolean = false, enabled: Boolean = true,
                        selected: Boolean = false, modifier: Modifier = Modifier, action: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val pressed by interactions.collectIsPressedAsState()
    val strong = primary || selected
    val background = when {
        !enabled -> cardSecondary
        strong && pressed -> Color.DarkGray
        strong && hovered -> cardInk.copy(alpha = .83f)
        strong -> cardInk
        pressed -> Color.LightGray
        hovered -> cardInk.copy(alpha = .14f)
        else -> cardSecondary
    }
    Button(
        onClick = action, enabled = enabled, interactionSource = interactions, shape = shape,
        contentPadding = PaddingValues(horizontal = 8.dp),
        modifier = modifier.fillMaxWidth().height(52.dp)
            .then(if (enabled) Modifier.spatialHoverEffect() else Modifier),
        colors = ButtonDefaults.buttonColors(containerColor = background,
            contentColor = if (!enabled) Color.DarkGray else if (strong) cardSurface else cardInk),
    ) {
        Text(label, fontSize = 19.sp,
            fontWeight = if (strong) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

@Composable
internal fun CharacterStatusCard(round: WorldRound, collected: Int, total: Int,
                                 onReturn: () -> Unit, onRestart: () -> Unit) {
    var time by remember { mutableStateOf(round.elapsed) }
    LaunchedEffect(round.phase) {
        time = round.elapsed
        while (round.phase == RoundPhase.PLAYING) {
            round.updateIdleActions()
            time = round.elapsed
            delay(80)
        }
    }
    val ink = cardInk
    val shape = RoundedCornerShape(24.dp)
    Column(Modifier.width(280.dp).background(cardSurface,shape)
        .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth()) {
            for ((label,value) in listOf("Time" to clockText(time),"Collected" to "$collected / $total")) {
                Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(label,color=ink,fontSize=15.sp,fontWeight=FontWeight.Medium)
                    Text(value,color=ink,fontSize=25.sp,fontWeight=FontWeight.Bold,maxLines=1)
                }
            }
        }
        if (total-collected in 1..5) Text("Look for the gold markers",color=ink,fontSize=16.sp)
        if (round.actionsVisible) {
            WorldAction("Restart") { if (round.actionsVisible) onRestart() }
            WorldAction("Return to home") { if (round.actionsVisible) onReturn() }
        }
    }
}

internal const val WORLD_PANEL_DP = 800

@Composable
internal fun PaintingLock(color: Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val u = size.minDimension
        drawArc(color, 180f, 180f, false, Offset(.28f*u,.12f*u),
            androidx.compose.ui.geometry.Size(.44f*u,.59f*u),
            style = androidx.compose.ui.graphics.drawscope.Stroke(.085f*u))
        drawRoundRect(color, Offset(.14f*u,.41f*u), androidx.compose.ui.geometry.Size(.72f*u,.50f*u),
            androidx.compose.ui.geometry.CornerRadius(.08f*u))
    }
}

@Composable
internal fun WorldResult(round: WorldRound, figure: String, eligible: Boolean, collected: Boolean,
                         claim: () -> Unit, restart: () -> Unit, back: () -> Unit) {
    val name = nameOf(figure)
    val shape = RoundedCornerShape(32.dp)
    Row(Modifier.size(WORLD_PANEL_DP.dp, 480.dp).clip(shape)
        .background(cardSurface)
        .padding(24.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Box(Modifier.width(300.dp).fillMaxHeight().clip(RoundedCornerShape(20.dp))
            .background(cardSecondary),
            contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(158.dp, 248.dp).clip(RoundedCornerShape(12.dp))
                    .background(Color.DarkGray), contentAlignment = Alignment.Center) {
                    if (eligible) {
                        Image(painterResource(worldPaintingArt(figure)), "$name’s world painting",
                            Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PaintingLock(cardSurface, Modifier.size(43.dp))
                            Text("Locked", color = cardSurface, fontSize = 17.sp)
                        }
                    }
                }
                Text("To unlock the painting, collect all $WORLD_PICKUPS items in under ${PAINTING_TIME_MS / 1000} seconds.", color = cardInk,
                    textAlign = TextAlign.Center, fontSize = 18.sp, lineHeight = 21.sp)
                ResultButton(if (collected) "Painting collected" else "Collect painting", true,
                    enabled = eligible && !collected && !round.preview, onClick = claim)
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(worldPortraitArt(figure)), name, Modifier.size(76.dp))
                Column {
                    Text(if (round.preview) "Result preview" else "World complete", color = cardInk,
                        fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(name, color = cardInk, fontSize = 32.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column {
                Text(clockText(round.elapsed), color = cardInk, fontSize = 58.sp, fontWeight = FontWeight.Bold)
                Text("$WORLD_PICKUPS / $WORLD_PICKUPS ${infoOf(figure).collectible}", color = cardInk, fontSize = 22.sp)
                if (!round.preview) Text("+${round.reward()} coins", color = cardInk, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            if (collected) Text("Find this painting in your furniture collection.", color = cardInk,
                fontSize = 19.sp, lineHeight = 21.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ResultButton("Play again", false, onClick = restart)
                ResultButton("Return to room", false, onClick = back)
            }
        }
    }
}

@Composable
private fun ResultButton(label: String, primary: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(100.dp), modifier = Modifier.height(52.dp).then(if (enabled) Modifier.spatialHoverEffect() else Modifier),
        colors = ButtonDefaults.buttonColors(containerColor = if (primary) cardInk else cardSecondary,
            contentColor = if (primary) cardSurface else cardInk)) {
        Text(label, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
    }
}
