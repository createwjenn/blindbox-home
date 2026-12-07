package com.jenn.blindboxworld.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomPlacardTest {
    @Test fun aDisplayWithoutADrawTimestampStillShowsTheRoomTime() {
        assertEquals("Room time · 7:41 PM PST", placardTime(null, "7:41 PM PST"))
        assertEquals("Room time · 7:42 PM PST", placardTime(0L, "7:42 PM PST"))
    }

    @Test fun aDrawnCharacterKeepsItsUnboxingTimeAsTheRoomClockChanges() {
        val unboxed = 1_795_788_600_000L
        val text = placardTime(unboxed, "7:41 PM PST")
        assertTrue(text.startsWith("Unboxed on "))
        assertEquals(text, placardTime(unboxed, "8:00 PM PST"))
    }
}
