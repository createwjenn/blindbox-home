package com.jenn.blindboxworld.content

import android.content.Context
import android.content.SharedPreferences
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
    val movable get() = id !in roomStations && id != "piggy-bank"
    val swappableArt get() = category in setOf("frame", "art") || id in setOf("ochre-canvas", "unboxing-print", "slop-print", "capybara-print")
    val blocksWalk get() = !wall && id != "wool-rug" && category != "rug"
    val asset get() = if (id.startsWith("art:")) "furniture/painting_${id.removePrefix("art:").replace('-', '_')}.glb"
                      else "furniture/$id.glb"
}

private fun built(id: String, title: String, x: Float, y: Float, z: Float, w: Float, h: Float, d: Float,
                  wall: Boolean = false, tabletop: Boolean = false, yaw: Float = 0f) =
    Furnishing(id,title,w,h,d,RoomSpot(x,y,z),wall,tabletop,baseYaw = yaw)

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
    built("wool-rug","Loop wool rug",2.06f,0f,-.67f,3.96f,.03f,2.76f),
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
    built("ochre-canvas","Earth study in ochre",4.18f,1.88f,-1.48f,1.28f,1.53f,.08f,wall=true,yaw=-90f),
    built("unboxing-print","Unboxing print",-.62f,1.47f,-4.36f,.67f,.91f,.04f,wall=true),
    built("slop-print","Slop print",.92f,1.98f,-4.36f,.71f,.99f,.04f,wall=true),
    built("capybara-print","Capybara print",.10f,2.48f,-4.36f,.45f,.55f,.04f,wall=true),
    built("calendar","Wall calendar",2.25f,1.32f,-4.38f,.36f,.57f,.03f,wall=true),
    built("convex-mirror","Convex mirror",-1.72f,2.58f,-4.35f,.43f,.43f,.09f,wall=true)
)

internal data class DecorPose(val at: RoomSpot, val yaw: Float = 0f, val support: String = "") {
    fun encode() = "${at.encode()}|$yaw|$support"
    companion object {
        fun decode(value: String?): DecorPose? {
            val parts = value?.split('|') ?: return null
            val xyz = parts[0].split(',').map { it.toFloatOrNull() ?: return null }
            if (xyz.size != 3 || xyz.any { !it.isFinite() } || abs(xyz[0])>4.4f || xyz[1] !in 0f..4.24f || abs(xyz[2])>4.45f) return null
            val yaw = parts.getOrNull(1)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
            return DecorPose(RoomSpot(xyz[0],xyz[1],xyz[2]),yaw,parts.getOrNull(2).orEmpty())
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
                wall=kind=="frame",tabletop=kind in listOf("lamp","vase","sculpt","plant"),price=row.getInt(4),
                thumbnail=context.resources.getIdentifier("room_$id","drawable",context.packageName),category=kind)
        }
    }
internal class RoomFurnishing(val catalogue: List<Furnishing>, private val prefs: SharedPreferences) {
    constructor(context: Context, prefs: SharedPreferences) : this(furnitureCatalogue(context), prefs)

