package com.jenn.blindboxworld.content

import com.jenn.blindboxworld.R
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

internal data class Furnishing(
    val id: String, val title: String, val width: Float, val height: Float, val depth: Float,
    val origin: RoomSpot? = null, val wall: Boolean = false, val tabletop: Boolean = false,
    val price: Int = 0, val thumbnail: Int = 0, val category: String = "", val baseYaw: Float = 0f,
) {
    val modelId get() = id.substringBefore('#')
    val movable get() = modelId !in roomStations && modelId != "piggy-bank"
    val swappableArt get() = category in setOf("frame", "art") || modelId in setOf("ochre-canvas", "unboxing-print", "slop-print", "capybara-print")
    // Distance from the model pivot to its mounting face, measured along local -Z.
    val mountingDepth get() = when {
        modelId == "ochre-canvas" -> .077f
        modelId in setOf("unboxing-print", "slop-print", "capybara-print") -> .027f
        category == "art" -> .029f
        modelId == "ref02_02" -> .021f
        modelId in setOf("petite_maple_frame", "gallery_oak_frame", "salon_gilt_frame") -> .023f
        else -> depth / 2
    }
    val blocksWalk get() = !wall && modelId != "wool-rug" && category != "rug"
    val family get() = when {
        modelId == "chair" || modelId.startsWith("chair-") -> "chair"
        modelId in setOf("mushroom","arc-lamp","table-globe","sofa-lamp","orb") -> "lamp"
        modelId in setOf("coffee-table","dining-table") -> "table"
        modelId in setOf("console","sideboard","ref06_17") -> "shelf"
        modelId.startsWith("laurel-") -> "plant"
        modelId in setOf("ottoman","ref03_07","ref06_22") -> "pouf"
        modelId == "wool-rug" -> "rug"
        swappableArt || modelId == "convex-mirror" -> "frame"
        else -> category.ifEmpty { modelId }
    }
    val asset get() = if (modelId.startsWith("art:")) "furniture/painting_${modelId.removePrefix("art:").replace('-', '_')}.glb"
                      else "furniture/$modelId.glb"
}

private fun built(id: String, title: String, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float,
                  wall: Boolean = false, tabletop: Boolean = false, yaw: Float = 0f, thumbnail: Int = 0) =
    Furnishing(id,title,w,h,d,RoomSpot(x,y,z),wall,tabletop,baseYaw = yaw, thumbnail = thumbnail)

internal val loftPieces = listOf(
    built("stand","Display stand",0f,0f,-1.7f,.56f,1.21f,.56f),
    built("machine","Gumball machine",GACHA_X,0f,GACHA_Z,1.12f,1.83f,1.12f),
    built("record-player","Record player",-.55f,.905f,-4.12f,.46f,.40f,.37f,tabletop=true),
    built("console","Listening shelf",0f,0f,-4.12f,3f,.905f,.44f),
    built("vinyl-rack","Record rack",.65f,.905f,-4.12f,1.17f,.32f,.31f,tabletop=true),
    built("mushroom","Mushroom lamp",-1.18f,.905f,-4.12f,.21f,.38f,.21f,tabletop=true),
    built("speaker-left","Speaker with monstera",-1.95f,0f,-4.15f,.32f,1.18f,.38f),
    built("speaker-right","Walnut speaker",1.95f,0f,-4.15f,.32f,.64f,.38f),
    built("arc-lamp","Arc lamp",-2.75f,0f,-3.95f,.40f,1.99f,.40f),
    built("sofa","Channel sofa",2.14f,0f,-1.69f,3.06f,.83f,1.09f),
    built("wool-rug","Loop wool rug",1.80f,0f,-.67f,4.48f,.03f,2.76f),
    built("coffee-table","Glass coffee table",2.10f,0f,-.33f,1.57f,.50f,.69f),
    built("piggy-bank","Piggy bank",2.08f,.412f,-.27f,.22f,.22f,.34f,tabletop=true),
    built("chair","Window lounge chair",-3.22f,0f,.58f,.71f,.90f,.82f),
    built("ottoman","Leather footstool",-3.09f,0f,1.54f,.49f,.33f,.42f),
    built("sideboard","Window sideboard",-3.84f,0f,-1.38f,.52f,.62f,2.35f),
    built("table-globe","Opaline table lamp",-3.68f,.62f,-1.53f,.32f,.35f,.32f,tabletop=true),
    built("sofa-lamp","Walnut floor lamp",3.64f,0f,-2.48f,.41f,1.16f,.41f),
    built("orb","Amber floor globe",3.66f,0f,1.72f,.49f,.54f,.49f),
    built("laurel-left","Window laurel",-3.72f,0f,2.63f,.38f,1.26f,.38f),
    built("laurel-right","Gallery laurel",3.72f,0f,-3.55f,.38f,1.39f,.38f),
    built("dining-table","Walnut dining table",1.16f,0f,3.27f,2.10f,1.16f,1f),
    built("chair-a","Dining chair",.61f,0f,2.61f,.45f,.83f,.44f),
    built("chair-b","Dining chair",1.71f,0f,2.61f,.45f,.83f,.44f),
    built("chair-c","Dining chair",.61f,0f,3.93f,.45f,.83f,.44f),
    built("chair-d","Dining chair",1.71f,0f,3.93f,.45f,.83f,.44f),
    built("ochre-canvas","Earth study in ochre",4.18f,1.88f,-1.48f,1.28f,1.53f,.08f,wall=true,yaw=-90f,thumbnail=R.drawable.loft_ochre_canvas),
    built("unboxing-print","Unboxing print",-.62f,1.47f,-4.36f,.67f,.91f,.04f,wall=true,thumbnail=R.drawable.loft_unboxing_print),
    built("slop-print","Slop print",.92f,1.98f,-4.36f,.71f,.99f,.04f,wall=true,thumbnail=R.drawable.loft_slop_print),
    built("capybara-print","Capybara print",.10f,2.48f,-4.36f,.45f,.55f,.04f,wall=true,thumbnail=R.drawable.loft_capybara_print),
    built("calendar","Wall calendar",2.25f,1.32f,-4.38f,.36f,.57f,.03f,wall=true),
    built("convex-mirror","Convex mirror",-1.72f,2.58f,-4.35f,.43f,.43f,.09f,wall=true)
)

