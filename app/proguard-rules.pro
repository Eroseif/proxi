# PROXI: keep our own code (Room, services, receivers) intact; shrink everything else.
-keep class app.proxi.** { *; }
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.annotations.**
