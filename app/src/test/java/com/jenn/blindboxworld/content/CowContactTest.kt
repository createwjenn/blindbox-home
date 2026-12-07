package com.jenn.blindboxworld.content

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class CowContactTest {
    private val cells = (-7..7).flatMap { z -> (-7..7).map { x ->
        fun index(i: Int, j: Int) = if (i in -7..7 && j in -7..7) (j+7)*15+i+7 else -1
        WorldCell(x, z, 0f, Float.NEGATIVE_INFINITY,
            intArrayOf(index(x+1,z), index(x-1,z), index(x,z+1), index(x,z-1)))
    } }
    private val terrain = WorldTerrain(.16f, cells, emptyList(), 4.2f, cells.indexOfFirst { it.ix == -5 && it.iz == 0 })
    private fun body(water: Boolean) = CowBody(0f,0f,.08f,34f,water,0f,0f,.24f,.13f,-.1f,.22f)
    private fun update(cow: CowBody, contacts: CowContacts, dt: Float) =
        cow.update(dt,0f,0f,cow.heading,contacts.playerX,contacts.playerFeet,contacts.playerZ)

    @Test fun sustainedBumpSlidesSidewaysWithoutPassingThrough() {
        for (water in listOf(false,true)) {
            val cow = body(water)
            val contacts = CowContacts(listOf(cow))
            val walker = WorldWalker(terrain,null,contacts)
            repeat(40) {
                walker.advance(1f,0f,1f,.25f,0f) {}
                assertFalse(cow.overlaps(walker.x,0f,walker.z))
                update(cow,contacts,.1f)
                assertFalse(cow.overlaps(walker.x,0f,walker.z))
            }
            assertTrue(abs(cow.z-cow.homeZ) > .04f)
            assertTrue(hypot(cow.x,cow.z-cow.homeZ) <= if (water) .241f else .076f)
            assertTrue(walker.x < cow.x)
            repeat(120) {
                update(cow,contacts,.05f)
                assertFalse(cow.overlaps(walker.x,0f,walker.z))
            }
            contacts.track(-1f,0f,-1f)
            repeat(120) { update(cow,contacts,.05f) }
            assertEquals(cow.homeZ,cow.z,.001f)
            assertFalse(cow.overlaps(cow.x,1f,cow.z))
        }
    }

    @Test fun tapBeyondCowBumpsAndReachesOtherSide() {
        val cow = body(true)
        val contacts = CowContacts(listOf(cow))
        val walker = WorldWalker(terrain,null,contacts)
        val route = TapRoute(terrain)
        val i = cells.indexOfFirst { it.ix == 5 && it.iz == 0 }
        val goal = route.center(i)
        assertTrue(route.redirect(goal,walker))
        var shifted = false
        repeat(600) {
            route.advance(walker,1f/60f,0f) {}
            update(cow,contacts,1f/60f)
            shifted = shifted || abs(cow.z-cow.homeZ) > .02f
            assertFalse(cow.overlaps(walker.x,walker.support,walker.z))
        }
        assertTrue(shifted)
        assertEquals(goal.x,walker.x,.002f)
        assertEquals(goal.z,walker.z,.002f)
    }
}