internal data class DecorPose(val at: RoomSpot, val yaw: Float = 0f, val support: String = "", val wallTurns: Int = 0) {
    fun widthOf(i: Furnishing) = if (swapsAxes(i)) i.depth else i.width
    fun depthOf(i: Furnishing) = if (swapsAxes(i)) i.width else i.depth
    private fun swapsAxes(i: Furnishing) = !i.wall && kotlin.math.round(yaw / 90f).toInt() % 2 != 0
    fun wallWidth(i: Furnishing) = if (wallTurns % 2 == 0) i.width else i.height
    fun wallHeight(i: Furnishing) = if (wallTurns % 2 == 0) i.height else i.width
    fun carryPoint(point: RoomSpot, to: DecorPose): RoomSpot {
        val (x,z) = rotY(point.x-at.x, point.z-at.z, to.yaw-yaw)
        return RoomSpot(to.at.x+x, to.at.y+point.y-at.y, to.at.z+z)
    }
    fun encode() = "${at.encode()}|$yaw|$support|$wallTurns"
    companion object {
        fun decode(value: String?): DecorPose? {
            val parts = value?.split('|') ?: return null
            val xyz = parts[0].split(',').map { it.toFloatOrNull() ?: return null }
            if (xyz.size != 3 || xyz.any { !it.isFinite() } || abs(xyz[0])>4.4f || xyz[1] !in 0f..4.24f || abs(xyz[2])>4.45f) return null
            val yaw = parts.getOrNull(1)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
            return DecorPose(RoomSpot(xyz[0],xyz[1],xyz[2]),yaw,parts.getOrNull(2).orEmpty(), parts.getOrNull(3)?.toIntOrNull()?.mod(4) ?: 0)
        }
    }
}
internal data class DecorTarget(val pose: DecorPose, val allowed: Boolean)

private fun furnitureCatalogue(context: Context): List<Furnishing> =
    context.assets.open("furniture/catalogue.json").bufferedReader().use { reader ->
        val rows = JSONArray(reader.readText())
        (0 until rows.length()).map { index ->
            val row = rows.getJSONArray(index)
            val id = row.getString(0)
            val kind = row.getString(2)
            Furnishing(id,row.getString(1),row.getDouble(5).toFloat(),row.getDouble(6).toFloat(),row.getDouble(7).toFloat(),
                wall=kind=="frame",tabletop=(kind in listOf("vase","sculpt","plant") || kind=="lamp" && row.getDouble(6)<1.0),price=row.getInt(4),
                thumbnail=context.resources.getIdentifier("room_$id","drawable",context.packageName),category=kind)
        }
    }
internal class RoomFurnishing(val catalogue: List<Furnishing>, private val prefs: SharedPreferences) {
    constructor(context: Context, prefs: SharedPreferences) : this(furnitureCatalogue(context), prefs)

    val artworks = FIGURE_IDS.map { Furnishing("art:$it", "${nameOf(it)} painting", .46f,.775f,.045f,
        wall=true, thumbnail=worldPaintingArt(it), category="art") }
    private val products = (loftPieces + catalogue + artworks).associateBy { it.id }
    var purchased by mutableStateOf(prefs.getStringSet("roomFurniture",emptySet()).orEmpty().toSet())
        private set
    var pieces by mutableStateOf(products + purchased.filter { '#' in it }.mapNotNull { id ->
        products[id.substringBefore('#')]?.copy(id = id, origin = null)?.let { id to it }
    }.toMap())
        private set
    var framedArtwork by mutableStateOf(purchased.mapNotNull { id ->
        prefs.getString("frameArtwork.$id", null)?.takeIf { (products[it]?.thumbnail ?: 0) != 0 }?.let { id to it }
    }.toMap())
        private set

    fun ownedCopies(item: Furnishing) = pieces.values.filter { it.modelId == item.modelId && own(it.id) }

