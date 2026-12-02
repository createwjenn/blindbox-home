package com.jenn.blindboxworld.content

internal const val PAINTING_TIME_MS = 90_000L
internal fun earnsPainting(elapsedMs: Long) = elapsedMs < PAINTING_TIME_MS

internal fun worldRewardCoins(elapsedMs: Long) = when {
    elapsedMs <= 60_000L -> 30
    elapsedMs < 120_000L -> 20
    elapsedMs <= 180_000L -> 15
    elapsedMs <= 300_000L -> 10
    else -> 6
}
