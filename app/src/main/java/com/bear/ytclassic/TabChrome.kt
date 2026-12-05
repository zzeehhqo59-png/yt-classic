package com.bear.ytclassic

/**
 * MainActivity's current tab and the chrome it needs (6.3.6b). Kept here instead of being read back
 * from BottomNavigationView: its selectedItemId is still the OLD tab inside the item-selected listener
 * and before the view state is restored after process death, which put the portrait lock one step late.
 */
class TabChrome(private val shortsId: Int, private val libraryId: Int) {
    data class Chrome(val topBar: Boolean, val gear: Boolean, val shorts: Boolean)

    var tabId: Int = 0
        private set

    fun select(id: Int): Chrome {
        tabId = id
        return Chrome(topBar = id != shortsId, gear = id == libraryId, shorts = id == shortsId)
    }

    fun shortsVisible(showShortsTab: Boolean): Boolean = showShortsTab && tabId == shortsId

    /** Orientation for the tab alone (no watch page over it). */
    fun orientation(showShortsTab: Boolean): Int = TabOrientation.requested(shortsVisible(showShortsTab), false, false)
}
