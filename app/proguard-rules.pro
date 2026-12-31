# App-specific R8 rules. MapLibre, OkHttp, Firebase and kotlinx.serialization ship their own
# consumer rules, so nothing here is needed for them.

# Baidu's map, search and location AARs look up classes and methods by name from native code.
-keep,allowoptimization class com.baidu.** { *; }
-keep interface com.baidu.** { *; }
# Some SDK authentication failures print the Android AK to logcat.
-maximumremovedandroidloglevel 6 class com.baidu.** { *; }
