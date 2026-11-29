-dontobfuscate
-dontoptimize
-keep class io.github.electroheavenvn.zaloxposed.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses
-keep class org.luckypray.dexkit.query.matchers.** { *; }
-keepclassmembers class org.luckypray.dexkit.query.matchers.** { *; }

# Ketch ships an empty consumer proguard file; its Room implementation class is
# instantiated reflectively and must survive minification.
-keep class com.ketch.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class * extends androidx.work.ListenableWorker { *; }
-dontwarn androidx.room.**