# 保留内置界面调用的原生桥接方法。
-keepclassmembers class com.loolc.class_app.NativeApi {
    @android.webkit.JavascriptInterface <methods>;
}
