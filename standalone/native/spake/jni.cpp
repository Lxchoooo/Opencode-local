// SPDX-License-Identifier: MIT
#include <jni.h>
#include <openssl/curve25519.h>
#include <openssl/mem.h>
#include <stdint.h>

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_muntashirakon_crypto_spake2_Spake2Context_nativeCreate(
        JNIEnv *env, jclass, jint role, jbyteArray my_name, jbyteArray peer_name) {
    jbyte *mine = env->GetByteArrayElements(my_name, nullptr);
    if (!mine) return 0;
    jbyte *peer = env->GetByteArrayElements(peer_name, nullptr);
    if (!peer) { env->ReleaseByteArrayElements(my_name, mine, JNI_ABORT); return 0; }
    SPAKE2_CTX *ctx = SPAKE2_CTX_new(role == 0 ? spake2_role_alice : spake2_role_bob,
        reinterpret_cast<uint8_t *>(mine), env->GetArrayLength(my_name),
        reinterpret_cast<uint8_t *>(peer), env->GetArrayLength(peer_name));
    env->ReleaseByteArrayElements(my_name, mine, JNI_ABORT);
    env->ReleaseByteArrayElements(peer_name, peer, JNI_ABORT);
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_io_github_muntashirakon_crypto_spake2_Spake2Context_nativeGenerate(
        JNIEnv *env, jclass, jlong handle, jbyteArray password) {
    jbyte *bytes = env->GetByteArrayElements(password, nullptr);
    if (!bytes) return nullptr;
    uint8_t message[SPAKE2_MAX_MSG_SIZE]; size_t length = 0;
    int ok = SPAKE2_generate_msg(reinterpret_cast<SPAKE2_CTX *>(handle), message, &length,
        sizeof(message), reinterpret_cast<uint8_t *>(bytes), env->GetArrayLength(password));
    env->ReleaseByteArrayElements(password, bytes, JNI_ABORT);
    if (!ok) return nullptr;
    jbyteArray result = env->NewByteArray(length);
    if (result) env->SetByteArrayRegion(result, 0, length, reinterpret_cast<jbyte *>(message));
    return result;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_io_github_muntashirakon_crypto_spake2_Spake2Context_nativeProcess(
        JNIEnv *env, jclass, jlong handle, jbyteArray message) {
    jbyte *bytes = env->GetByteArrayElements(message, nullptr);
    if (!bytes) return nullptr;
    uint8_t key[SPAKE2_MAX_KEY_SIZE]; size_t length = 0;
    int ok = SPAKE2_process_msg(reinterpret_cast<SPAKE2_CTX *>(handle), key, &length,
        sizeof(key), reinterpret_cast<uint8_t *>(bytes), env->GetArrayLength(message));
    env->ReleaseByteArrayElements(message, bytes, JNI_ABORT);
    if (!ok) { OPENSSL_cleanse(key, sizeof(key)); return nullptr; }
    jbyteArray result = env->NewByteArray(length);
    if (result) env->SetByteArrayRegion(result, 0, length, reinterpret_cast<jbyte *>(key));
    OPENSSL_cleanse(key, sizeof(key));
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_muntashirakon_crypto_spake2_Spake2Context_nativeDestroy(
        JNIEnv *, jclass, jlong handle) {
    SPAKE2_CTX_free(reinterpret_cast<SPAKE2_CTX *>(handle));
}