    var saved by mutableStateOf(pieces.keys.mapNotNull { id -> DecorPose.decode(prefs.getString("decor.$id",null))?.let { id to it } }.toMap())
        private set
    var shopOpen by mutableStateOf(false)
        private set
    var selected by mutableStateOf<String?>(null)
    var carrying by mutableStateOf<String?>(null)
        private set
    var quarterTurns by mutableStateOf(0)
        private set
    var replacement by mutableStateOf<String?>(null)
        private set
    // A preview is a location, never a pending write. Rotation may reorder the legal sites.
    var preview by mutableStateOf<DecorPose?>(null)
        private set
    var target by mutableStateOf<DecorTarget?>(null)
        private set
    private var storedOriginals by mutableStateOf(prefs.getStringSet("storedRoomArt", emptySet()).orEmpty().toSet())
    var swapSource by mutableStateOf<String?>(null)
        private set
    var sold by mutableStateOf(prefs.getStringSet("soldRoomDecor", emptySet()).orEmpty().toSet())
        private set
    val storedPieces get() = loftPieces.filter { it.id in storedOriginals && it.id !in sold }
    val storedArtwork get() = storedPieces.filter { it.wall }
    fun buyPrice(item: Furnishing) = item.price.takeIf { it > 0 } ?: if (item.category == "art") 6 else 12
    fun salePrice(item: Furnishing) = max(1, buyPrice(item) / 2)
    fun sell(id: String, balance: Int, returnedFigures: Set<String>, onBalance: (Int) -> Unit): Boolean {
        val item = pieces[id] ?: return false
        if (!item.movable || id !in placedIds || carrying != null) return false
        val next = balance + salePrice(item)
        val stock = if (id == item.modelId) sold + id else sold
        val stored = storedOriginals.toMutableSet()
        val remaining = saved.toMutableMap()
        val edit = prefs.edit().remove("decor.$id").remove("firstDecor.$id").remove("frameArtwork.$id")
        remaining.remove(id)
        for (child in placedIds.filter { pose(it).support == id }) {
            if (!pieces.getValue(child).movable) {
                val fixed = pose(child).copy(support = "")
                remaining[child] = fixed
                edit.putString("decor.$child",fixed.encode())
            } else {
                remaining.remove(child)
                if (pieces.getValue(child).origin != null) stored.add(child)
                edit.remove("decor.$child")
            }
        }
        returnedFigures.forEach { edit.remove("placement.$it") }
        edit.putStringSet("soldRoomDecor", stock).putStringSet("storedRoomArt",stored)
            .putStringSet("roomFurniture", purchased - id).putInt("coins", next).apply()
        storedOriginals = stored
        sold = stock
        purchased = purchased - id
        framedArtwork = framedArtwork - id
        if (id != item.modelId) pieces = pieces - id
        saved = remaining
        selected = null
        onBalance(next)
        return true
    }
    // Hit testing, signs and furniture share this snapshot until the inventory changes.
    val placedIds by derivedStateOf {
        (loftPieces.map { it.id } + saved.keys).distinct().filterNot { it in storedOriginals || it in sold }
    }
    fun openArtSwap(id: String) {
        if (carrying != null || id !in placedIds || pieces[id]?.swappableArt != true) return
        swapSource = id
        selected = null
        shopOpen = true
    }
    private var lastSwappedOut by mutableStateOf(prefs.getString("lastSwappedOutArt", null))
    val artLibrary get() = (loftPieces.filter { it.swappableArt } + catalogue.filter { it.category == "frame" } +
        artworks + loftPieces.filter { it.wall && !it.swappableArt && it.movable })
        .sortedBy { it.id != lastSwappedOut }

    val swapChoices: List<Furnishing> get() {
        val hanging = placedIds.toSet()
        if (pieces[swapSource]?.category == "frame") return pieces.values.filter {
            it.swappableArt && it.category != "frame" && it.thumbnail != 0 && own(it.id) &&
                it.modelId != framedArtwork[swapSource]
        }.distinctBy { it.modelId }.sortedBy { it.modelId != lastSwappedOut }
        return pieces.values.filter { it.id != swapSource && it.swappableArt && own(it.id) }
            .sortedWith(compareBy({ it.id != lastSwappedOut }, { it.id in hanging }))
    }

    private fun mountedInSlot(art: Furnishing, previous: Furnishing): DecorPose {
        val slot = pose(previous.id)
        val (dx, dz) = rotY(0f, art.mountingDepth - previous.mountingDepth, slot.yaw)
        return slot.copy(at = slot.at.copy(x = slot.at.x + dx, z = slot.at.z + dz))
    }

    private fun swapDestination(replacement: String): DecorPose? {
        val source = swapSource ?: return null
        val next = pieces[replacement] ?: return null
        if (source !in placedIds || source == replacement || !next.swappableArt || !own(replacement)) return null
        if (pieces.getValue(source).category == "frame") {
            return pose(source).takeIf { next.category != "frame" && next.thumbnail != 0 && framedArtwork[source] != next.modelId }
        }
        return mountedInSlot(next, pieces.getValue(source)).takeIf { wallClear(next, it, setOf(source, replacement)) }
    }

    fun canSwapArt(replacement: String) = swapDestination(replacement) != null

