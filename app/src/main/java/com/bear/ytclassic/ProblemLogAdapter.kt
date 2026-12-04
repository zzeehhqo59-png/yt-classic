package com.bear.ytclassic

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Rows of the บันทึกปัญหา screen: kind, time, first lines of the message (tap shows all lines). */
class ProblemLogAdapter : RecyclerView.Adapter<ProblemLogAdapter.Holder>() {
    var items: List<ProblemLogFormat.Entry> = emptyList()
        set(v) { field = v; expanded.clear(); notifyDataSetChanged() }
    private val expanded = HashSet<Int>()

    class Holder(v: android.view.View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.problem_title)
        val time: TextView = v.findViewById(R.id.problem_time)
        val message: TextView = v.findViewById(R.id.problem_message)
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_problem, parent, false))

    override fun onBindViewHolder(h: Holder, position: Int) {
        val e = items[position]
        h.title.text = ProblemLogFormat.kindLabel(e.kind)
        h.time.text = ProblemLogFormat.formatTime(e.timeMs)
        h.message.text = e.message
        h.message.maxLines = if (position in expanded) Int.MAX_VALUE else 8
        h.itemView.setOnClickListener {
            val p = h.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return@setOnClickListener
            if (!expanded.add(p)) expanded.remove(p)
            notifyItemChanged(p)
        }
    }
}
