# Keep TDLib JNI bridge and generated TdApi types intact under R8/ProGuard
-keep class org.drinkless.tdlib.** { *; }
-keepclassmembers class org.drinkless.tdlib.** { *; }
-dontwarn org.drinkless.tdlib.**

# Keep ZXing core QR encoder
-keep class com.google.zxing.qrcode.** { *; }
-dontwarn com.google.zxing.**

# Keep libbox JNI bridge and Go/sing-box callbacks
-keep class io.nekohasekai.libbox.** { *; }
-keepclassmembers class io.nekohasekai.libbox.** { *; }
-dontwarn io.nekohasekai.libbox.**