    fun swapArt(replacement: String): Boolean {
        val source = swapSource ?: return false
        val destination = swapDestination(replacement) ?: return false
        val old = pieces.getValue(source)
        val next = pieces.getValue(replacement)
        if (old.category == "frame") {
            val previous = framedArtwork[source]
            prefs.edit().putString("frameArtwork.$source", next.modelId)
                .putString("lastSwappedOutArt", previous).apply()
            framedArtwork = framedArtwork + (source to next.modelId)
            lastSwappedOut = previous
            closeShop()
            return true
        }
        // If the outgoing frame fits the other slot, trade places. Otherwise keep it in the library.
        val former = if (replacement in placedIds) mountedInSlot(old, next).takeIf {
            wallClear(old, it, setOf(source, replacement)) && !wallOverlap(old, it, next, destination)
        } else null
        val originals = (storedOriginals - replacement).toMutableSet()
        val positions = saved.toMutableMap()
        positions[replacement] = destination
        val edit = prefs.edit().putString("decor.$replacement", destination.encode())
        if (next.origin == null && !prefs.contains("firstDecor.$replacement")) {
            edit.putString("firstDecor.$replacement", (saved[replacement] ?: destination).encode())
        }
        if (former != null) {
            positions[source] = former
            edit.putString("decor.$source", former.encode())
        } else {
            positions.remove(source)
            if (pieces.getValue(source).origin != null) originals.add(source)
            edit.remove("decor.$source")
        }
        edit.putStringSet("storedRoomArt", originals).putString("lastSwappedOutArt", source).apply()
        lastSwappedOut = source
        storedOriginals = originals
        saved = positions
        closeShop()
        selected = null
        return true
    }
    fun openShop() { if (carrying == null) { selected = null; shopOpen = true } }
    fun closeShop() { shopOpen = false; swapSource = null }
    fun earned(id: String) = id.removePrefix("art:") in prefs.getStringSet("worldPaintings",emptySet()).orEmpty()
    fun own(id: String) = id !in sold && (id in purchased || pieces[id]?.origin != null || id.startsWith("art:") && earned(id))

    fun purchaseCopy(id: String, balance: Int, onBalance: (Int) -> Unit) {
        val product = products[pieces[id]?.modelId] ?: return
        if (carrying != null || !product.movable || balance < buyPrice(product)) return
        if (!own(product.id)) {
            buyOrCarry(product.id, balance, onBalance)
            return
        }
        if (product.category == "art") return
        val copyId = "${product.id}#${java.util.UUID.randomUUID()}"
        val copy = product.copy(id = copyId, origin = null)
        pieces = pieces + (copyId to copy)
        buyOrCarry(copyId, balance, onBalance)
    }

    /** Coin debit and inventory grant share the same preferences transaction. */
    fun buyOrCarry(id: String, balance: Int, onBalance: (Int) -> Unit) {
        val item = pieces[id] ?: return
        if (carrying != null || !item.movable) return
        if (!own(id)) {
            val price = buyPrice(item)
            if ((item.price <= 0 && id == item.modelId && id !in sold) || balance < price) return
            val next = purchased + id
            val edit = prefs.edit().putInt("placementRefund.$id", if (id in sold) -price else price)
                .putInt("coins",balance-price).putStringSet("roomFurniture", next)
            if (item.origin != null) {
                storedOriginals = storedOriginals + id
                edit.putStringSet("storedRoomArt", storedOriginals)
            }
            sold = sold - id
            edit.putStringSet("soldRoomDecor", sold).apply()
            purchased = next
            onBalance(balance-price)
        }
        begin(id)
    }
    fun begin(id: String) {
        if (pieces[id]?.movable != true || !own(id) || carrying != null) return
        quarterTurns=0;replacement=null;preview=null;selected=null;shopOpen=false;target=null;carrying=id
    }
    // The signed receipt remembers whether a return must also restore a previously sold item.
    val returnAmount get() = carrying?.let { abs(prefs.getInt("placementRefund.$it", 0)) } ?: 0
    fun returnPurchase(balance: Int, onBalance: (Int) -> Unit): Boolean {
        val id = carrying ?: return false
        val receipt = prefs.getInt("placementRefund.$id", 0)
        if (receipt == 0 || id in placedIds) return false
        val nextBalance = balance + abs(receipt)
        val stock = purchased - id
        val previousSold = if (receipt < 0) sold + id else sold
        val stored = storedOriginals - id
        prefs.edit().remove("placementRefund.$id").putStringSet("roomFurniture", stock)
            .putStringSet("soldRoomDecor", previousSold).putStringSet("storedRoomArt", stored)
            .putInt("coins", nextBalance).apply()
        sold = previousSold
        storedOriginals = stored
        purchased = stock
        if (pieces[id]?.modelId != id) pieces = pieces - id
        cancel()
        onBalance(nextBalance)
        return true
    }
    fun cancel() {
        carrying?.let { if (prefs.contains("placementRefund.$it")) prefs.edit().remove("placementRefund.$it").apply() }
        carrying=null;target=null;selected=null;replacement=null;preview=null;quarterTurns=0 }

    fun rotate(step: Int) {
        if (carrying == null || step !in listOf(-1,1)) return
        quarterTurns = (quarterTurns + step).mod(4)
        preview = preview?.let { pose ->
            if (pieces[carrying]?.wall == true) pose.copy(wallTurns = (pose.wallTurns + step).mod(4))
            else pose.copy(yaw = (pose.yaw + step*90f).mod(360f))
        }
        target = null
    }

    fun oriented(item: Furnishing, base: DecorPose): DecorPose = if (item.wall)
        base.copy(wallTurns = (base.wallTurns + quarterTurns).mod(4))
    else base.copy(yaw = (base.yaw + 90f * quarterTurns).mod(360f))

    private fun figureFits(item: Furnishing, p: DecorPose, figures: Collection<RoomSpot>) = figures.none {
        abs(p.at.x-it.x)<p.widthOf(item)/2+.07f && abs(p.at.z-it.z)<p.depthOf(item)/2+.07f &&
            it.y < p.at.y+item.height && it.y+.2f > p.at.y
    }

