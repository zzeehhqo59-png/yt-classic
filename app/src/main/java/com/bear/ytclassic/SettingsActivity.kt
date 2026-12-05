package com.bear.ytclassic

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Settings in the style of the YouTube Android app: a top-level list of
 * categories (left icon, grouped under section headers) that open sub-screens
 * of title + gray description rows, with switches on the right.
 *
 * The list stays a LinearLayout with the unique id [R.id.settings_list] so a
 * theme relaunch does not restore RecyclerView state onto the wrong view.
 */
class SettingsActivity : YtActivity() {
    lateinit var list: LinearLayout
        private set
    private lateinit var titleView: TextView
    private var page = SettingsPages.HOME

    private val importPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) transfer("นำเข้าไม่ได้: ไฟล์นี้ไม่ใช่ไฟล์การติดตามของ NewPipe (.json) หรือ subscriptions.csv จาก Takeout") {
            val r = Subs.importFile(applicationContext, uri)
            "นำเข้าแล้ว ${r.added} ช่อง" + if (r.existing > 0) " (ติดตามอยู่แล้ว ${r.existing} ช่อง)" else ""
        }
    }
    private val exportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) transfer("ส่งออกไม่สำเร็จ") { "ส่งออกแล้ว ${Subs.exportFile(applicationContext, uri)} ช่อง" }
    }

    /** Runs a subscription import/export off the main thread and shows the result. */
    private fun transfer(failMsg: String, work: suspend () -> String) {
        lifecycleScope.launch {
            val msg = try { work() } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                android.util.Log.w("Settings", "subscription transfer failed", e); failMsg
            }
            Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_LONG).show()
            build()
        }
    }

    fun pickImport() = importPicker.launch(arrayOf("*/*"))
    fun pickExport() = exportPicker.launch(SubsFormat.exportFileName(java.time.LocalDate.now()))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        edgeToEdge(lightBars = true)
        setContentView(R.layout.activity_settings)
        attachPlayerUi(miniBar = false)
        findViewById<View>(R.id.root).padForSystemBars()
        page = savedInstanceState?.getString(KEY_PAGE) ?: SettingsPages.HOME
        titleView = findViewById(R.id.settings_title)
        list = findViewById(R.id.settings_list)
        findViewById<View>(R.id.btnBack).setOnClickListener { goBack() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        build()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PAGE, page)
    }

    private fun goBack() {
        if (WatchLayer.consumeBack(this)) return
        if (page != SettingsPages.HOME) {
            page = SettingsPages.HOME
            build()
        } else finish()
    }

    fun open(next: String) {
        page = next
        build()
    }

    fun build() {
        list.removeAllViews()
        titleView.text = SettingsPages.title(page)
        val rows = SettingsRows(this, list)
        when (page) {
            SettingsPages.GENERAL -> SettingsPages.general(this, rows)
            SettingsPages.AV -> SettingsPages.av(this, rows)
            SettingsPages.PRIVACY -> SettingsPages.privacy(this, rows)
            SettingsPages.ABOUT -> SettingsPages.about(this, rows)
            SettingsPages.NEWS -> SettingsNews.page(rows)
            else -> SettingsPages.home(this, rows)
        }
    }

    fun qualityItem(rows: SettingsRows, title: String, get: () -> Int, set: (Int) -> Unit) {
        val names = Prefs.qualityHeights.map { Prefs.qualityName(it) }.toTypedArray()
        rows.item(title, Prefs.qualityName(get())) {
            AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(names, Prefs.qualityHeights.indexOf(get()).coerceAtLeast(0)) { dlg, w ->
                    dlg.dismiss(); set(Prefs.qualityHeights[w]); build()
                }.setNegativeButton("ยกเลิก", null).show()
        }
    }

    fun commonLangs() = listOf(
        "" to "อัตโนมัติ", "th" to "ไทย", "en" to "อังกฤษ", "ja" to "ญี่ปุ่น", "ko" to "เกาหลี",
        "zh" to "จีน", "es" to "สเปน", "fr" to "ฝรั่งเศส", "de" to "เยอรมัน", "pt" to "โปรตุเกส",
        "ru" to "รัสเซีย", "id" to "อินโดนีเซีย", "vi" to "เวียดนาม",
    )
    fun langOptions(current: String): List<Pair<String, String>> {
        val base = commonLangs()
        return if (current.isNotBlank() && base.none { it.first == current }) {
            base.take(1) + listOf(current to Captions.displayLanguage(current)) + base.drop(1)
        } else base
    }
    fun captionLangName() = if (Prefs.ccLanguage.isBlank()) "อัตโนมัติ" else Captions.displayLanguage(Prefs.ccLanguage)
    fun audioLangName() = if (Prefs.audioLanguage.isBlank()) "ต้นฉบับ (อัตโนมัติ)" else Captions.displayLanguage(Prefs.audioLanguage)

    companion object {
        private const val KEY_PAGE = "settings_page"
    }
}
