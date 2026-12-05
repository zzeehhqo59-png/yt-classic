package com.bear.ytclassic

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Rows of the บันทึกปัญหา screen: kind, version tag, time, first lines of the message (tap shows all lines). */
class ProblemLogAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    var rows: List<ProblemLogFormat.Row> = emptyList()
        set(v) { field = v; expanded.clear(); notifyDataSetChanged() }
    private val expanded = HashSet<Int>()

    class Holder(v: android.view.View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.problem_title)
        val version: TextView = v.findViewById(R.id.problem_version)
        val time: TextView = v.findViewById(R.id.problem_time)
        val message: TextView = v.findViewById(R.id.problem_message)
    }

    class DividerHolder(v: android.view.View) : RecyclerView.ViewHolder(v)

    override fun getItemCount() = rows.size
    override fun getItemViewType(position: Int) = if (rows[position] is ProblemLogFormat.Row.Divider) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return if (viewType == 1) DividerHolder(inf.inflate(R.layout.item_problem_divider, parent, false))
        else Holder(inf.inflate(R.layout.item_problem, parent, false))
    }

    override fun onBindViewHolder(raw: RecyclerView.ViewHolder, position: Int) {
        val row = rows[position] as? ProblemLogFormat.Row.Item ?: return
        val h = raw as Holder
        h.title.text = ProblemLogFormat.kindLabel(row.entry.kind)
        h.version.text = row.versionLabel
        h.time.text = ProblemLogFormat.formatTime(row.entry.timeMs)
        h.message.text = row.entry.message
        h.message.maxLines = if (position in expanded) Int.MAX_VALUE else 8
        h.itemView.alpha = if (row.dimmed) 0.45f else 1f
        h.itemView.setOnClickListener {
            val p = h.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return@setOnClickListener
            if (!expanded.add(p)) expanded.remove(p)
            notifyItemChanged(p)
        }
    }
}
