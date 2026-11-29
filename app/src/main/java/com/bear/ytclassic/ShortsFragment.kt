package com.bear.ytclassic

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope

/** Bottom-nav Shorts tab: same vertical feed as [ShortsActivity], loaded from [ShortsFeed]. */
class ShortsFragment : Fragment() {
    private var controller: ShortsController? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View =
        try {
            inflater.inflate(R.layout.shorts_feed, container, false)
        } catch (e: Throwable) {
            ShortsCrashGuard.errorView(inflater.context)
        }

    override fun onViewCreated(view: View, s: Bundle?) {
        if (view.findViewById<View>(R.id.shortsRoot) == null) return
        try {
            val c = ShortsController(view.findViewById(R.id.shortsRoot), viewLifecycleOwner.lifecycleScope)
            activity?.window?.let { c.attachWindow(it) }
            c.loadFeed()
            controller = c
        } catch (e: Throwable) {
            // Inflation already succeeded; replace with the Thai error so the tab stays up.
            (view as? ViewGroup)?.let { g ->
                g.removeAllViews()
                g.addView(ShortsCrashGuard.errorView(g.context), ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                ))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) onVisible()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        if (hidden) onInvisible() else if (isResumed) onVisible()
    }

    override fun onPause() {
        onInvisible()
        super.onPause()
    }

    override fun onDestroyView() {
        controller?.release()
        controller = null
        super.onDestroyView()
    }

    private fun onVisible() {
        ShortsPlayback.setActive(true)
        controller?.onResume()
    }

    private fun onInvisible() {
        controller?.onPause()
        ShortsPlayback.setActive(false)
    }
}
