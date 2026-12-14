# Shrink & relocate BouncyCastle TLS 1.2 out of org.bouncycastle.* into x1c.bc.*
# to prevent BootClassLoader collisions with Android 4.0.4's /system/framework/bouncycastle.jar
# and keep the single API 15 DEX tiny (< 1.5 MB APK).

-dontoptimize
-allowaccessmodification
-repackageclasses 'x1c.bc'
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep our app classes & Activity entrypoints
-keep public class com.bambu.x1cmonitor.** { *; }

# Keep Android component entrypoints
-keep public class * extends android.app.Activity

# Suppress benign warnings from optional BouncyCastle / desktop JRE references
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn javax.security.**
-dontwarn java.lang.management.**
-dontwarn java.lang.invoke.**
-dontnote **
