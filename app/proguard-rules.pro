# Shizuku loads OfflineService by class name (UserServiceArgs ComponentName)
# in a separate process, outside normal app reachability analysis. Keep it,
# its AIDL stub, and the generated interface intact in release builds.
-keep class com.goingdark.app.shizuku.OfflineService { *; }
-keep class com.goingdark.app.shizuku.IOfflineService { *; }
-keep class com.goingdark.app.shizuku.IOfflineService$Stub { *; }
-keep class com.goingdark.app.shizuku.IOfflineService$Stub$Proxy { *; }
-keep class rikka.shizuku.ShizukuProvider { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.server.**
