package com.jenn.blindboxworld.content

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jenn.blindboxworld.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect

@Composable
internal fun RoomShopIcon(onClick: () -> Unit) {
    Image(painterResource(R.drawable.room_shop), "Open shop",
        modifier=Modifier.size(92.dp).spatialHoverEffect().clickable(role=Role.Button,onClick=onClick),
        contentScale=ContentScale.Fit)
}

@Composable
private fun ShopControl(label: String, selected: Boolean = false, enabled: Boolean = true, click: () -> Unit) {
    Button(onClick = click, enabled = enabled, modifier = Modifier.height(43.dp).spatialHoverEffect(),
        shape = RoundedCornerShape(100.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Color.Black else cardSecondary,
            contentColor = if (selected) Color.White else Color.Black,
        )) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

internal enum class LibrarySection(val title: String) {
    FURNITURE("Furniture"), ART("Art"), ACCESSORIES("Accessories")
}

// Owned by the showroom so the same tab and page survive a trip to a product.
internal class CataloguePosition(art: Boolean = false) {
    var section by mutableStateOf(if (art) LibrarySection.ART else LibrarySection.FURNITURE)
        private set
    var page by mutableIntStateOf(0)
    fun show(tab: LibrarySection) {
        if (tab != section) { section = tab; page = 0 }
    }
}

private const val LIBRARY_COLUMNS = 4
private const val LIBRARY_ROWS = 2
private const val LIBRARY_PAGE_SIZE = LIBRARY_COLUMNS * LIBRARY_ROWS

@Composable
internal fun RoomLibrary(
    furnishing: RoomFurnishing,
    balance: Int,
    unlockedAccessories: Set<String>,
    onTryAccessory: ((Accessory) -> Unit)?,
    onClose: () -> Unit,
    catalogue: CataloguePosition? = null,
    notice: String? = null,
    onSelect: (String) -> Unit,
) {
    val swapping = furnishing.swapSource != null
    val position = catalogue ?: remember(swapping) { CataloguePosition(art = swapping) }
    val section = position.section
    var swapError by remember(furnishing.swapSource) { mutableStateOf(false) }
    var itemNotice by remember { mutableStateOf<String?>(null) }
    val page = position.page
    val decor = when (section) {
        LibrarySection.FURNITURE -> furnishing.catalogue.filter { it.category != "frame" } + loftPieces.filter { it.movable && !it.wall }
        LibrarySection.ART -> if (swapping) {
            furnishing.swapChoices
        } else furnishing.artLibrary
        LibrarySection.ACCESSORIES -> emptyList()
    }
    val accessories = remember(unlockedAccessories) { ACCESSORIES.sortedBy { it.id !in unlockedAccessories } }
    val isWardrobe = section == LibrarySection.ACCESSORIES
    val count = if (isWardrobe) accessories.size else decor.size
    val pages = ((count + LIBRARY_PAGE_SIZE - 1) / LIBRARY_PAGE_SIZE).coerceAtLeast(1)
    val shape = RoundedCornerShape(30.dp)

    Column(Modifier.width(PICKER_WIDTH_DP.dp).clip(shape)
        .background(Color.White).padding(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (swapping) "Swap artwork" else if (catalogue != null) "Full catalogue" else "Shop", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 28.sp, modifier = Modifier.weight(1f))
            Row(Modifier.padding(end = 15.dp).semantics(mergeDescendants = true) {
                contentDescription = "$balance ${if (balance == 1) "coin" else "coins"}"
            }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("$balance", color = Color.Black, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Image(painterResource(R.drawable.shop_coin), null, modifier = Modifier.size(30.dp))
            }
            ShopControl("Close", click = onClose)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (swapping) Text(when {
                count == 0 -> "Collect or buy another artwork to swap."
                swapError -> "This artwork needs more wall space."
                else -> "Choose artwork for this spot."
            }, color = Color.Black, fontSize = 18.sp)
            else for (tab in LibrarySection.values()) {
                ShopControl(tab.title, selected = section == tab) { position.show(tab); itemNotice = null }
            }
            Spacer(Modifier.weight(1f))
            ShopControl("Previous", enabled = page > 0) { position.page-- }
            Text("${page + 1} / $pages", fontSize = 16.sp, color = Color.Black)
            ShopControl("Next", enabled = page + 1 < pages) { position.page++ }
        }
        (notice ?: itemNotice)?.let { Text(it, color = Color.Black, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(LIBRARY_ROWS) { row ->
                Row(Modifier.fillMaxWidth().height(158.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(LIBRARY_COLUMNS) { column ->
                        val index = page * LIBRARY_PAGE_SIZE + row * LIBRARY_COLUMNS + column
                        val cell = Modifier.weight(1f).fillMaxHeight()
                        if (index >= count) {
                            Spacer(cell)
                        } else if (isWardrobe) {
                            val accessory = accessories[index]
                            val owned = accessory.id in unlockedAccessories
                            val action = if (owned) onTryAccessory else null
                            val label = when {
                                !owned -> "Locked · Gumball"
                                action != null -> "Owned · Try on"
                                else -> "Owned"
                            }
                            LibraryTile(accessory.name, accessory.thumbnail, label, !owned, cell,
                                onClick = action?.let { open -> { open(accessory) } })
                        } else if (catalogue != null) {
                            val item = decor[index]
                            LibraryTile(item.title, item.thumbnail, "View product", false, cell,
                                preview = true, onClick = { onSelect(item.id) })
                        } else {
                            val item = decor[index]
                            val owned = furnishing.ownedCopies(item).isNotEmpty()
                            val painting = item.category == "art" && item.id !in furnishing.sold
                            val locked = !owned && (painting || balance < furnishing.buyPrice(item))
                            val fits = !swapping || furnishing.canSwapArt(item.id)
                            val label = when {
                                !fits -> "Needs more space"
                                locked && painting -> "Locked · Win world"
                                locked -> "Locked · ${furnishing.buyPrice(item)} coins"
                                swapping -> "Swap here"
                                owned && item.category != "art" -> "View item · Owned"
                                item.id in furnishing.placedIds -> "Move item"
                                owned && painting -> "Hang painting"
                                owned && item.category == "frame" -> "Hang frame"
                                owned -> "Place item"
                                else -> "Buy · ${furnishing.buyPrice(item)} coins"
                            }
                            LibraryTile(item.title, item.thumbnail, label, locked || !fits, cell,
                                onClick = {
                                    if (!fits) swapError = true
                                    else if (locked) itemNotice = if (painting) "Win this world to unlock its painting."
                                        else "${item.title}: needs ${furnishing.buyPrice(item)} coins. You have $balance (${furnishing.buyPrice(item) - balance} more needed)."
                                    else { itemNotice = null; if (swapping) swapError = !furnishing.swapArt(item.id) else onSelect(item.id) }
                                })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryTile(
    title: String,
    thumbnail: Int,
    label: String,
    locked: Boolean,
    modifier: Modifier,
    preview: Boolean = false,
    onClick: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.clip(shape).background(if (preview) cardSecondary.copy(alpha = .35f) else cardSecondary)
        .then(if (onClick != null) Modifier.spatialHoverEffect() else Modifier)
        .clickable(enabled = onClick != null, role = Role.Button) { onClick?.invoke() }
        .semantics(mergeDescendants = true) { contentDescription = "$title, $label" }
        .padding(7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (thumbnail == 0) Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Text("Loft original", color = Color.Black, fontSize = 18.sp)
        } else Image(painterResource(thumbnail), null, modifier = Modifier.fillMaxWidth().weight(1f)
            .alpha(if (locked) .70f else 1f), contentScale = ContentScale.Fit)
        Box(Modifier.height(34.dp), contentAlignment = Alignment.Center) {
            Text(title, fontSize = 15.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold,
                color = Color.Black, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val fill = when { preview -> cardSecondary; locked -> Color.LightGray; else -> Color.Black }
        val ink = when { preview -> Color.Black; locked -> Color.DarkGray; else -> Color.White }
        Box(Modifier.fillMaxWidth().height(if (preview) 36.dp else 28.dp).background(fill,
            RoundedCornerShape(100.dp)), contentAlignment = Alignment.Center) {
            Text(label, fontSize = if (preview) 16.sp else 14.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 1)
        }
    }
}
