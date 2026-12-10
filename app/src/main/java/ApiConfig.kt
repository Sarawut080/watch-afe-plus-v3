package com.example.watchsepawv2.presentation

/**
 * รวม base URL ของหลังบ้านไว้ที่เดียว
 *
 * เดิมแต่ละไฟล์ hardcode URL ของตัวเอง 8 จุด ตอนย้าย deploy ต้องตามแก้ทุกไฟล์
 * ตอนนี้แก้ที่ BASE_URL บรรทัดเดียวพอ (ค่าเป็นตัวเดิม ไม่ได้เปลี่ยนปลายทาง)
 */
object ApiConfig {
    const val BASE_URL = "https://afe-plus-v3-production.up.railway.app/"
}
