package com.bear.ytclassic

import android.widget.ScrollView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Tap the selected tab again: back to the top (6.3.7). Far down, jump near the top first, then smooth-scroll. */
object ScrollTop {
    /** Rows above which a list jumps to [NEAR_ROW] before the smooth scroll. */
    const val NEAR_ROW = 6
    /** Screens above which a scroll view jumps to one screen before the smooth scroll. */
    const val NEAR_SCREENS = 2

    /** Row to jump to first, or null to smooth-scroll the whole way. */
    fun jumpRow(firstVisible: Int): Int? = if (firstVisible > NEAR_ROW) NEAR_ROW else null

    /** Pixel offset to jump to first, or null to smooth-scroll the whole way. */
    fun jumpPx(scrollY: Int, viewport: Int): Int? = if (viewport > 0 && scrollY > NEAR_SCREENS * viewport) viewport else null
}

fun RecyclerView.scrollToTopFast() {
    val first = (layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0
    ScrollTop.jumpRow(first)?.let { scrollToPosition(it) }
    post { smoothScrollToPosition(0) }
}

fun ScrollView.scrollToTopFast() {
    ScrollTop.jumpPx(scrollY, height)?.let { scrollTo(0, it) }
    post { smoothScrollTo(0, 0) }
}
