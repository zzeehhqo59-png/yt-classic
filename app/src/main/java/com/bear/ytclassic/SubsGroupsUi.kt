package com.bear.ytclassic

import android.content.Context
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 6.3.9 group chips in the การติดตาม header ("ทั้งหมด | กลุ่ม…"), shown only once a group exists.
 * Picking a group filters the already loaded feed; [keys] null = all channels (page exactly as before).
 */
class SubsGroupChips(private val scope: () -> LifecycleCoroutineScope, private val changed: () -> Unit) {
    var groups: List<SubGroups.Group> = emptyList()
        private set
    var selected: Long? = null
        private set
    var keys: Set<String>? = null
        private set
    private var seenVersion = -1L

    val stale get() = seenVersion != SubGroups.version

    /** Reads the groups (and the selected group's members) on IO. */
    suspend fun reload() {
        seenVersion = SubGroups.version
        val (all, members) = withContext(Dispatchers.IO) {
            val g = runCatching { SubGroups.all() }.getOrDefault(emptyList())
            val sel = selected?.takeIf { id -> g.any { it.id == id } }
            g to sel?.let { runCatching { SubGroups.members(it) }.getOrNull() }
        }
        groups = all
        if (members == null) { selected = null; keys = null } else keys = SubGroupFilter.keys(members)
    }

    fun select(id: Long?) = scope().launch {
        selected = id
        if (id == null) keys = null
        else keys = SubGroupFilter.keys(withContext(Dispatchers.IO) { runCatching { SubGroups.members(id) }.getOrDefault(emptySet()) })
        changed()
    }

    fun bind(bar: View, chips: ChipGroup) {
        bar.visibility = if (groups.isEmpty()) View.GONE else View.VISIBLE
        chips.removeAllViews()
        if (groups.isEmpty()) return
        val c = chips.context
        (listOf<SubGroups.Group?>(null) + groups).forEach { g ->
            chips.addView(Chip(c).apply {
                text = g?.name ?: "ทั้งหมด"; isCheckable = true; isCheckedIconVisible = false
                isChecked = g?.id == selected
                chipBackgroundColor = ContextCompat.getColorStateList(c, R.color.chip_bg_state)
                setTextColor(ContextCompat.getColorStateList(c, R.color.chip_text_state))
                setOnClickListener { if (selected != g?.id) select(g?.id) else isChecked = true }
            })
        }
    }
}

/** "จัดการ" > "กลุ่ม…": create, fill, rename and delete groups (no long-press anywhere). */
fun Context.manageGroups(scope: LifecycleCoroutineScope, done: () -> Unit) {
    scope.launch {
        val groups = withContext(Dispatchers.IO) { SubGroups.all() }
        val names = groups.map { it.name } + "+ สร้างกลุ่มใหม่"
        AlertDialog.Builder(this@manageGroups).setTitle("กลุ่มช่อง")
            .setItems(names.toTypedArray()) { _, w ->
                val g = groups.getOrNull(w)
                if (g == null) askGroupName("สร้างกลุ่มใหม่", "") { name ->
                    scope.launch { val id = withContext(Dispatchers.IO) { SubGroups.create(name) }; pickMembers(scope, SubGroups.Group(id, name), done) }
                } else groupActions(scope, g, done)
            }.setNegativeButton("ปิด", null).show()
    }
}

private fun Context.groupActions(scope: LifecycleCoroutineScope, g: SubGroups.Group, done: () -> Unit) {
    AlertDialog.Builder(this).setTitle(g.name).setItems(arrayOf("เลือกช่องในกลุ่ม", "เปลี่ยนชื่อ", "ลบกลุ่ม")) { _, w ->
        when (w) {
            0 -> pickMembers(scope, g, done)
            1 -> askGroupName("เปลี่ยนชื่อกลุ่ม", g.name) { n -> scope.launch { withContext(Dispatchers.IO) { SubGroups.rename(g.id, n) }; done() } }
            else -> AlertDialog.Builder(this).setMessage("ลบกลุ่ม ${g.name} ใช่ไหม\nช่องในกลุ่มยังติดตามอยู่เหมือนเดิม")
                .setPositiveButton("ลบ") { _, _ -> scope.launch { withContext(Dispatchers.IO) { SubGroups.delete(g.id) }; done() } }
                .setNegativeButton("ยกเลิก", null).show()
        }
    }.setNegativeButton("ยกเลิก", null).show()
}

private fun Context.pickMembers(scope: LifecycleCoroutineScope, g: SubGroups.Group, done: () -> Unit) {
    scope.launch {
        val (subs, members) = withContext(Dispatchers.IO) { Subs.all() to SubGroups.members(g.id) }
        if (subs.isEmpty()) { done(); return@launch }
        val checked = BooleanArray(subs.size) { Subs.normalize(subs[it].url) in members || subs[it].url in members }
        AlertDialog.Builder(this@pickMembers).setTitle("ช่องในกลุ่ม ${g.name}")
            .setMultiChoiceItems(subs.map { it.name }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("บันทึก") { _, _ ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        subs.forEachIndexed { i, ch ->
                            val cur = SubGroups.groupsOf(ch.url)
                            val next = if (checked[i]) cur + g.id else cur - g.id
                            if (next != cur) SubGroups.setGroupsOf(ch.url, next)
                        }
                    }
                    done()
                }
            }.setNegativeButton("ยกเลิก") { _, _ -> done() }.show()
    }
}

/** One channel: tick the groups it belongs to (from จัดการ or the "ติดตามแล้ว" button). */
fun Context.pickGroupsFor(scope: LifecycleCoroutineScope, ch: Channel, done: () -> Unit = {}) {
    scope.launch {
        val (groups, mine) = withContext(Dispatchers.IO) { SubGroups.all() to SubGroups.groupsOf(ch.url) }
        if (groups.isEmpty()) {
            askGroupName("สร้างกลุ่มใหม่", "") { n ->
                scope.launch { withContext(Dispatchers.IO) { SubGroups.setGroupsOf(ch.url, setOf(SubGroups.create(n))) }; done() }
            }
            return@launch
        }
        val checked = BooleanArray(groups.size) { groups[it].id in mine }
        AlertDialog.Builder(this@pickGroupsFor).setTitle("จัดกลุ่ม ${ch.name}")
            .setMultiChoiceItems(groups.map { it.name }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("บันทึก") { _, _ ->
                val ids = groups.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet()
                scope.launch { withContext(Dispatchers.IO) { SubGroups.setGroupsOf(ch.url, ids) }; done() }
            }
            .setNeutralButton("+ กลุ่มใหม่") { _, _ ->
                askGroupName("สร้างกลุ่มใหม่", "") { n ->
                    scope.launch { withContext(Dispatchers.IO) { SubGroups.setGroupsOf(ch.url, mine + SubGroups.create(n)) }; done() }
                }
            }
            .setNegativeButton("ยกเลิก", null).show()
    }
}

private fun Context.askGroupName(title: String, initial: String, done: (String) -> Unit) =
    askName(title, initial, "ชื่อกลุ่ม") { if (it.isNotBlank()) done(it.trim()) }
