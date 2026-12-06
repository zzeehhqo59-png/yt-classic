package com.bear.ytclassic

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Top-level categories and sub-screens for [SettingsActivity]. Every existing setting is placed. */
object SettingsPages {
    const val HOME = "home"
    const val GENERAL = "general"
    const val AV = "av"
    const val PRIVACY = "privacy"
    const val ABOUT = "about"
    const val NEWS = "news"

    fun title(page: String) = when (page) {
        GENERAL -> "ทั่วไป"
        AV -> "ค่ากำหนดวิดีโอและเสียง"
        PRIVACY -> "ความเป็นส่วนตัวและประวัติ"
        ABOUT -> "เกี่ยวกับ"
        NEWS -> "ข่าว"
        else -> "การตั้งค่า"
    }

    fun home(a: SettingsActivity, rows: SettingsRows) {
        rows.header("ค่ากำหนด")
        rows.category(R.drawable.ic_settings, "ทั่วไป", "โหมดมืด แท็บ Shorts และตัวเลือกทั่วไป") { a.open(GENERAL) }
        rows.category(R.drawable.ic_tune, "ค่ากำหนดวิดีโอและเสียง", "คุณภาพ การเล่น คำบรรยาย และการดาวน์โหลด") { a.open(AV) }
        rows.category(R.drawable.ic_globe, "ข่าว", "สำนักข่าว ข่าวเก่า เล่นถัดไป และฟังเสียงอย่างเดียว") { a.open(NEWS) }
        rows.header("ความเป็นส่วนตัว")
        rows.category(R.drawable.ic_history, "ความเป็นส่วนตัวและประวัติ", "ประวัติการดู การค้นหา รายการที่ซ่อนไว้ และการติดตาม") { a.open(PRIVACY) }
        rows.header("ความช่วยเหลือ")
        rows.category(R.drawable.ic_info, "เกี่ยวกับ", "เวอร์ชันและแหล่งข้อมูล") { a.open(ABOUT) }
        rows.category(R.drawable.ic_problem, "บันทึกปัญหา", "แอปหยุดทำงาน และการโหลด/เล่นที่ไม่สำเร็จ (เก็บในเครื่องเท่านั้น)") {
            a.startActivity(android.content.Intent(a, ProblemLogActivity::class.java))
        }
    }

    fun general(a: SettingsActivity, rows: SettingsRows) {
        rows.item("โหมดมืด", Prefs.themeNames[Prefs.theme]) {
            AlertDialog.Builder(a).setTitle("โหมดมืด")
                .setSingleChoiceItems(Prefs.themeNames, Prefs.theme) { dlg, w ->
                    dlg.dismiss(); if (w != Prefs.theme) Prefs.theme = w
                }.setNegativeButton("ยกเลิก", null).show()
        }
        rows.switch(
            "แสดงแท็บ Shorts ที่แถบด้านล่าง",
            "ปิดได้ แต่ยังเปิด Shorts จากแท็บช่องและการค้นหาได้",
            Prefs.showShortsTab,
        ) { Prefs.showShortsTab = it }
        rows.switch(
            "แสดงแถวเกี่ยวข้องที่สุด",
            "แถววิดีโอแนะนำจากช่องที่ติดตาม ด้านบนของแท็บการติดตาม",
            Prefs.showRelevantRow,
        ) { Prefs.showRelevantRow = it }
        val pipOk = android.os.Build.VERSION.SDK_INT >= 26
        rows.switch(
            "จอลอย (ภาพซ้อนภาพ)",
            if (pipOk) "ย่อวิดีโอเป็นจอเล็กลอยเมื่อกดปุ่มโฮมระหว่างเล่น" else "ต้องใช้ Android 8.0 ขึ้นไป",
            Prefs.pip,
            enabled = pipOk,
        ) { Prefs.pip = it }
        rows.switch("เล่นในเบื้องหลัง", "เสียงยังเล่นต่อเมื่อออกจากแอปหรือปิดหน้าจอ", Prefs.background) { Prefs.background = it }
    }