    fun replacementPose(other: String, figures: Collection<RoomSpot>): DecorPose? {
        val item = pieces[carrying] ?: return null
        val old = pieces[other] ?: return null
        if (item.id in placedIds || other !in placedIds || !old.movable || item.family != old.family ||
            item.wall != old.wall || placedIds.any { pose(it).support == other }) return null
        if (surfaces().any { s -> s.id == other && figures.any { it.x in s.x && it.z in s.z && abs(it.y-s.y)<.03f } }) return null
        val dest = oriented(item, if (item.swappableArt && old.swappableArt) mountedInSlot(item, old) else pose(other))
        return dest.takeIf { if (item.wall) wallClear(item,it,setOf(other))
            else fitsAt(item,it,other) && figureFits(item,it,figures) }
    }

    fun chooseReplacement(other: String, figures: Collection<RoomSpot>): Boolean {
        if (replacementPose(other,figures) == null) return false
        replacement = other
        preview = null
        target = null
        return true
    }

    fun confirmReplacement(figures: Collection<RoomSpot>): Boolean {
        val id = carrying ?: return false
        val other = replacement ?: return false
        val next = replacementPose(other,figures) ?: return false
        val stored = (storedOriginals - id).let { if (pieces.getValue(other).origin != null) it + other else it }
        val edit = prefs.edit().remove("placementRefund.$id").remove("decor.$other").putString("decor.$id", next.encode())
        if (pieces.getValue(id).origin == null && !prefs.contains("firstDecor.$id")) edit.putString("firstDecor.$id",next.encode())
        edit.putStringSet("storedRoomArt",stored).apply()
        storedOriginals = stored
        saved = saved - other + (id to next)
        cancel()
        return true
    }

    fun inPlacePose(figures: Collection<RoomSpot>): DecorPose? {
        val item = pieces[carrying] ?: return null
        if (item.id !in placedIds || quarterTurns == 0) return null
        val next = oriented(item,pose(item.id))
        val otherFigures = figures.filterNot { f -> surfaces().any { it.id == item.id &&
            f.x in it.x && f.z in it.z && abs(f.y-it.y)<.03f } }
        return next.takeIf { if (item.wall) wallClear(item,it,setOf(item.id))
            else fitsAt(item,it,item.id) && figureFits(item,it,otherFigures) }
    }

    fun selectInPlace(figures: Collection<RoomSpot>): Boolean {
        val next = inPlacePose(figures) ?: return false
        target = DecorTarget(next,true)
        return true
    }
    private fun authored(id: String): DecorPose {
        val piece = pieces.getValue(id)
        if (id == "piggy-bank") {
            val table = pose("coffee-table")
            val (x, z) = rotY(-.02f, .06f, table.yaw)
            return DecorPose(RoomSpot(table.at.x + x, table.at.y + .412f, table.at.z + z),
                table.yaw - 30f, "coffee-table")
        }
        val support = when(id) {
            "record-player","vinyl-rack","mushroom" -> "console"
            "table-globe" -> "sideboard"
            else -> ""
        }
        return DecorPose(piece.origin ?: RoomSpot(0f,0f,0f), piece.baseYaw, support)
    }
    fun pose(id: String) = saved[id] ?: authored(id)
    fun spot(id: String) = pose(id).at
    fun hasRecordControls(id: String?) = id == "record-player" || id == "vinyl-rack" ||
        (id != null && pose("record-player").support == id)
    fun visualPose(id: String) = if (id == carrying && preview == null && quarterTurns != 0) oriented(pieces.getValue(id), pose(id)) else pose(id)
    fun visibleAtAim(id: String) = id in placedIds
    fun visualSpot(id: String)=visualPose(id).at
    fun putDown(alsoPersist:(SharedPreferences.Editor,RoomSpot,RoomSpot)->Unit = { _,_,_ -> }): Boolean {
        val id=carrying ?: return false
        val next=target?.takeIf { it.allowed }?.pose ?: return false
        val before=pose(id);val moved=mutableMapOf(id to next)
        // Resting accessories travel with their supporting furniture until individually lifted.
        for (other in placedIds) if (other!=id && pose(other).support==id) {
            val o=pose(other)
            moved[other]=if (!pieces.getValue(other).movable) o.copy(support="") else o.copy(at=before.carryPoint(o.at,next), yaw=o.yaw+next.yaw-before.yaw)
        }
        // The fixed stations stay in the room when their supporting furniture moves.
        // Bring them back onto the original surface when it returns, removing the temporary base.
        if (pieces.getValue(id).origin != null && next == authored(id)) {
            val fixed = fixedStationOn(id)
            if (fixed != null && needsBase(fixed)) moved[fixed] = pose(fixed).copy(support=id)
        }
        val edit=prefs.edit().remove("placementRefund.$id")
        if (pieces.getValue(id).origin == null && !prefs.contains("firstDecor.$id"))
            edit.putString("firstDecor.$id", (saved[id] ?: next).encode())
        moved.forEach { (k,v)->edit.putString("decor.$k",v.encode()) }
        if (id in storedOriginals) {
            storedOriginals = storedOriginals - id
            edit.putStringSet("storedRoomArt", storedOriginals)
        }
        alsoPersist(edit,before.at,next.at)
        edit.apply()
        saved=saved+moved;cancel();return true
    }
    private fun fixedStationOn(id: String) = when (id) {
        "coffee-table" -> "piggy-bank"
        "console" -> "record-player"
        else -> null
    }
    fun needsBase(id: String) = id in listOf("record-player","piggy-bank") &&
        pose(id).support.isEmpty() && spot(id).y > .06f

