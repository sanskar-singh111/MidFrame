package com.midframe.app

/**
 * The only apps the live test runs over. Offline games and emulators, fixed in code on
 * purpose, with no setting to change it. Everything else ends the test, and that
 * includes every online competitive game. Do not add those.
 */
object AllowList {
    private val apps = setOf(
        "com.midframe.testgame",
        "com.madfingergames.deadtrigger2",
        "org.ppsspp.ppsspp",
        "org.supertuxkart.stk",
    )
    operator fun contains(app: String?) = app in apps
}
