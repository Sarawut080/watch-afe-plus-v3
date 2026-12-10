# Samsung Health Sensor SDK (.aar) — เรียกผ่าน reflection/AIDL ภายใน
-keep class com.samsung.android.service.health.tracking.** { *; }
-dontwarn com.samsung.android.service.health.tracking.**
# TensorFlow Lite
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
# Manifest components (กัน R8 ตัด/เปลี่ยนชื่อ)
-keep class com.example.watchsepawv2.service.** { *; }
-keep class com.example.watchsepawv2.presentation.** { *; }
# OkHttp / Okio
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjdk.**
