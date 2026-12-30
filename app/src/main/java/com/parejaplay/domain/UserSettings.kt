package com.parejaplay.domain

enum class BubbleSize(val label: String, val dp: Int) {
    SMALL("Pequeña", 48), MEDIUM("Mediana", 64), LARGE("Grande", 84)
}

/** Calidad al compartir pantalla: lado largo en píxeles, fotogramas por segundo y tope de datos. */
enum class ShareQuality(val label: String, val longEdge: Int, val fps: Int, val bitrate: Int) {
    LOW("Baja", 640, 10, 300_000),
    MEDIUM("Media", 960, 15, 700_000),
    HIGH("Alta", 1280, 20, 1_300_000)
}

/** Volumen de los efectos de sonido (0 = apagados). */
enum class FxVolume(val label: String, val gain: Float) {
    OFF("No", 0f), LOW("Bajo", 0.35f), MEDIUM("Medio", 0.65f), HIGH("Alto", 1f)
}

/** Nivel inicial de los controles de volumen: voz de la pareja y sonido de su pantalla (0-100). */
enum class Level(val label: String, val voice: Int, val screen: Int) {
    LOW("Bajo", 30, 30), MEDIUM("Medio", 50, 60), HIGH("Alto", 75, 90)
}

data class UserSettings(
    val bubble: BubbleSize = BubbleSize.SMALL,
    val quality: ShareQuality = ShareQuality.MEDIUM,
    val shareAudio: Boolean = true,
    val fx: FxVolume = FxVolume.MEDIUM,
    val voiceLevel: Level = Level.MEDIUM,
    val screenLevel: Level = Level.MEDIUM,
    val controlPlayer: Boolean = true
)
