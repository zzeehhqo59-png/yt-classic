package com.bear.ytclassic

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch

/** Settings › บันทึกปัญหา: local crash / failure log with คัดลอกอันใหม่, คัดลอกทั้งหมด and ล้าง. */
class ProblemLogActivity : YtActivity() {
    private val vm: ProblemLogViewModel by viewModels()
    private val adapter = ProblemLogAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        edgeToEdge(lightBars = true)
        setContentView(R.layout.activity_problem_log)
        findViewById<View>(R.id.root).padForSystemBars()
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        val list = findViewById<RecyclerView>(R.id.problem_list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        val empty = findViewById<TextView>(R.id.problem_empty)
        findViewById<View>(R.id.btnCopy).setOnClickListener { copyNew() }
        findViewById<View>(R.id.btnCopyAll).setOnClickListener { copyAll() }
        findViewById<View>(R.id.btnClear).setOnClickListener { confirmClear() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.ui.collect { st ->
                    adapter.rows = st.rows
                    empty.visibility = if (!st.loading && st.entries.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.load()
    }

    private fun versionHeader(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).let { "${it.versionName} (${it.longVersionCodeCompat()})" } }.getOrDefault("?")

    private fun putClip(entries: List<ProblemLogFormat.Entry>) {
        val text = vm.copyText(entries, versionHeader(), Build.VERSION.RELEASE ?: "?", Build.VERSION.SDK_INT, "${Build.MANUFACTURER} ${Build.MODEL}")
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("YT Classic บันทึกปัญหา", text))
        ProblemLog.markCopied()
        vm.load()
        Toast.makeText(this, "คัดลอกบันทึกปัญหาแล้ว", Toast.LENGTH_SHORT).show()
    }

    private fun copyNew() {
        val fresh = ProblemLogFormat.selectNew(vm.ui.value.entries, ProblemLog.lastCopiedMs(), ProblemLog.appVersion)
        if (fresh.isEmpty()) { Toast.makeText(this, "ยังไม่มีปัญหาใหม่", Toast.LENGTH_SHORT).show(); return }
        putClip(fresh)
    }

    private fun copyAll() {
        val all = vm.ui.value.entries
        if (all.isEmpty()) { Toast.makeText(this, "ยังไม่มีบันทึกให้คัดลอก", Toast.LENGTH_SHORT).show(); return }
        putClip(all)
    }

    private fun confirmClear() {
        if (vm.ui.value.entries.isEmpty()) { Toast.makeText(this, "ยังไม่มีบันทึก", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this)
            .setTitle("ล้างบันทึกปัญหา")
            .setMessage("ลบบันทึกปัญหาทั้งหมดในเครื่องนี้ใช่ไหม")
            .setPositiveButton("ล้าง") { _, _ -> vm.clear(); Toast.makeText(this, "ล้างแล้ว", Toast.LENGTH_SHORT).show() }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }
}

@Suppress("DEPRECATION")
private fun android.content.pm.PackageInfo.longVersionCodeCompat(): Long =
    if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
