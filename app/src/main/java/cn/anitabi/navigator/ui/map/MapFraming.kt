package cn.anitabi.navigator.ui.map

/**
 * The closest a map goes to frame several places, in MapLibre zoom levels: a street with its
 * houses. Places a few metres apart would otherwise fill the screen with one doorstep.
 */
internal const val MAX_FRAME_ZOOM = 16.0

/**
 * A new map stays hidden until it is where it should be, but no longer than this: a card may never
 * come to rest, and places may never load.
 */
internal const val MAP_WAIT_MILLIS = 1_000L
