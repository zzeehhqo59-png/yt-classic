package com.bear.ytclassic

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.comments.CommentsInfo
import java.lang.ref.WeakReference

/**
 * Shorts comments sheet. Reuses [CommentsInfo] / [CommentAdapter] (infinite
 * load-more, expandable replies). NewPipeExtractor 0.27.1 has no comment-sort
 * API, so the sort control is omitted.
 */
object ShortsComments {
    private var sheet: WeakReference<BottomSheetDialog>? = null

    fun dismiss() {
        sheet?.get()?.dismiss()
        sheet = null
    }

    fun show(c: Context, info: CommentsInfo, topPx: Int, onDismiss: () -> Unit) {
        dismiss()
        val dlg = BottomSheetDialog(c)
        sheet = WeakReference(dlg)
        val v = LayoutInflater.from(c).inflate(R.layout.sheet_shorts_comments, null)
        val height = (c.resources.displayMetrics.heightPixels - topPx).coerceAtLeast(c.resources.displayMetrics.heightPixels / 2)
        v.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
        dlg.setContentView(v)
        dlg.roundContainer()
        dlg.window?.setDimAmount(0.15f)
        dlg.behavior.apply {
            peekHeight = height
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
            isHideable = true
        }
        dlg.setCanceledOnTouchOutside(true)
        val scope = MainScope()
        dlg.setOnDismissListener {
            scope.cancel()
            if (sheet?.get() === dlg) sheet = null
            onDismiss()
        }
        v.findViewById<View>(R.id.sheetClose).setOnClickListener { dlg.dismiss() }
        val title = v.findViewById<TextView>(R.id.sheetTitle)
        title.text = if (info.commentsCount >= 0) "ความคิดเห็น  " + Fmt.shortNum(info.commentsCount.toLong()) else "ความคิดเห็น"
        val progress = v.findViewById<View>(R.id.commentProgress)
        val message = v.findViewById<TextView>(R.id.commentMessage)
        val list = v.findViewById<RecyclerView>(R.id.commentList)
        val adapter = CommentAdapter(scope, info.url, shorts = true)
        list.layoutManager = LinearLayoutManager(c)
        list.adapter = adapter
        progress.visibility = View.GONE
        if (info.isCommentsDisabled) {
            message.text = "ผู้อัปโหลดปิดการแสดงความคิดเห็นของวิดีโอนี้"
            message.visibility = View.VISIBLE
        } else {
            adapter.addTop(info.relatedItems)
            if (info.relatedItems.isEmpty()) {
                message.text = "ยังไม่มีความคิดเห็น"
                message.visibility = View.VISIBLE
            }
        }
        var next: Page? = info.nextPage
        var loading = false
        list.onNearEnd {
            val p = next
            if (loading || !Page.isValid(p)) return@onNearEnd
            loading = true
            scope.launch {
                try {
                    val page = withContext(Dispatchers.IO) { CommentsInfo.getMoreItems(ServiceList.YouTube, info, p) }
                    next = page.nextPage
                    adapter.addTop(page.items)
                } catch (e: CancellationException) { throw e } catch (_: Throwable) { }
                loading = false
            }
        }
        dlg.show()
    }
}
