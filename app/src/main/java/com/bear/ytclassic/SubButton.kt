package com.bear.ytclassic

import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Classic red "ติดตาม" / grey "ติดตามแล้ว" button backed by [Subs]. */
fun TextView.bindSubscribe(channel: () -> Channel?, onChange: () -> Unit = {}, capsule: Boolean = false, filled: Boolean = false) {
    fun render() {
        val ch = channel()
        val subbed = ch != null && Subs.isSubscribed(ch.url)
        text = if (subbed) "ติดตามแล้ว" else "ติดตาม"
        if (filled) {
            setBackgroundResource(if (subbed) R.drawable.bg_subscribed else R.drawable.bg_subscribe)
            setTextColor(if (subbed) ContextCompat.getColor(context, R.color.text1) else 0xFFFFFFFF.toInt())
        } else {
            setTextColor(if (subbed || capsule) ContextCompat.getColor(context, if (capsule) R.color.text1 else R.color.text2) else 0xFFCC0000.toInt())
        }
        alpha = if (ch == null) 0.5f else 1f
    }
    render()
    /** Subscription writes run on IO (6.3.6b); the button redraws when they are done. */
    fun write(op: () -> Unit, after: () -> Unit) {
        val scope = findViewTreeLifecycleOwner()?.lifecycleScope ?: MainScope()
        scope.launch { withContext(Dispatchers.IO) { op() }; render(); onChange(); after() }
    }
    setOnClickListener {
        val ch = channel() ?: return@setOnClickListener
        if (Subs.isSubscribed(ch.url)) {
            val confirm = {
                AlertDialog.Builder(context)
                    .setMessage("เลิกติดตาม ${ch.name} ใช่ไหม")
                    .setPositiveButton("เลิกติดตาม") { _, _ -> write({ Subs.remove(ch.url) }) {} }
                    .setNegativeButton("ยกเลิก", null)
                    .show()
                Unit
            }
            // 6.3.9: once channel groups exist, the same tap also offers "จัดกลุ่ม…" (no long-press)
            val owner = findViewTreeLifecycleOwner()
            if (owner == null) confirm()
            else owner.lifecycleScope.launch {
                val hasGroups = withContext(Dispatchers.IO) { runCatching { SubGroups.all().isNotEmpty() }.getOrDefault(false) }
                if (!hasGroups) confirm()
                else AlertDialog.Builder(context).setTitle(ch.name).setItems(arrayOf("จัดกลุ่ม…", "เลิกติดตาม")) { _, w ->
                    if (w == 0) context.pickGroupsFor(owner.lifecycleScope, ch) else confirm()
                }.setNegativeButton("ยกเลิก", null).show()
            }
        } else {
            write({ Subs.add(ch) }) { Toast.makeText(context, "ติดตาม ${ch.name} แล้ว", Toast.LENGTH_SHORT).show() }
        }
    }
}
