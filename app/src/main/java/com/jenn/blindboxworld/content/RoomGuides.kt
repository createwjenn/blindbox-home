package com.jenn.blindboxworld.content

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Lives at the experience root, so returning from a world or the entrance preserves discovery. */
internal class RoomDiscovery {
    private var visited by mutableStateOf(emptySet<String>())
    fun nextSpot(): String? = roomStations.firstOrNull { it !in visited }
    fun hasVisited(id: String) = id in visited
    fun visit(id: String) { if (id in roomStations) visited = visited + id }
}

