package com.bear.ytclassic

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Last page of the Shorts pager: "กำลังหาคลิปถัดไป" with a spinner while more clips load. */
class ShortsFooterAdapter : RecyclerView.Adapter<ShortsFooterAdapter.Holder>() {
    class Holder(v: View) : RecyclerView.ViewHolder(v)

    var visible = false
        set(value) {
            if (field == value) return
            field = value
            if (value) notifyItemInserted(0) else notifyItemRemoved(0)
        }

    override fun getItemCount() = if (visible) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_shorts_footer, parent, false)
        v.findViewById<TextView>(R.id.shortsFooterText).text = ShortsAhead.FOOTER_TEXT
        return Holder(v)
    }

    override fun onBindViewHolder(h: Holder, position: Int) = Unit
}
