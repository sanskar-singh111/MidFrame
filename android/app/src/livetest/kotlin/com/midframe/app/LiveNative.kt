package com.midframe.app

/** C++ functions that only the live test has. The other builds are compiled without them. */
object LiveNative {
    init { System.loadLibrary("midframe_app") }

    /** Adds a marker to everything [Native.present] shows and prepares [readCode]. */
    external fun setupLive(handle: Long): Boolean

    /** Starts reading the test game's frame number and our marker from a slot. */
    external fun readCode(handle: Long, slot: Int)

    /** Two values per finished [readCode], oldest first: frame number or -1, marker blocks seen of 16. */
    external fun takeCodes(handle: Long, all: Boolean): IntArray

    /** True while a presented frame still waits for the system to pick it up. */
    external fun isWaiting(handle: Long, id: Long): Boolean
}