    val artworks = FIGURE_IDS.map { Furnishing("art:$it", "${nameOf(it)} painting", .46f,.775f,.045f,
        wall=true, thumbnail=worldPaintingArt(it), category="art") }
    val pieces = (loftPieces + catalogue + artworks).associateBy { it.id }
    var purchased by mutableStateOf(prefs.getStringSet("roomFurniture",emptySet()).orEmpty().toSet())
        private set
    var saved by mutableStateOf(pieces.keys.mapNotNull { id -> DecorPose.decode(prefs.getString("decor.$id",null))?.let { id to it } }.toMap())
        private set
    var shopOpen by mutableStateOf(false)
        private set
    var selected by mutableStateOf<String?>(null)
    var carrying by mutableStateOf<String?>(null)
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
    fun buyPrice(item: Furnishing) = item.price.takeIf { it > 0 } ?: 6
    fun salePrice(item: Furnishing) = max(1, buyPrice(item) / 2)
    fun sell(id: String, balance: Int, returnedFigures: Set<String>, onBalance: (Int) -> Unit): Boolean {
        val item = pieces[id] ?: return false
        if (!item.movable || id !in placedIds || carrying != null) return false
        val next = balance + salePrice(item)
        val stock = sold + id
        val stored = storedOriginals.toMutableSet()
        val remaining = saved.toMutableMap()
        val edit = prefs.edit().remove("decor.$id").remove("firstDecor.$id")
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
        saved = remaining
        selected = null
        onBalance(next)
        return true
    }
    val placedIds get() = (loftPieces.map { it.id }.filterNot { it in storedOriginals || it in sold } + saved.keys).distinct()
    fun openArtSwap(id: String) {
        if (carrying != null || id !in placedIds || pieces[id]?.swappableArt != true) return
        swapSource = id
        selected = null
        shopOpen = true
    }
    fun swapArt(replacement: String): Boolean {
        val source = swapSource ?: return false
        val next = pieces[replacement] ?: return false
        if (source !in placedIds || source == replacement || !next.swappableArt || !own(replacement)) return false
        val destination = pose(source)
        // An already displayed piece trades places; a loose one returns the former picture to the library.
        val former = if (replacement in placedIds) pose(replacement) else null
        val ignored = setOf(source, replacement)
        if (!wallClear(next, destination, ignored) ||
            former != null && !wallClear(pieces.getValue(source), former, ignored)) return false
        val originals = (storedOriginals - replacement).toMutableSet()
        val positions = saved.toMutableMap()
        positions[replacement] = destination
        val edit = prefs.edit().putString("decor.$replacement", destination.encode())
        if (former != null) {
            positions[source] = former
            edit.putString("decor.$source", former.encode())
        } else {
            positions.remove(source)
            if (pieces.getValue(source).origin != null) originals.add(source)
            edit.remove("decor.$source")
        }
        edit.putStringSet("storedRoomArt", originals).apply()
        storedOriginals = originals
        saved = positions
        closeShop()
        selected = replacement
        return true
    }
    fun openShop() { if (carrying == null) { selected = null; shopOpen = true } }
    fun closeShop() { shopOpen = false; swapSource = null }
    fun earned(id: String) = id.removePrefix("art:") in prefs.getStringSet("worldPaintings",emptySet()).orEmpty()
    fun own(id: String) = id !in sold && (id in purchased || pieces[id]?.origin != null || id.startsWith("art:") && earned(id))

