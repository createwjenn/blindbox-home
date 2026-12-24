package com.jenn.blindboxworld.content

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Color4
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import kotlinx.coroutines.awaitCancellation
import kotlin.math.atan2

internal const val PICKER_WIDTH_DP = 832
internal const val PICKER_WIDTH_METERS = 1.30f
internal const val PICKER_DISTANCE = 1.36f
private const val CARD_WIDTH = 189
private const val CARD_GAP = 12
private const val PANE_HEIGHT = 408
private const val PANE_PADDING_Y = 18
private const val HEADER_HEIGHT = 48
private const val HEADER_GAP = 12
private const val CARD_HEIGHT = 264
private const val PODIUM_CENTER = .73f
internal val collectionPanel = Color.White
internal val collectionTile = cardSecondary
internal val collectionCaption = Color.Black.copy(alpha = .10f)

@Composable
internal fun CollectiblePicker(
    ownedIds: List<String>, displayed: String?, page: Int,
    onPage: (Int) -> Unit, onSelect: (String) -> Unit, onClose: () -> Unit,
) {
    val pageCount = (ownedIds.size + 3) / 4
    val visible = ownedIds.drop(page * 4).take(4)
    val across = ownedIds.size.coerceIn(2, 4)
    val pane = RoundedCornerShape(28.dp)
    Box(Modifier.width(PICKER_WIDTH_DP.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.width((40 + across * CARD_WIDTH + (across - 1) * CARD_GAP).dp)
            .height(PANE_HEIGHT.dp).clip(pane)
            .background(collectionPanel)
            .padding(horizontal = 20.dp, vertical = PANE_PADDING_Y.dp)) {
            Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Change collectible", fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Color.Black,
                    modifier = Modifier.weight(1f), maxLines = 1)
                if (pageCount > 1) {
                    PageArrow(false, page > 0) { onPage(page - 1) }
                    Text("${page + 1} / $pageCount", fontSize = 17.sp, color = Color.Black,
                        modifier = Modifier.padding(horizontal = 8.dp))
                    PageArrow(true, page + 1 < pageCount) { onPage(page + 1) }
                    Spacer(Modifier.width(14.dp))
                }
                Button(onClick = onClose, modifier = Modifier.height(42.dp).spatialHoverEffect(),
                    colors = ButtonDefaults.buttonColors(containerColor = collectionTile, contentColor = Color.Black)) {
                    Text("Close", fontSize = 17.sp)
                }
            }
            Spacer(Modifier.height(HEADER_GAP.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CARD_GAP.dp, Alignment.CenterHorizontally)) {
                visible.forEach { id ->
                    key(id) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            FigureCard(id, id == displayed) { onSelect(id) }
                            if (id == displayed) {
                                Box(Modifier.size(CARD_WIDTH.dp, 44.dp), contentAlignment = Alignment.Center) {
                                    Text("On display", color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                }
                            } else {
                                Button(onClick = { onSelect(id) }, modifier = Modifier.size(CARD_WIDTH.dp, 44.dp).spatialHoverEffect()
                                    .semantics { contentDescription = "Display ${nameOf(id)}" },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color.Black, contentColor = Color.White)) {
                                    Text("Display", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PageArrow(forward: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val description = if (forward) "Next page" else "Previous page"
    Button(onClick = onClick, enabled = enabled,
        modifier = Modifier.height(42.dp).then(if (enabled) Modifier.spatialHoverEffect() else Modifier).semantics { contentDescription = description },
        colors = ButtonDefaults.buttonColors(containerColor = collectionTile, contentColor = Color.Black)) {
        Canvas(Modifier.size(19.dp)) {
            val x = if (forward) .35f else .65f
            val tip = Offset(size.width * (1f - x), size.height * .5f)
            val color = if (enabled) Color.Black else Color.Gray
            drawLine(color, Offset(size.width * x, size.height * .16f), tip, 2.6.dp.toPx(), StrokeCap.Round)
            drawLine(color, tip, Offset(size.width * x, size.height * .84f), 2.6.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun FigureCard(id: String, active: Boolean, select: () -> Unit) {
    val shape = RoundedCornerShape(19.dp)
    Box(Modifier.size(CARD_WIDTH.dp, CARD_HEIGHT.dp).clip(shape)
        .background(collectionTile)
        .spatialHoverEffect()
        .selectable(selected = active, role = Role.Button, onClick = select)
        .semantics(mergeDescendants = true) {
            contentDescription = nameOf(id)
            stateDescription = if (active) "On display" else "Owned"
        }) {
        Canvas(Modifier.fillMaxSize()) {
            drawOval(collectionCaption, Offset(size.width * .11f, size.height * .703f),
                Size(size.width * .78f, size.height * .078f))
            drawOval(Color.White, Offset(size.width * .14f, size.height * (PODIUM_CENTER - .034f)),
                Size(size.width * .72f, size.height * .068f))
        }
        Row(Modifier.align(Alignment.TopCenter).padding(top = 11.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(if (active) "✓  On display" else infoOf(id).rarity.label,
                color = if (active) Color.White else Color.Black, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.background(if (active) Color.Black else Color.White, RoundedCornerShape(20.dp))
                    .padding(horizontal = 11.dp, vertical = 4.dp))
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(54.dp).background(collectionCaption).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center) {
            Text(nameOf(id), fontSize = 20.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, color = Color.Black,
                maxLines = 2, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun CollectiblePickerPreview(foreground: RoomHudForeground?, ids: List<String>, outfits: Map<String, Set<String>>) {
    LaunchedEffect(foreground, ids, outfits) {
        if (foreground == null || ids.isEmpty()) return@LaunchedEffect
        val group = Entity().apply { components.set(TransformComponent()) }
        var previewLight: Entity? = null
        try {
            val units = PICKER_WIDTH_METERS / PICKER_WIDTH_DP
            val panelCenter = (PANE_HEIGHT + MENU_CLOSE_SIZE + MENU_CLOSE_GAP) * .5f
            val podiumY = panelCenter - MENU_CLOSE_SIZE - MENU_CLOSE_GAP - PANE_PADDING_Y -
                HEADER_HEIGHT - HEADER_GAP - CARD_HEIGHT * PODIUM_CENTER
            group.place(0f, 0f, -PICKER_DISTANCE)
            val lamp = Entity().apply {
                components.set(TransformComponent())
                components.set(PointLightComponent(Color4(1f, .95f, .88f, 1f), 30f, 1.25f))
                place(-.10f, .38f, .42f)
            }
            group.addChild(lamp)
            foreground.addPreviewLight(lamp, 30f)
            previewLight = lamp
            foreground.collectionAnchor.addChild(group)
            ids.forEachIndexed { index, id ->
                val x = (index - (ids.size - 1) / 2f) * (CARD_WIDTH + CARD_GAP) * units
                val model = loadDressedFigure(id, outfits[id].orEmpty())
                foreground.sortPreview(model)
                val podium = Vector3(x, podiumY * units, 0f)
                val eye = Vector3(0f, 0f, PICKER_DISTANCE)
                val yaw = Math.toDegrees(atan2(eye.x - x, eye.z).toDouble()).toFloat()
                val slot = wearableHolder()
                group.addChild(slot)
                slot.addChild(model)
                model.place(0f, 0f, 0f, yaw = yaw)
                val bounds = model.getVisualBounds(slot, recursive = true, enabledOnly = false)
                if (!bounds.isEmpty()) {
                    val size = bounds.size
                    val scale = minOf(146f * units / size.y, (CARD_WIDTH - 28) * units / size.x)
                    // Bring the whole mesh in front of the panel along the eye-to-podium ray.
                    val offset = size.z * scale * .5f + .004f
                    val t = eye.z / (eye.z + offset)
                    val foot = Vector3.lerp(eye, podium, t)
                    val fit = scale * t
                    slot.place(foot.x - bounds.center.x * fit, foot.y - (bounds.center.y - size.y * .5f) * fit,
                        foot.z - bounds.center.z * fit, fit)
                } else slot.place(x, podium.y, .08f, 139f * units)
            }
            awaitCancellation()
        } finally {
            previewLight?.let(foreground::removePreviewLight)
            group.releaseScene()
        }
    }
}