    fun obstacles() = placedIds.mapNotNull { id ->
        val i=pieces.getValue(id);val p=spot(id)
        if (!i.blocksWalk || p.y>.56f) null
        else FloorObstacle(p.x,p.z,pose(id).widthOf(i),pose(id).depthOf(i))
    }
    fun shelfSpot(occupied: Collection<RoomSpot>): RoomSpot? {
        val shelf = pose("console")
        return SHELF_SLOTS.asSequence()
            .map { authored("console").carryPoint(RoomSpot(it.x,it.y,it.z),shelf) }
            .firstOrNull { slot ->
                occupied.none { abs(it.x-slot.x)<.15f && abs(it.y-slot.y)<.11f && abs(it.z-slot.z)<.14f } &&
                    placedIds.none { other ->
                        if (other=="console") false else {
                            val item=pieces.getValue(other)
                            val p=spot(other)
                            !item.wall && p.y+item.height>slot.y+.015f && p.y<slot.y+.12f &&
                                abs(slot.x-p.x)<pose(other).widthOf(item)*.5f+.055f && abs(slot.z-p.z)<pose(other).depthOf(item)*.5f+.055f
                        }
                    }
            }
    }
    // A location search checks hundreds of candidate poses against the same room.
    // Rebuild the supporting surfaces and collision geometry only after a layout change.
    private val placedSurfaces by derivedStateOf { buildSurfaces() }
    fun surfaces(): List<PlacementSurface> = placedSurfaces
    private fun buildSurfaces() = placedIds.flatMap { id ->
        val p=spot(id);val i=pieces.getValue(id)
        val heights=when(i.modelId) {
            "console" -> listOf(.905f,.416f,.106f)
            "coffee-table" -> listOf(.412f)
            "dining-table" -> listOf(.785f)
            "sideboard" -> listOf(.621f)
            "chair" -> listOf(.431f)
            "ottoman" -> listOf(.331f)
            else -> if (i.category=="table" || i.category=="shelf") listOf(i.height) else emptyList()
        }
        val w=pose(id).widthOf(i)*.48f; val d=pose(id).depthOf(i)*.48f
        heights.map { PlacementSurface((p.x-w)..(p.x+w),(p.z-d)..(p.z+d),p.y+it,id) }
    }
    fun placementCue(id: String, pose: DecorPose): String {
        pieces[pose.support]?.let { return "On ${it.title}" }
        val nearest = placedIds.asSequence().filter { it != id && pieces[it]?.wall == false && !pieces.getValue(it).tabletop }
            .minByOrNull { hypot(spot(it).x - pose.at.x, spot(it).z - pose.at.z) }
        return nearest?.let { "Near ${pieces.getValue(it).title}" } ?: "Open space"
    }