    /** Coin debit and inventory grant share the same preferences transaction. */
    fun buyOrCarry(id: String, balance: Int, onBalance: (Int) -> Unit) {
        val item = pieces[id] ?: return
        if (carrying != null || !item.movable) return
        if (!own(id)) {
            val price = buyPrice(item)
            if ((item.price <= 0 && id !in sold) || balance < price) return
            val next = purchased + id
            val edit = prefs.edit().putInt("coins",balance-price).putStringSet("roomFurniture", next)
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
        selected=null;shopOpen=false;target=null;carrying=id
    }
    fun cancel() { carrying=null;target=null;selected=null }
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
    fun visualPose(id: String) = pose(id)
    fun visibleAtAim(id: String) = id in placedIds
    fun visualSpot(id: String)=visualPose(id).at
    fun putDown(alsoPersist:(SharedPreferences.Editor,RoomSpot,RoomSpot)->Unit = { _,_,_ -> }): Boolean {
        val id=carrying ?: return false
        val next=target?.takeIf { it.allowed }?.pose ?: return false
        val old=spot(id);val moved=mutableMapOf(id to next)
        // Resting accessories travel with their supporting furniture until individually lifted.
        for (other in placedIds) if (other!=id && pose(other).support==id) {
            val o=pose(other);val p=o.at
            moved[other]=if (!pieces.getValue(other).movable) o.copy(support="") else o.copy(at=RoomSpot(p.x+next.at.x-old.x,p.y+next.at.y-old.y,p.z+next.at.z-old.z))
        }
        val edit=prefs.edit()
        if (pieces.getValue(id).origin == null && !prefs.contains("firstDecor.$id"))
            edit.putString("firstDecor.$id", (saved[id] ?: next).encode())
        moved.forEach { (k,v)->edit.putString("decor.$k",v.encode()) }
        if (id in storedOriginals) {
            storedOriginals = storedOriginals - id
            edit.putStringSet("storedRoomArt", storedOriginals)
        }
        alsoPersist(edit,old,next.at)
        edit.apply()
        saved=saved+moved;cancel();return true
    }
    fun needsBase(id: String) = id in listOf("record-player","piggy-bank") &&
        pose(id).support.isEmpty() && spot(id).y > .06f

    fun obstacles() = placedIds.mapNotNull { id ->
        val i=pieces.getValue(id);val p=spot(id)
        if (id==carrying || pose(id).support==carrying && carrying!=null || !i.blocksWalk || p.y>.56f) null
        else FloorObstacle(p.x,p.z,i.width,i.depth)
    }
    fun shelfSpot(occupied: Collection<RoomSpot>): RoomSpot? {
        val at=spot("console")
        return SHELF_SLOTS.asSequence()
            .map { RoomSpot(it.x+at.x,it.y+at.y,it.z+at.z+4.12f) }
            .firstOrNull { slot ->
                occupied.none { abs(it.x-slot.x)<.15f && abs(it.y-slot.y)<.11f && abs(it.z-slot.z)<.14f } &&
                    placedIds.none { other ->
                        if (other=="console") false else {
                            val item=pieces.getValue(other)
                            val p=spot(other)
                            !item.wall && p.y+item.height>slot.y+.015f && p.y<slot.y+.12f &&
                                abs(slot.x-p.x)<item.width*.5f+.055f && abs(slot.z-p.z)<item.depth*.5f+.055f
                        }
                    }
            }
    }
    fun surfaces(): List<PlacementSurface> = placedIds.flatMap { id ->
        val p=spot(id);val i=pieces.getValue(id)
        val heights=when(id) {
            "console" -> listOf(.905f,.416f,.106f)
            "coffee-table" -> listOf(.412f)
            "dining-table" -> listOf(.785f)
            "sideboard" -> listOf(.621f)
            "chair" -> listOf(.431f)
            "ottoman" -> listOf(.331f)
            else -> if (i.category=="table" || i.category=="shelf") listOf(i.height) else emptyList()
        }
        heights.map { PlacementSurface((p.x-i.width*.48f)..(p.x+i.width*.48f),(p.z-i.depth*.48f)..(p.z+i.depth*.48f),p.y+it,id) }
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
            if (item.tabletop) for (s in surfaces().filter { it.id != id && it.y >= .38f && it.id !in listOf("chair", "ottoman") }) {
                for (u in listOf(.5f,.2f,.8f)) for (v in listOf(.5f,.25f,.75f))
                    candidates += DecorPose(RoomSpot(s.x.start+(s.x.endInclusive-s.x.start)*u, s.y,
                        s.z.start+(s.z.endInclusive-s.z.start)*v), support=s.id)
            }
            val floor = mutableListOf<DecorPose>()
            for (i in -10..10) for (j in -10..10)
                floor += DecorPose(RoomSpot(i*.38f,.002f,j*.38f))
            // Keep broad floor pieces near the perimeter and the middle passage open.
            candidates += floor.sortedBy { p ->
                val x = abs(p.at.x); val z = abs(p.at.z)
                if (item.category == "rug" || id == "wool-rug") {
                    minOf(hypot(p.at.x-spot("sofa").x,p.at.z-spot("sofa").z-.6f),
                        hypot(p.at.x-spot("dining-table").x,p.at.z-spot("dining-table").z))
                }
                else minOf(4.24f-x-item.width/2,4.40f-z-item.depth/2) + if (x < .8f) 1f else 0f
            }
        }
        val legal = mutableListOf<DecorPose>()
        val original = spot(id)
        for (p in candidates) {
            val a = p.at
            if (id in placedIds && hypot(a.x-original.x,a.z-original.z)<.35f && abs(a.y-original.y)<.3f) continue
            if (!(if (item.wall) wallClear(item,p,setOf(id)) else fitsAt(item,p,id))) continue
            if (!item.wall && figures.any { abs(a.x-it.x)<item.width/2+.07f && abs(a.z-it.z)<item.depth/2+.07f &&
                    it.y<a.y+item.height && it.y+.2f>a.y }) continue
            if (!item.wall && abs(a.x-CornerShop.at.x)<item.width/2+.8f && abs(a.z-CornerShop.at.z)<item.depth/2+.5f) continue
            legal += p
        }
        val result = mutableListOf<DecorPose>()
        while (result.size < 3 && legal.isNotEmpty()) {
            val pool = legal.filter { p -> result.none {
                abs(it.at.x-p.at.x)<max(.72f,item.width*.7f) && abs(it.at.z-p.at.z)<max(.72f,item.depth*.7f)
            } }
            // Prefer several supporting pieces for small decor before considering floor sites.
            val surfaces = pool.filter { it.support.isNotEmpty() && result.none { used -> used.support == it.support } }
            val choices = surfaces.ifEmpty { pool }
            val next = if (result.isEmpty()) choices.firstOrNull() else choices.maxByOrNull { p ->
                result.minOf { hypot(it.at.x-p.at.x,it.at.z-p.at.z) }
            }
            if (next == null) break
            result += next
            legal.remove(next)
        }
        return result
    }
    fun selectOption(id: String, pose: DecorPose, figures: Collection<RoomSpot>): Boolean {
        if (carrying != id || pose !in placementOptions(id, figures)) return false
        target = DecorTarget(pose,true)
        return true
    }
    fun fitsAt(item: Furnishing, pose: DecorPose, ignored: String?): Boolean {
        val (x, y, z) = pose.at
        val w = item.width / 2
        val d = item.depth / 2
        if (abs(x) + w >= 4.24f || abs(z) + d >= 4.40f || y < 0f || y + item.height > 4.06f) return false
        if (abs(x + 1.88f) < .65f + w && z > 3.48f - d) return false
        if (pose.support.isNotEmpty() && (!item.tabletop || surfaces().none {
                it.id == pose.support && abs(it.y - y) < .015f && x-w >= it.x.start &&
                    x+w <= it.x.endInclusive && z-d >= it.z.start && z+d <= it.z.endInclusive
            })) return false
        return placedIds.none { other ->
            val o = pieces.getValue(other)
            val q = this.pose(other)
            // Flat rugs can slide under the legs of floor furniture.
            if ((item.category == "rug" || item.id == "wool-rug") && o.blocksWalk) return@none false
            other != ignored && other != pose.support && (q.support != ignored || !o.movable) && (o.blocksWalk || (!item.blocksWalk && !item.wall && !o.wall)) &&
                y < q.at.y + o.height - .015f && (if(needsBase(other)) 0f else q.at.y) < y + item.height - .015f &&
                abs(x-q.at.x) < w + o.width/2 - .01f && abs(z-q.at.z) < d + o.depth/2 - .01f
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
        if (!item.wall && !fitsAt(item, original, id)) return false
        begin(id)
        if (carrying != id) return false
        target = DecorTarget(original, true)
        return true
    }

    fun clearAim() { target = null }

    private fun wallClear(i: Furnishing, p: DecorPose, ignored: Set<String>): Boolean {
        val a=p.at;val side=p.yaw== -90f;val along=if(side)a.z else a.x
        val limit=if(side)4.24f else 4.19f
        return a.y-i.height/2 >= .02f && a.y+i.height/2 < 4.06f && abs(along)+i.width/2<limit && !(p.yaw==0f && a.x-i.width/2< -2.85f) &&
            !(p.yaw==180f && CornerShop.coversDisplay(a.x,a.y,i.width,i.height)) &&
            !(p.yaw==180f && abs(a.x+1.88f)<.61f+i.width/2 && a.y-i.height/2<2.28f) &&
            placedIds.none { other ->
                val o=pieces.getValue(other);val q=pose(other)
                other !in ignored && o.wall && q.yaw==p.yaw && abs(q.at.y-a.y)<(i.height+o.height)*.5f+.025f &&
                    abs((if(side)q.at.z else q.at.x)-along)<(i.width+o.width)*.5f+.025f
            }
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
