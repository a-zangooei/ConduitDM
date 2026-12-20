# Preserve source file & line numbers for readable release stack traces
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature,*Annotation*,EnclosingMethod,InnerClasses

# Keep TDLib JNI bridge and generated TdApi types intact under R8
-keep class org.drinkless.tdlib.** { *; }
-keepclassmembers class org.drinkless.tdlib.** { *; }
-dontwarn org.drinkless.tdlib.**

# Keep libbox (sing-box) JNI bridge and Go callbacks intact under R8
-keep class io.nekohasekai.libbox.** { *; }
-keepclassmembers class io.nekohasekai.libbox.** { *; }
-dontwarn io.nekohasekai.libbox.**

# Keep ZXing core QR encoder/decoder classes
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# Keep Android entry points referenced by AndroidManifest.xml
-keep public class com.example.ConduitApplication { public <init>(); }
-keep public class com.example.MainActivity { public <init>(); }
-keep public class com.example.engine.proxy.ConduitVpnService { public <init>(); }
-keep public class com.example.service.DownloadForegroundService { public <init>(); }
-keep public class com.example.service.ScheduleSystemBroadcastReceiver { public <init>(); }

# Keep WorkManager worker constructors instantiated via reflection
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep Room database, generated implementation, DAOs, and entity schemas
-keep class * extends androidx.room.RoomDatabase
-keep class com.example.data.local.ConduitDatabase_Impl { *; }
-keep @androidx.room.Entity class com.example.data.local.** { *; }
-keep @androidx.room.Dao interface com.example.data.local.** { *; }

# Preserve enum values() / valueOf() for serialization & DB converters
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
