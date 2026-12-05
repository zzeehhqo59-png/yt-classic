package com.bear.ytclassic

/** Settings > ข่าว (6.3.8): one switch per news rule. News = official list + YouTube category of opened videos. */
object SettingsNews {
    fun page(rows: SettingsRows) {
        rows.header("หน้าแรก")
        rows.switch("ไม่แนะนำข่าวเก่า", "ข่าวจากสำนักข่าวที่เก่ากว่า 2 วัน หรือไม่รู้วันที่ลง จะไม่ขึ้นในหน้าแรก", NewsPrefs.oldHome) { NewsPrefs.oldHome = it }
        rows.switch("ลดอันดับข่าวจากช่องทั่วไป", "ข่าวจากช่องที่ไม่ใช่สำนักข่าวจะอยู่ท้ายรายการ (ไม่ซ่อน)", NewsPrefs.demoteAmateur) { NewsPrefs.demoteAmateur = it }
        rows.switch("ข่าวไม่ทำให้คำแนะนำเพี้ยน", "ข่าวที่ดูแล้วไม่นำไปใช้แนะนำวิดีโอ", NewsPrefs.signals) { NewsPrefs.signals = it }
        rows.switch("ป้ายสำนักข่าว", "แสดงป้าย \"สำนักข่าว\" ในหน้าแรก หน้าช่อง และช่องในผลการค้นหา", NewsPrefs.badge) { NewsPrefs.badge = it }
        rows.header("ค้นหา")
        rows.switch("สำนักข่าวขึ้นก่อน", "เมื่อผลการค้นหามีสำนักข่าวตั้งแต่ 3 รายการ ให้สำนักข่าวขึ้นก่อน", NewsPrefs.search) { NewsPrefs.search = it }
        rows.header("การเล่น")
        rows.switch("เล่นถัดไปไม่ต่อด้วยข่าว", "ถ้าคลิปที่ดูอยู่ไม่ใช่ข่าว วิดีโอที่เกี่ยวข้องและการเล่นอัตโนมัติจะไม่มีข่าว (คิวที่คุณเพิ่มเองไม่เปลี่ยน)", NewsPrefs.autoplay) { NewsPrefs.autoplay = it }
        rows.switch("ปุ่มฟังเสียงอย่างเดียว", "แสดงปุ่มฟังเสียงอย่างเดียวบนวิดีโอ เฉพาะคลิปข่าว", NewsPrefs.audioButton) { NewsPrefs.audioButton = it }
        rows.switch("ข่าวไม่จำตำแหน่งที่ดูค้าง", "คลิปข่าวเริ่มจากต้นทุกครั้ง และไม่แสดงแถบสีแดงที่ดูไปแล้ว", NewsPrefs.noResume) { NewsPrefs.noResume = it }
        rows.header("Shorts")
        rows.switch("ไม่เอาข่าวเก่าใน Shorts", "Shorts จากสำนักข่าวที่เก่ากว่า 2 วันจะไม่ขึ้น", NewsPrefs.shorts) { NewsPrefs.shorts = it }
    }
}
