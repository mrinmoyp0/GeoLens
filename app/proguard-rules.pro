# Keep CameraX, Play Services, ExifInterface, and Kotlin Enums intact under R8
-keep class androidx.camera.** { *; }
-keep class androidx.camera.extensions.** { *; }
-keep class com.google.android.gms.** { *; }
-keep class androidx.exifinterface.** { *; }
-keep class com.gpsmapcamera.app.BuildConfig { *; }

-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Remove verbose debug logs in release for lower overhead on low-end devices
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}
