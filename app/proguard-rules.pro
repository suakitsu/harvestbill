# Keep Room entities, DAOs, database, farm models & parser models
-keep class com.pocket.autoledger.data.** { *; }
-keep class com.pocket.autoledger.farm.data.** { *; }
-keep class com.pocket.autoledger.farm.model.** { *; }
-keep class com.pocket.autoledger.parser.** { *; }
-keep class com.pocket.autoledger.classifier.** { *; }
-keep class com.pocket.autoledger.service.** { *; }

# Keep Android Services, Receivers & Activities referenced in AndroidManifest.xml
-keep public class * extends android.accessibilityservice.AccessibilityService
-keep public class * extends android.service.notification.NotificationListenerService
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver

# Keep ML Kit Chinese OCR & Play Services Tasks
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
