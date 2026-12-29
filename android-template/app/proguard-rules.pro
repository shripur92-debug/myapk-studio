# Keep JavaScript bridge methods exposed to WebView
-keepclassmembers class com.studio.myapp.MainActivity$AndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
-keepattributes *Annotation*