    fun av(a: SettingsActivity, rows: SettingsRows) {
        rows.header("การเล่น")
        rows.switch(
            "ปัดขึ้น/ลงเพื่อสลับเต็มจอ",
            "ปัดขึ้นบนวิดีโอในแนวตั้งเพื่อเข้าเต็มจอ ปัดลงในเต็มจอเพื่อกลับแนวตั้ง",
            Prefs.swipeFullscreen,
        ) { Prefs.swipeFullscreen = it }
        val sv = StableVolume.supported()
        rows.switch(
            "ปรับเสียงให้คงที่",
            if (sv) "ลดเสียงที่ดังเกินและยกเสียงที่เบา ให้ฟังได้ระดับใกล้เคียงกันทุกคลิป" else "ต้องใช้ Android 9 ขึ้นไป",
            Prefs.stableVolume && sv, enabled = sv,
        ) { Prefs.stableVolume = it; StableVolume.refresh() }
        rows.header("คุณภาพวิดีโอ")
        a.qualityItem(rows, "คุณภาพเริ่มต้นเมื่อใช้ Wi-Fi", { Prefs.qualityWifi }) { Prefs.qualityWifi = it }
        a.qualityItem(rows, "คุณภาพเริ่มต้นเมื่อใช้เน็ตมือถือ", { Prefs.qualityMobile }) { Prefs.qualityMobile = it }
        rows.note("อัตโนมัติ = ปรับความละเอียดตามความเร็วเน็ต เปลี่ยนคุณภาพได้ทุกเมื่อจากปุ่มคุณภาพในหน้าวิดีโอ")

        rows.header("คำบรรยายและเสียง")
        rows.switch("แสดงคำบรรยาย", "เปิดคำบรรยายอัตโนมัติเมื่อวิดีโอมีคำบรรยาย", Prefs.ccEnabled) { Prefs.ccEnabled = it }
        rows.item("ภาษาคำบรรยาย", a.captionLangName()) {
            val opts = a.langOptions(Prefs.ccLanguage)
            AlertDialog.Builder(a).setTitle("ภาษาคำบรรยาย")
                .setSingleChoiceItems(opts.map { it.second }.toTypedArray(), opts.indexOfFirst { it.first == Prefs.ccLanguage }.coerceAtLeast(0)) { dlg, w ->
                    dlg.dismiss(); Prefs.ccLanguage = opts[w].first; a.build()
                }.setNegativeButton("ยกเลิก", null).show()
        }
        SettingsCaptions.add(a, rows, a.list, a::build)
        rows.item("ภาษาเสียงที่ชอบ", a.audioLangName()) {
            val opts = a.langOptions(Prefs.audioLanguage)
            AlertDialog.Builder(a).setTitle("ภาษาเสียงที่ชอบ")
                .setSingleChoiceItems(opts.map { it.second }.toTypedArray(), opts.indexOfFirst { it.first == Prefs.audioLanguage }.coerceAtLeast(0)) { dlg, w ->
                    dlg.dismiss(); Prefs.audioLanguage = opts[w].first; a.build()
                }.setNegativeButton("ยกเลิก", null).show()
        }
        rows.note("ถ้าวิดีโอไม่มีภาษาที่เลือก จะใช้คำบรรยายอัตโนมัติ และใช้แทร็กเสียงต้นฉบับ")

        rows.header("การดาวน์โหลด")
        val dlNames = Prefs.qualityHeights.map { Prefs.qualityName(it, "สูงสุดที่มี") }.toTypedArray()
        rows.item("คุณภาพการดาวน์โหลดเริ่มต้น", Prefs.qualityName(Prefs.dlQuality, "สูงสุดที่มี")) {
            AlertDialog.Builder(a).setTitle("คุณภาพการดาวน์โหลดเริ่มต้น")
                .setSingleChoiceItems(dlNames, Prefs.qualityHeights.indexOf(Prefs.dlQuality).coerceAtLeast(0)) { dlg, w ->
                    dlg.dismiss(); Prefs.dlQuality = Prefs.qualityHeights[w]; a.build()
                }.setNegativeButton("ยกเลิก", null).show()
        }
        rows.switch("ดาวน์โหลดเฉพาะเสียง", "เลือกไฟล์เสียง (m4a) เป็นค่าเริ่มต้น เหมาะกับเพลงและพอดแคสต์", Prefs.dlAudioOnly) { Prefs.dlAudioOnly = it }
        rows.switch("ถามคุณภาพทุกครั้ง", "แสดงตัวเลือกคุณภาพก่อนเริ่มดาวน์โหลด", Prefs.dlAsk) { Prefs.dlAsk = it }
        rows.switch("ดาวน์โหลดคำบรรยายด้วย", "บันทึกคำบรรยายภาษาที่เลือกและภาษาต้นฉบับไว้ดูแบบออฟไลน์", Prefs.dlSubs) { Prefs.dlSubs = it }
        rows.item("เมื่อใช้เน็ตมือถือ", DlNetworkPolicy.name(Prefs.dlMobile)) {
            AlertDialog.Builder(a).setTitle("ดาวน์โหลดเมื่อใช้เน็ตมือถือ")
                .setSingleChoiceItems(DlNetworkPolicy.names, Prefs.dlMobile.coerceIn(0, 2)) { dlg, w -> dlg.dismiss(); Prefs.dlMobile = w; a.build() }
                .setNegativeButton("ยกเลิก", null).show()
        }
        rows.switch(
            "บันทึกลงเครื่อง",
            "เสียงไปที่ Music/YT Classic วิดีโอไปที่ Movies/YT Classic — แอปเพลงและแกลเลอรีเห็นได้ และไฟล์ยังอยู่หลังถอนการติดตั้งแอป",
            Prefs.saveToDevice,
        ) {
            if (it && DeviceSave.needsLegacyWrite() && !DeviceSave.hasLegacyWrite(a)) DeviceSave.requestLegacyWrite(a)
            Prefs.saveToDevice = it
            a.build()
        }
        val dir = Downloads.dir(a).path
        val where = if (Prefs.saveToDevice)
            "เสียง: Music/YT Classic\nวิดีโอ: Movies/YT Classic\nแอปเพลงและแกลเลอรีเห็นได้ และไฟล์ยังอยู่หลังถอนการติดตั้งแอป"
        else
            "พื้นที่ของแอปนี้:\n\n$dir\n\nดูได้ที่ แท็บคุณ > การดาวน์โหลด\nไฟล์จะถูกลบเมื่อถอนการติดตั้งแอป"
        rows.item("ตำแหน่งที่บันทึก", if (Prefs.saveToDevice) "Music/YT Classic และ Movies/YT Classic" else dir.substringAfter("/emulated/0/").let { if (it == dir) dir else "ที่เก็บข้อมูลภายใน/$it" }) {
            AlertDialog.Builder(a).setTitle("ตำแหน่งที่บันทึก").setMessage(where).setPositiveButton("ตกลง", null).show()
        }
    }

