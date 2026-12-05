package com.bear.ytclassic

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Last page of the Shorts pager: "กำลังหาคลิปถัดไป" with a spinner while more clips load,
 * "ดูคลิปจากช่องที่ติดตามครบแล้ว" + โหลดใหม่ when every subscribed clip was seen,
 * or a follow-channels-first note when there are no subscriptions.
 */
class ShortsFooterAdapter(private val onReload: () -> Unit) : RecyclerView.Adapter<ShortsFooterAdapter.Holder>() {
    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val spinner: View = v.findViewById(R.id.shortsFooterSpinner)
        val text: TextView = v.findViewById(R.id.shortsFooterText)
        val reload: Button = v.findViewById(R.id.shortsFooterReload)
    }

    var visible = false
        set(value) {
            if (field == value) return
            field = value
            if (value) notifyItemInserted(0) else notifyItemRemoved(0)
        }

    var mode = ShortsAhead.End.LOADING
        set(value) {
            if (field == value) return
            field = value
            if (visible) notifyItemChanged(0)
        }

    override fun getItemCount() = if (visible) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_shorts_footer, parent, false)).also { h ->
            h.reload.text = ShortsAhead.RELOAD_TEXT
            h.reload.setOnClickListener { onReload() }
        }

    override fun onBindViewHolder(h: Holder, position: Int) {
        h.spinner.visibility = if (mode == ShortsAhead.End.LOADING) View.VISIBLE else View.GONE
        h.reload.visibility = if (mode == ShortsAhead.End.DONE) View.VISIBLE else View.GONE
        h.text.text = when (mode) {
            ShortsAhead.End.LOADING -> ShortsAhead.FOOTER_TEXT
            ShortsAhead.End.DONE -> ShortsAhead.DONE_TEXT
            ShortsAhead.End.NO_SUBS -> ShortsAhead.NO_SUBS_TEXT
        }
    }
}
