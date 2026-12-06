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
        if (uri != null) transfer("นำเข้าไม่ได้: ไฟล์นี้ไม่ใช่ไฟล์การติดตามของ NewPipe (.json) subscriptions.csv หรือ .zip จาก Takeout") {
            val r = Subs.importFile(applicationContext, uri)
            "นำเข้าแล้ว ${r.added} ช่อง" + if (r.existing > 0) " (ติดตามอยู่แล้ว ${r.existing} ช่อง)" else ""
        }
    }
    private val exportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) transfer("ส่งออกไม่สำเร็จ") { "ส่งออกแล้ว ${Subs.exportFile(applicationContext, uri)} ช่อง" }
    }

    // 6.3.9 สำรองข้อมูลทั้งหมด / กู้คืน
    private val backupPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) transfer("สำรองข้อมูลไม่สำเร็จ") { BackupIo.export(applicationContext, uri) }
    }
    private val restorePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val parsed = try { BackupIo.read(applicationContext, uri) } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                Toast.makeText(this@SettingsActivity, (e as? BackupCore.NotBackup)?.message ?: "อ่านไฟล์สำรองไม่ได้", Toast.LENGTH_LONG).show(); return@launch
            }
            askRestore(parsed)
        }
    }

    fun pickBackup() {
        AlertDialog.Builder(this).setTitle("สำรองข้อมูลทั้งหมด")
            .setMessage("ช่องที่ติดตาม ประวัติการดู เพลย์ลิสต์ วิดีโอที่ชอบ กลุ่มช่อง และการตั้งค่า จะถูกบันทึกเป็นไฟล์ .json ไฟล์เดียว (ไม่รวมไฟล์ที่ดาวน์โหลด)\n\nไฟล์นี้มีประวัติการดูและการค้นหาของคุณ เก็บไว้ในที่ปลอดภัย")
            .setPositiveButton("เลือกที่บันทึก") { _, _ -> backupPicker.launch(BackupCore.fileName(java.time.LocalDate.now())) }
            .setNegativeButton("ยกเลิก", null).show()
    }
    fun pickRestore() = restorePicker.launch(arrayOf("*/*"))

    /** Merge or replace is asked every time (bear's decision). */
    private fun askRestore(p: BackupCore.Parsed) {
        val from = if (p.appVersion.isNotBlank()) " (จาก YT Classic ${p.appVersion})" else ""
        AlertDialog.Builder(this).setTitle("กู้คืนจากไฟล์สำรอง$from")
            .setMessage("ในไฟล์มี\n${BackupCore.summary(p)}\n\nรวมกับข้อมูลเดิม: เพิ่มสิ่งที่ยังไม่มี ข้อมูลและการตั้งค่าเดิมยังอยู่\nแทนที่ทั้งหมด: ลบข้อมูลในเครื่องนี้แล้วใช้ข้อมูลในไฟล์แทน (ไฟล์ที่ดาวน์โหลดไม่ถูกลบ)")
            .setPositiveButton("รวมกับข้อมูลเดิม") { _, _ -> runRestore(p, false) }
            .setNeutralButton("แทนที่ทั้งหมด") { _, _ ->
                AlertDialog.Builder(this).setMessage("ลบช่องที่ติดตาม ประวัติ เพลย์ลิสต์ และวิดีโอที่ชอบในเครื่องนี้ แล้วใช้ข้อมูลในไฟล์แทนใช่ไหม")
                    .setPositiveButton("แทนที่ทั้งหมด") { _, _ -> runRestore(p, true) }.setNegativeButton("ยกเลิก", null).show()
            }
            .setNegativeButton("ยกเลิก", null).show()
    }

    private fun runRestore(p: BackupCore.Parsed, replace: Boolean) {
        transfer("กู้คืนไม่สำเร็จ ข้อมูลเดิมยังอยู่ครบ") {
            val r = BackupIo.restore(p, replace)
            Prefs.applyTheme()
            (if (replace) "แทนที่แล้ว: " else "กู้คืนแล้ว: ") + r.text()
        }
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
