#include <jni.h>
#include <algorithm>
#include <string>
#include <thread>
#include "whisper.h"

namespace {
void throw_java(JNIEnv *env, const char *message) {
    jclass error_class = env->FindClass("java/lang/IllegalStateException");
    if (error_class != nullptr) env->ThrowNew(error_class, message);
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_itantra_app_speech_WhisperTurboNative_nativeCreate(
        JNIEnv *env, jobject, jstring model_path) {
    if (model_path == nullptr) {
        throw_java(env, "Whisper model path is missing");
        return 0;
    }
    const char *path = env->GetStringUTFChars(model_path, nullptr);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    params.flash_attn = false;
    whisper_context *context = whisper_init_from_file_with_params(path, params);
    env->ReleaseStringUTFChars(model_path, path);
    if (context == nullptr) throw_java(env, "Whisper Large-v3-Turbo could not be loaded");
    return reinterpret_cast<jlong>(context);
}

extern "C" JNIEXPORT jstring JNICALL
Java_org_itantra_app_speech_WhisperTurboNative_nativeTranscribe(
        JNIEnv *env, jobject, jlong handle, jfloatArray audio, jstring prompt, jstring language) {
    auto *context = reinterpret_cast<whisper_context *>(handle);
    if (context == nullptr || audio == nullptr) {
        throw_java(env, "Whisper recognizer is not ready");
        return nullptr;
    }

    const jsize sample_count = env->GetArrayLength(audio);
    jfloat *samples = env->GetFloatArrayElements(audio, nullptr);
    const char *prompt_text = prompt == nullptr ? nullptr : env->GetStringUTFChars(prompt, nullptr);
    const char *lang_str = language == nullptr ? nullptr : env->GetStringUTFChars(language, nullptr);

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    const unsigned int hardware_threads = std::thread::hardware_concurrency();
    params.n_threads = static_cast<int>(hardware_threads == 0 ? 4 : std::min(6u, std::max(2u, hardware_threads)));
    params.language = (lang_str != nullptr && lang_str[0] != '\0') ? lang_str : "en";
    params.translate = false;
    params.detect_language = false;
    params.no_context = true;
    params.no_timestamps = true;
    params.single_segment = false;
    params.print_special = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.suppress_blank = true;
    params.suppress_nst = true;
    params.temperature = 0.0f;
    params.temperature_inc = 0.0f;
    params.greedy.best_of = 2;
    params.initial_prompt = prompt_text;
    params.carry_initial_prompt = true;

    whisper_reset_timings(context);
    const int result = whisper_full(context, params, samples, sample_count);
    env->ReleaseFloatArrayElements(audio, samples, JNI_ABORT);
    if (prompt_text != nullptr) env->ReleaseStringUTFChars(prompt, prompt_text);
    if (lang_str != nullptr) env->ReleaseStringUTFChars(language, lang_str);
    if (result != 0) {
        throw_java(env, "Whisper Large-v3-Turbo transcription failed");
        return nullptr;
    }

    std::string text;
    const int segments = whisper_full_n_segments(context);
    for (int index = 0; index < segments; ++index) {
        const char *segment = whisper_full_get_segment_text(context, index);
        if (segment != nullptr) text.append(segment);
    }
    return env->NewStringUTF(text.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_org_itantra_app_speech_WhisperTurboNative_nativeRelease(
        JNIEnv *, jobject, jlong handle) {
    auto *context = reinterpret_cast<whisper_context *>(handle);
    if (context != nullptr) whisper_free(context);
}
