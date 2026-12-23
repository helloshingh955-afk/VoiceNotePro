package com.abhishek.voicenote

object AudioEngine {
    init {
        System.loadLibrary("denoise_engine")
    }

    @JvmStatic
    external fun denoisePcm16(pcmData: ShortArray, sampleRate: Int, thresholdDb: Float)
}
