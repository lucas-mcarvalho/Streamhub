# métodos chamados pelo JavaScript do app (window.Native)
-keepclassmembers class com.streamhub.anime.Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# libtorrent: a parte nativa chama as classes Java pelo nome
-keep class org.libtorrent4j.swig.** { *; }
-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**

# o player cria o decodificador do FFmpeg pelo nome (DefaultRenderersFactory, modo de extensões ligado)
-keep class androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer { <init>(...); }
-keep class androidx.media3.decoder.ffmpeg.FfmpegLibrary { *; }
