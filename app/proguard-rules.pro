-keepclassmembers class * {
    @androidx.compose.runtime.Composable <methods>;
}

-keepattributes Signature
-keepattributes *Annotation*
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.**
-dontwarn javax.security.auth.**

-keep, includedescriptorclasses class com.google.wear.input.WearHapticFeedbackConstants { *; }
-keepclassmembers class com.google.wear.input.WearHapticFeedbackConstants { *; }

-keep class tv.danmaku.ijk.media.player.** { *; }
-dontwarn tv.danmaku.ijk.media.player.**
-dontwarn com.google.wear.input.WearHapticFeedbackConstants
-dontwarn com.xiaomi.miwear.input.WearHapticFeedbackConstants

-dontwarn org.apache.commons.compress.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn org.tukaani.xz.**

-keep class net.schmizz.** { *; }
-keep class com.hierynomus.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.**
-dontwarn javax.security.auth.**
-dontwarn org.ietf.jgss.**
-dontwarn sun.security.x509.**
-dontwarn net.i2p.crypto.eddsa.**
-dontwarn com.jcraft.jzlib.**
-keepattributes Signature
-keepattributes *Annotation*
