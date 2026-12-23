package it.daprod.dapxneutts

/** Ponte verso libneutts (C API ufficiale). CPU-only, telemetria spenta nel bridge. */
object Native {
    init { System.loadLibrary("dapxneutts") }

    interface StreamListener {
        /** Chunk PCM 24kHz mono. Ritorna false per fermare. */
        fun onChunk(samples: FloatArray): Boolean
        fun onWord(index: Int, text: String, startS: Double, endS: Double)
    }

    external fun version(): String
    external fun lastError(): String
    external fun open(dir: String, threads: Int): Boolean
    external fun close()
    external fun synthesize(text: String, lang: String, voicePath: String, transcript: String, seed: Long, listener: StreamListener?): FloatArray?
    external fun createVoice(encoder: String, samples: FloatArray, sampleRate: Int, transcript: String, lang: String, out: String): String
}