    fun placementOptions(id: String, figures: Collection<RoomSpot>): List<DecorPose> {
        val item = pieces.getValue(id)
        if (!item.movable) return emptyList()
        val candidates = mutableListOf<DecorPose>()
        if (item.wall) {
            for (y in listOf(1.55f, 2.2f, 1.05f)) for (i in -7..7) {
                val u = i * .5f
                candidates += DecorPose(RoomSpot(4.28f-item.depth/2, y, u), -90f)
                candidates += DecorPose(RoomSpot(u, y, -4.39f+item.depth/2))
                candidates += DecorPose(RoomSpot(u, y, 4.39f-item.depth/2), 180f)
            }
        } else {
            if (item.tabletop) for (s in surfaces().filter { it.id != id && it.y >= .38f && pieces[it.id]?.modelId !in listOf("chair", "ottoman") }) {
                for (u in listOf(.5f,.2f,.8f)) for (v in listOf(.5f,.25f,.75f))
                    candidates += DecorPose(RoomSpot(s.x.start+(s.x.endInclusive-s.x.start)*u, s.y,
                        s.z.start+(s.z.endInclusive-s.z.start)*v), support=s.id)
            }
            val floor = mutableListOf<DecorPose>()
            for (i in -10..10) for (j in -10..10)
                floor += DecorPose(RoomSpot(i*.38f,.002f,j*.38f))
            val table = spot("coffee-table")
            val dining = spot("dining-table")
            val anchors = listOf(FloorPoint(table.x,table.z+1.35f),FloorPoint(table.x-1.9f,table.z+.20f),
                FloorPoint(-1.55f,1.3f),FloorPoint(dining.x-1.9f,dining.z-.25f))
            candidates += floor.sortedBy { p -> anchors.minOf { hypot(p.at.x-it.x,p.at.z-it.z) } }

        }
        val legal = mutableListOf<DecorPose>()
        val originalPose = pose(id)
        val original = originalPose.at
        val alreadyPlaced = id in placedIds
        val seating = item.family in listOf("chair","pouf")
        val sofa = pose("sofa")
        val bufferedSeat = if (seating) item.copy(width=item.width+.20f,depth=item.depth+.20f) else null
        for (candidate in candidates) {
            val p = oriented(item, if (item.wall) candidate.copy(wallTurns=originalPose.wallTurns)
                else candidate.copy(yaw=originalPose.yaw))
            val a = p.at
            if (alreadyPlaced && hypot(a.x-original.x,a.z-original.z)<.35f && abs(a.y-original.y)<.3f) continue
            if (!(if (item.wall) wallClear(item,p,setOf(id)) else fitsAt(item,p,id))) continue
            if (!item.wall && !figureFits(item,p,figures)) continue
            if (!item.wall && p.support.isEmpty()) {
                val w = p.widthOf(item)/2; val d = p.depthOf(item)/2
                if (abs(a.x-CornerShop.at.x)<w+.88f && a.z+d>2.08f) continue
                if (bufferedSeat != null) {
                    val (across,front) = rotY(a.x-sofa.at.x,a.z-sofa.at.z,-sofa.yaw)
                    if (abs(a.x)+w>3.75f || abs(a.z)+d>3.88f ||
                        ("sofa" in placedIds && front<0f && abs(across)<pieces.getValue("sofa").width/2+w+.30f) ||
                        !fitsAt(bufferedSeat,p,id)) continue
                }
            }
            legal += p
        }
        // Prefer a clear hanging area over a legal rectangle behind a lamp or tall plant.
        // Keep these sites as fallbacks in heavily furnished rooms.
        if (item.wall) {
            val obscured = legal.filter { candidate ->
                val edge = candidate.at.y - candidate.wallHeight(item)/2
                val side = candidate.yaw == -90f
                occupants.any { other ->
                    val pos = other.pose.at
                    if (other.item.wall || pos.y + other.item.height + .08f < edge) false
                    else {
                        val gapX = abs(pos.x-candidate.at.x) - other.halfWidth
                        val gapZ = abs(pos.z-candidate.at.z) - other.halfDepth
                        val across = if (side) gapZ else gapX
                        val depth = if (side) gapX else gapZ
                        depth < 1.1f && across < candidate.wallWidth(item)/2 + .10f
                    }
                }
            }.toSet()
            legal.sortBy { it in obscured }
        }
        val result = mutableListOf<DecorPose>()
        while (result.size < 3 && legal.isNotEmpty()) {
            val pool = legal.filter { p -> result.none {
                abs(it.at.x-p.at.x)<max(.72f,item.width*.7f) && abs(it.at.z-p.at.z)<max(.72f,item.depth*.7f)
            } }
            // Prefer several supporting pieces for small decor before considering floor sites.
            val surfaces = pool.filter { it.support.isNotEmpty() && result.none { used -> used.support == it.support } }
            // Spacing is a preference. Keep distinct, legal sites in tighter rooms.
            val choices = surfaces.ifEmpty { pool }.ifEmpty { legal }
            val next = choices.firstOrNull { p -> result.all { hypot(it.at.x-p.at.x,it.at.z-p.at.z)>=2f } }
                ?: choices.firstOrNull()
            if (next == null) break
            result += next
            legal.remove(next)
        }
        // Changing the angle can reshuffle the search. Keep the viewed position in
        // its slot if it still fits, even if three other sites now rank higher.
        val active = preview
        if (id == carrying && active != null && result.isNotEmpty() && (active in result || active in legal)) {
            val slot = previewIndex.coerceIn(result.indices)
            val previous = result.indexOf(active)
            if (previous >= 0) result[previous] = result[slot]
            result[slot] = active
        }
        return result
    }

    private var previewIndex = 0
    fun previewOption(pose: DecorPose, index: Int) {
        if (carrying == null) return
        replacement = null
        target = null
        previewIndex = index
        preview = pose
    }

    fun viewedOption(options: List<DecorPose>): DecorPose? {
        val viewed = preview ?: return null
        return viewed.takeIf { it in options }
    }

    fun selectOption(id: String, pose: DecorPose, figures: Collection<RoomSpot>): Boolean {
        if (carrying != id || (preview != null && preview != pose) || pose !in placementOptions(id, figures)) return false
        target = DecorTarget(pose,true)
        return true
    }
    private class Occupant(val item: Furnishing, val pose: DecorPose, val bottom: Float) {
        val halfWidth = pose.widthOf(item) / 2
        val halfDepth = pose.depthOf(item) / 2
        val blocksWalk = item.blocksWalk
        val movable = item.movable
    }

    private val occupants by derivedStateOf {
        placedIds.map { id ->
            val at = pose(id)
            Occupant(pieces.getValue(id), at, if (needsBase(id)) 0f else at.at.y)
        }
    }

    fun fitsAt(item: Furnishing, pose: DecorPose, ignored: String?, restoringOriginal: Boolean = false): Boolean {
        val (x, y, z) = pose.at
        val w = pose.widthOf(item) / 2
        val d = pose.depthOf(item) / 2
        if (abs(x) + w >= 4.24f || abs(z) + d >= 4.40f || y < 0f || y + item.height > 4.06f) return false
        if (abs(x + 1.88f) < .65f + w && z > 3.48f - d) return false
        val originalSupport = restoringOriginal && pose.support.isNotEmpty() &&
            pose.support in placedIds && this.pose(pose.support) == authored(pose.support)
        if (pose.support.isNotEmpty() && !originalSupport && (!item.tabletop || surfaces().none {
                it.id == pose.support && abs(it.y - y) < .015f && x-w >= it.x.start &&
                    x+w <= it.x.endInclusive && z-d >= it.z.start && z+d <= it.z.endInclusive
            })) return false
        val rug = item.category == "rug" || item.modelId == "wool-rug"
        val blocksWalk = item.blocksWalk
        return occupants.none { occupied ->
            val other = occupied.item
            val q = occupied.pose
            // Only the original layout may reuse its authored overlaps (e.g. tucked chairs).
            // A new purchase or a moved neighbor must still pass normal collision checks.
            if (restoringOriginal && other.origin != null &&
                (q == authored(other.id) || (other.id == fixedStationOn(item.id) && needsBase(other.id)))) return@none false
            // Flat rugs can slide under the legs of floor furniture.
            if (rug && occupied.blocksWalk) return@none false
            other.id != ignored && other.id != pose.support && (q.support != ignored || !occupied.movable) &&
                (occupied.blocksWalk || (!blocksWalk && !item.wall && !other.wall)) &&
                y < q.at.y + other.height - .015f && occupied.bottom < y + item.height - .015f &&
                abs(x-q.at.x) < w + occupied.halfWidth - .01f && abs(z-q.at.z) < d + occupied.halfDepth - .01f
        }
    }

