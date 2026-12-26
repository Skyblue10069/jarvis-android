package com.forkedlab.skysurf.core

/** What is needed to have Whisper listen to a sentence once more. 16 kHz, 16 bit, one channel. No Android in here. */
object Hearing {
    private const val FRAME = 640 // 20 ms
    private fun sample(b: ByteArray, i: Int) = (b[2 * i + 1].toInt() shl 8) or (b[2 * i].toInt() and 255)

    /** Only the last thing that was said: what came before a long silence is another matter. Empty if there is no voice. */
    fun trim(b: ByteArray): ByteArray {
        val peaks = IntArray(b.size / FRAME) { f -> (f * FRAME / 2 until (f + 1) * FRAME / 2).maxOf { kotlin.math.abs(sample(b, it)) } }
        // Low enough to keep a soft voice, even after something loud.
        val loud = maxOf(200, minOf((peaks.maxOrNull() ?: 0) / 12, 700))
        var start = -1; var last = 0; var count = 0
        for (f in peaks.indices) if (peaks[f] > loud) {
            if (start < 0 || f - last > 150) { start = f; count = 0 }
            last = f; count++
        }
        if (count < 10) return ByteArray(0)
        return b.copyOfRange(maxOf(0, start - 20) * FRAME, b.size)
    }

    /** A sound file, with a quiet voice made as loud as a normal one. */
    fun wav(pcm: ByteArray): ByteArray {
        val n = pcm.size / 2
        var peak = 1
        for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(sample(pcm, i)))
        val gain = minOf(12f, maxOf(1f, 28000f / peak))
        val out = java.nio.ByteBuffer.allocate(44 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(16000).putInt(32000).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
        for (i in 0 until n) out.putShort((sample(pcm, i) * gain).toInt().coerceIn(-32767, 32767).toShort())
        return out.array()
    }

    /** Names it is likely to hear, so it spells them right. */
    fun prompt(names: List<String>): String =
        "Jarvis, a voice assistant on a phone. " + names.distinct().take(60).joinToString(", ").take(600)

    /** Whisper makes these up out of noise. */
    private val junk = setOf("", "you", "thank you", "thanks", "thanks for watching", "thank you for watching", "bye", "bye bye")

    /** Whisper's version of what the phone heard, unless it has nothing to say. */
    fun pick(phone: String, whisper: String?): String {
        val w = whisper?.trim()?.trimEnd('.')?.trim().orEmpty()
        return if (Screen.norm(w) in junk) phone else w
    }
}
