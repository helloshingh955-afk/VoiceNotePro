#include <jni.h>
#include <cmath>
#include <algorithm>

extern "C" JNIEXPORT void JNICALL
Java_com_abhishek_voicenote_AudioEngine_denoisePcm16(
        JNIEnv* env,
        jobject /* this */,
        jshortArray pcmData,
        jint sampleRate,
        jfloat thresholdDb) {
    jsize len = env->GetArrayLength(pcmData);
    if (len <= 0) return;

    jshort* samples = env->GetShortArrayElements(pcmData, nullptr);
    if (!samples) return;

    // Gentle high-pass filter (~85 Hz) to remove only low rumble/wind
    float rc = 1.0f / (2.0f * 3.14159265f * 85.0f);
    float dt = 1.0f / static_cast<float>(sampleRate);
    float alpha = rc / (rc + dt);

    float prevIn = 0.0f;
    float prevOut = 0.0f;
    float gateLinear = std::pow(10.0f, thresholdDb / 20.0f) * 32767.0f;
    float envGain = 1.0f;

    for (jsize i = 0; i < len; ++i) {
        float x = static_cast<float>(samples[i]);
        float y = alpha * (prevOut + x - prevIn);
        prevIn = x;
        prevOut = y;

        // Soft noise gate: never mute normal voice, only gently lower silence floor
        float targetGain = (std::abs(y) < gateLinear) ? 0.35f : 1.0f;
        envGain = envGain * 0.985f + targetGain * 0.015f;

        // Mild vocal gain boost (1.4x) so recorded voice is loud and clear
        float out = std::clamp(y * envGain * 1.4f, -32767.0f, 32767.0f);
        samples[i] = static_cast<jshort>(out);
    }

    env->ReleaseShortArrayElements(pcmData, samples, 0);
}