    private fun originalPose(id: String): DecorPose? = if (pieces.getValue(id).origin != null) authored(id)
        else DecorPose.decode(prefs.getString("firstDecor.$id", null))

    fun moved(id: String) = originalPose(id)?.let { pose(id) != it } == true

    fun prepareReset(id: String): Boolean {
        val original = originalPose(id) ?: return false
        if (!moved(id) || carrying != null) return false
        val item = pieces.getValue(id)
        if (item.wall && !wallClear(item, original, setOf(id))) return false
        if (!item.wall && !fitsAt(item, original, id, restoringOriginal = item.origin != null)) return false
        begin(id)
        if (carrying != id) return false
        target = DecorTarget(original, true)
        return true
    }

    fun clearAim() { target = null }

    private fun wallClear(i: Furnishing, p: DecorPose, ignored: Set<String>): Boolean {
        val a=p.at;val side=p.yaw== -90f;val along=if(side)a.z else a.x
        val limit=if(side)4.24f else 4.19f
        return a.y-p.wallHeight(i)/2 >= .02f && a.y+p.wallHeight(i)/2 < 4.06f && abs(along)+p.wallWidth(i)/2<limit && !(p.yaw==0f && a.x-p.wallWidth(i)/2< -2.85f) &&
            !(p.yaw==180f && CornerShop.coversDisplay(a.x,a.y,p.wallWidth(i),p.wallHeight(i))) &&
            !(p.yaw==180f && abs(a.x+1.88f)<.61f+p.wallWidth(i)/2 && a.y-p.wallHeight(i)/2<2.28f) &&
            occupants.none { occupied ->
                val other = occupied.item
                other.id !in ignored && other.wall && wallOverlap(i, p, other, occupied.pose)
            }
    }

    private fun wallOverlap(first: Furnishing, p: DecorPose, second: Furnishing, q: DecorPose): Boolean {
        if (p.yaw != q.yaw) return false
        val separation = if (p.yaw == -90f) abs(p.at.z - q.at.z) else abs(p.at.x - q.at.x)
        return separation < (p.wallWidth(first) + q.wallWidth(second)) / 2 + .025f &&
            abs(p.at.y - q.at.y) < (p.wallHeight(first) + q.wallHeight(second)) / 2 + .025f
    }

}

/** Proximity actions follow a nearby object that the user is actually looking at. */
internal fun RoomFurnishing.facingItem(eye:RoomSpot, dx:Float, dy:Float, dz:Float):String? {
    var best:String?=null
    var distance=Float.POSITIVE_INFINITY
    for (id in placedIds) {
        if(id=="machine" || id=="stand") continue
        val item=pieces.getValue(id)
        val p=spot(id)
        val vx=p.x-eye.x;val vy=p.y+(if(item.wall)0f else item.height*.6f)-eye.y;val vz=p.z-eye.z
        val depth=vx*dx+vy*dy+vz*dz
        if(depth !in .14f..2.4f || depth>distance) continue
        val reach=when {item.wall->.22f; id=="record-player"->.29f; else->max(.16f,item.width.coerceAtMost(item.depth)*.42f)}
        val x=vx-depth*dx;val y=vy-depth*dy;val z=vz-depth*dz
        if(x*x+y*y+z*z<reach*reach) {best=id;distance=depth}
    }
    val deck = spot("record-player")
    val behindDeck = best?.let { pieces.getValue(it).wall && distance > hypot(deck.x-eye.x, deck.z-eye.z) } == true
    return if ((best == null || behindDeck) && lookingAtListeningArea(eye, dx, dy, dz, deck)) "record-player" else best
}

/** A listener looking ahead at the console can use the deck without aiming down at its thin lid. */
internal fun lookingAtListeningArea(eye: RoomSpot, dx: Float, dy: Float, dz: Float, deck: RoomSpot): Boolean {
    val x = deck.x - eye.x
    val z = deck.z - eye.z
    val range = hypot(x, z)
    val horizontal = hypot(dx, dz)
    return range in .15f..1.85f && dy in -.85f.. .12f && abs(eye.y - deck.y) < 1.35f &&
        horizontal > .1f && x * dx + z * dz >= .76f * range * horizontal
}

/** One-time user-requested restoration; subsequent furniture moves remain persistent. */
internal fun restoreUnboxPoster(prefs: SharedPreferences) {
    if (!prefs.getBoolean("restoredUnboxPoster20261124",false)) {
        prefs.edit().remove("decor.unboxing-print")
            .putStringSet("storedRoomArt",prefs.getStringSet("storedRoomArt",emptySet()).orEmpty()-"unboxing-print")
            .putBoolean("restoredUnboxPoster20261124",true).apply()
    }
}
