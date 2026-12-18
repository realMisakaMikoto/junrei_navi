# App-specific R8 rules. MapLibre, OkHttp, Firebase and kotlinx.serialization ship their own
# consumer rules, so nothing here is needed for them.

# AMap location SDK. It ships as a plain jar without rules of its own, and its native library
# looks classes up by name, so everything it brings keeps its name.
-keep class com.amap.api.location.** { *; }
-keep class com.amap.api.fence.** { *; }
-keep class com.amap.location.** { *; }
-keep class com.autonavi.aps.** { *; }
-keep class com.autonavi.jni.** { *; }
-keep class com.amap.apis.** { *; }
-keep class com.loc.** { *; }
# Two optional helpers the SDK refers to and does not ship; it works without them.
-dontwarn com.amap.ams.gnss.GnssSoftLocator
-dontwarn net.jafama.FastMath
