package com.streamhub.hub

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.os.Build
import android.view.Display

/**
 * O que esta TV reproduz bem: a resolução máxima (da tela e do decodificador de vídeo), HEVC, AV1 e Dolby Vision.
 * A ordem das fontes usa isso: 4K na frente numa TV 4K, 1080p numa TV Full HD ou TV box simples.
 */
object Device {
    var maxResolution = 1080
        private set
    var hevc = true
        private set
    var av1 = false
        private set
    var dolbyVision = false
        private set

    fun init(ctx: Context) {
        try {
            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
            fun hw(mime: String) = codecs.filter { c -> c.supportedTypes.any { it.equals(mime, true) } }
                .filter { Build.VERSION.SDK_INT < 29 || it.isHardwareAccelerated }
            val hevcCodecs = hw("video/hevc")
            hevc = hevcCodecs.isNotEmpty()
            av1 = hw("video/av01").isNotEmpty()
            dolbyVision = hw("video/dolby-vision").isNotEmpty()
            // maior altura que o decodificador de vídeo aguenta (HEVC, senão H.264)
            val video = (hevcCodecs.ifEmpty { hw("video/avc") }).mapNotNull { c ->
                runCatching { c.getCapabilitiesForType(c.supportedTypes.first { t -> t.startsWith("video/") }).videoCapabilities.supportedHeights.upper }.getOrNull()
            }.maxOrNull() ?: 1080
            // e o que a tela mostra (no Android 6+ a TV informa os modos; algumas dizem 1080 mesmo sendo 4K)
            val display = (ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
            val screen = if (Build.VERSION.SDK_INT >= 23) display?.supportedModes?.maxOfOrNull { minOf(it.physicalWidth, it.physicalHeight) } ?: 1080 else 1080
            maxResolution = when {
                video >= 2160 && screen >= 2160 -> 2160
                video >= 1080 -> 1080
                else -> 720
            }
        } catch (_: Exception) {
            // aparelho que não informa: fica no seguro (1080p, HEVC)
        }
    }
}
