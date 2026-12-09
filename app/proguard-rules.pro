-keepattributes JavascriptInterface
-keep class com.arpit.airajarvis.JarvisBridge { *; }
-keepclassmembers class com.arpit.airajarvis.JarvisBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.arpit.airajarvis.AiraCoreService { *; }
-keep class com.arpit.airajarvis.AiraPilotService { *; }
-keep class com.arpit.airajarvis.PilotBridge { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
