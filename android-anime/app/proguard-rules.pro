# métodos chamados pelo JavaScript do app (window.Native)
-keepclassmembers class com.streamhub.anime.Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
