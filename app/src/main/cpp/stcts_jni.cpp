#include <jni.h>
#include <vector>
#include <brotli/encode.h>
#include <brotli/decode.h>

static jbyteArray fail(JNIEnv* env, const char* message) {
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), message);
    return nullptr;
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_itantra_stcts_BrotliNative_compress(JNIEnv* env, jobject, jbyteArray input) {
    if (input == nullptr) return fail(env, "Input buffer is null");
    const jsize size = env->GetArrayLength(input);
    if (size < 0 || size > 65534) return fail(env, "STCTS text exceeds bound");
    std::vector<uint8_t> source(size);
    env->GetByteArrayRegion(input, 0, size, reinterpret_cast<jbyte*>(source.data()));
    size_t capacity = BrotliEncoderMaxCompressedSize(size);
    std::vector<uint8_t> target(capacity);
    if (!BrotliEncoderCompress(5, 18, BROTLI_MODE_TEXT, size, source.data(), &capacity, target.data()))
        return fail(env, "Brotli encoding failed");
    auto result = env->NewByteArray(static_cast<jsize>(capacity));
    if (result) env->SetByteArrayRegion(result, 0, capacity, reinterpret_cast<jbyte*>(target.data()));
    return result;
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_org_itantra_stcts_BrotliNative_decompress(JNIEnv* env, jobject, jbyteArray input, jint expected) {
    if (input == nullptr) return fail(env, "Input buffer is null");
    const jsize size = env->GetArrayLength(input);
    if (size < 0 || size > 65534 || expected < 0 || expected > 65534)
        return fail(env, "STCTS content exceeds bound");
    std::vector<uint8_t> source(size), target(expected);
    env->GetByteArrayRegion(input, 0, size, reinterpret_cast<jbyte*>(source.data()));
    size_t length = expected;
    if (BrotliDecoderDecompress(size, source.data(), &length, target.data()) != BROTLI_DECODER_RESULT_SUCCESS || length != static_cast<size_t>(expected))
        return fail(env, "Invalid STCTS Brotli content");
    auto result = env->NewByteArray(expected);
    if (result) env->SetByteArrayRegion(result, 0, expected, reinterpret_cast<jbyte*>(target.data()));
    return result;
}
