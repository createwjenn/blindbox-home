package com.jenn.blindboxworld.content

/** Flower positions on the valley survey grid, with the blossom's yaw in degrees. */
internal data class FlowerSite(val ix: Int, val iz: Int, val yaw: Float)

internal val valleyFlowers = listOf(
    FlowerSite(-67, -9, 117f),
    FlowerSite(-39, -6, 338f),
    FlowerSite(-60, -11, 79f),
    FlowerSite(-62, -4, 257f),
    FlowerSite(-58, 2, 350f),
    FlowerSite(-51, 0, 175f),
    FlowerSite(-47, -6, 344f),
    FlowerSite(-55, -6, 187f),
    FlowerSite(-141, 0, 84f),
    FlowerSite(-114, -3, 262f),
    FlowerSite(-77, -21, 332f),
    FlowerSite(-99, -26, 79f),
    FlowerSite(-92, -30, 171f),
    FlowerSite(-114, -19, 355f),
    FlowerSite(-84, -17, 255f),
    FlowerSite(-107, -23, 63f),
    FlowerSite(-92, -23, 271f),
    FlowerSite(-122, -6, 300f),
    FlowerSite(-74, -6, 44f),
    FlowerSite(-134, -11, 179f),
    FlowerSite(-84, -25, 167f),
    FlowerSite(-114, -11, 304f),
    FlowerSite(-107, -15, 162f),
    FlowerSite(-86, -6, 70f),
    FlowerSite(-70, -16, 195f),
    FlowerSite(-122, -15, 148f),
    FlowerSite(-91, -16, 293f),
    FlowerSite(-77, -13, 296f),
    FlowerSite(-104, -5, 179f),
    FlowerSite(-99, -17, 270f),
)

internal fun pickupYaw(figure: String, index: Int) =
    if (figure == "niu-lai") valleyFlowers[index].yaw else 0f
