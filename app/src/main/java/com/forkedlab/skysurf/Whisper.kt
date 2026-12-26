package com.forkedlab.skysurf

import com.forkedlab.skysurf.core.Hearing
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Whisper on Groq writes down what was said. Null on any trouble, and then the phone's own text is used. Not on the main thread. */
object Whisper {
    // Each has its own free daily share, so the second one takes over when the first is used up.
    private val models = listOf("whisper-large-v3-turbo", "whisper-large-v3")

    fun hear(key: String, sound: ByteArray, prompt: String, trouble: (String) -> Unit): String? {
        val said = Hearing.trim(sound)
        if (said.isEmpty()) return null
        val wav = Hearing.wav(said)
        for (model in models) {
            try {
                val edge = "jarvis${System.nanoTime()}"
                val c = URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection() as HttpURLConnection
                c.connectTimeout = 2500; c.readTimeout = 4000; c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer $key")
                c.setRequestProperty("User-Agent", "Jarvis")
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$edge")
                c.outputStream.use { o ->
                    fun part(head: String, body: ByteArray) {
                        o.write("--$edge\r\nContent-Disposition: form-data; $head\r\n\r\n".toByteArray()); o.write(body); o.write("\r\n".toByteArray())
                    }
                    part("name=\"model\"", model.toByteArray())
                    part("name=\"language\"", "en".toByteArray())
                    part("name=\"temperature\"", "0".toByteArray())
                    part("name=\"prompt\"", prompt.toByteArray())
                    part("name=\"file\"; filename=\"say.wav\"\r\nContent-Type: audio/wav", wav)
                    o.write("--$edge--\r\n".toByteArray())
                }
                when (c.responseCode) {
                    200 -> return JSONObject(c.inputStream.bufferedReader().readText()).getString("text")
                    429 -> continue
                    401, 403 -> { trouble("Your Groq key was not accepted"); return null }
                    else -> return null
                }
            } catch (_: Exception) { return null }
        }
        trouble("Free Whisper is used up for now")
        return null
    }
}