    fun privacy(a: SettingsActivity, rows: SettingsRows) {
        rows.switch(
            "หยุดประวัติการดูชั่วคราว",
            "วิดีโอที่ดูต่อจากนี้จะไม่ถูกบันทึกในประวัติการดูและไม่ใช้แนะนำวิดีโอ",
            Prefs.historyPaused,
        ) { Prefs.historyPaused = it }
        rows.item("ล้างประวัติการดู", "ลบวิดีโอทั้งหมดในประวัติการดูของเครื่องนี้") { confirmClearHistory(a) {} }
        rows.switch(
            "แสดงจำนวนไม่ชอบ (ประมาณการ)",
            "ดึงตัวเลขประมาณการจาก Return YouTube Dislike (บริการภายนอก) โดยส่งรหัสวิดีโอที่เปิดไปที่ returnyoutubedislikeapi.com ไม่ส่งข้อมูลอื่น",
            Prefs.showDislikes,
        ) { Prefs.showDislikes = it }
        rows.item("ล้างประวัติการค้นหา", "ลบคำที่เคยค้นหาทั้งหมด") {
            AlertDialog.Builder(a).setTitle("ล้างประวัติการค้นหาใช่ไหม")
                .setMessage("คำที่เคยค้นหาทั้งหมดจะถูกลบออกจากเครื่องนี้")
                .setPositiveButton("ล้าง") { _, _ -> SearchHistory.clear(); Toast.makeText(a, "ล้างประวัติการค้นหาแล้ว", Toast.LENGTH_SHORT).show() }
                .setNegativeButton("ยกเลิก", null).show()
        }
        rows.switch(
            "ซ่อนวิดีโอที่ดูไม่ได้",
            "ซ่อนวิดีโอเฉพาะสมาชิก วิดีโอที่ต้องซื้อ วิดีโอรอเปิดตัว/รอฉาย และวิดีโอส่วนตัวหรือถูกลบ ออกจากหน้าแรก การติดตาม การค้นหา หน้าช่อง และวิดีโอถัดไป",
            Prefs.hideUnplayable,
        ) { Prefs.hideUnplayable = it }
        val hidden = HiddenRecs.count()
        rows.item(
            "ล้างรายการที่ซ่อนไว้",
            if (hidden == 0) "ไม่มีวิดีโอหรือช่องที่ซ่อนจากหน้าแรก"
            else "วิดีโอและช่องที่เลือก \"ไม่สนใจ\" หรือ \"ไม่แนะนำช่องนี้\" $hidden รายการ จะกลับมาแนะนำในหน้าแรกได้อีก",
        ) {
            AlertDialog.Builder(a).setTitle("ล้างรายการที่ซ่อนไว้ใช่ไหม")
                .setMessage("วิดีโอและช่องที่ซ่อนไว้จะกลับมาแสดงในหน้าแรกได้อีก")
                .setNegativeButton("ยกเลิก", null)
                .setPositiveButton("ล้าง") { _, _ ->
                    a.lifecycleScope.launch {
                        withContext(Dispatchers.IO) { HiddenRecs.clear() }
                        Toast.makeText(a, "ล้างรายการที่ซ่อนไว้แล้ว", Toast.LENGTH_SHORT).show()
                        a.build()
                    }
                }.show()
        }
        rows.header("การติดตาม")
        rows.item("นำเข้าการติดตาม", "จากไฟล์ NewPipe (.json), subscriptions.csv หรือไฟล์ .zip จาก Google Takeout") { a.pickImport() }
        rows.item("ส่งออกการติดตาม", "บันทึกช่องที่ติดตามอยู่ ${Subs.count()} ช่อง เป็นไฟล์ .json (นำเข้ากลับได้ทั้ง YT Classic และ NewPipe)") {
            a.pickExport()
        }
        rows.header("สำรองข้อมูล")
        rows.item("สำรองข้อมูลทั้งหมด", "ช่องที่ติดตาม ประวัติ เพลย์ลิสต์ วิดีโอที่ชอบ กลุ่มช่อง และการตั้งค่า เป็นไฟล์เดียว") { a.pickBackup() }
        rows.item("กู้คืนจากไฟล์สำรอง", "เลือกได้ว่าจะรวมกับข้อมูลเดิมหรือแทนที่ทั้งหมด") { a.pickRestore() }
    }

    fun about(a: SettingsActivity, rows: SettingsRows) {
        val ver = runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrDefault("")
        rows.item("เวอร์ชัน", "YT Classic $ver") {}
        rows.item("แหล่งข้อมูล", "ข้อมูลวิดีโอจาก YouTube ผ่าน NewPipe Extractor · ข้อมูลของคุณเก็บไว้ในเครื่องนี้เท่านั้น" +
            if (Prefs.showDislikes) " · เปิดจำนวนไม่ชอบอยู่: รหัสวิดีโอที่เปิดจะถูกส่งไปที่ Return YouTube Dislike" else "") {}
        rows.item("จำนวนไม่ชอบ", "ตัวเลขประมาณการจาก Return YouTube Dislike (returnyoutubedislike.com) ไม่ใช่ตัวเลขจริงจาก YouTube · " +
            if (Prefs.showDislikes) "เปิดอยู่" else "ปิดอยู่ เปิดได้ที่ ความเป็นส่วนตัวและประวัติ") {
            a.openElsewhere("https://returnyoutubedislike.com")
        }
    }
}
