// Shim JNI tipis untuk pustaka Rust "mojocore" (lihat src/main/rust/mojocore).
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

extern int32_t mojo_hash_file(const uint8_t *path, size_t len, int32_t kind, uint8_t *out);
extern uint8_t *mojo_parse_lrc(const uint8_t *data, size_t len, size_t *out_len);
extern void mojo_free(uint8_t *p, size_t len);
extern int32_t mojo_skin_slim(const uint8_t *data, size_t len);

JNIEXPORT jbyteArray JNICALL
Java_git_artdeell_mojo_utils_RustCore_hashFile(JNIEnv *env, jclass cls, jbyteArray path, jboolean sha256) {
    jsize n = (*env)->GetArrayLength(env, path);
    jbyte *p = (*env)->GetByteArrayElements(env, path, NULL);
    if (p == NULL) return NULL;
    uint8_t out[32];
    int32_t r = mojo_hash_file((const uint8_t *) p, (size_t) n, sha256 ? 1 : 0, out);
    (*env)->ReleaseByteArrayElements(env, path, p, JNI_ABORT);
    if (r <= 0) return NULL;
    jbyteArray res = (*env)->NewByteArray(env, r);
    if (res != NULL) (*env)->SetByteArrayRegion(env, res, 0, r, (const jbyte *) out);
    return res;
}

JNIEXPORT jbyteArray JNICALL
Java_git_artdeell_mojo_utils_RustCore_parseLrc(JNIEnv *env, jclass cls, jbyteArray text) {
    jsize n = (*env)->GetArrayLength(env, text);
    jbyte *p = (*env)->GetByteArrayElements(env, text, NULL);
    if (p == NULL) return NULL;
    size_t outLen = 0;
    uint8_t *o = mojo_parse_lrc((const uint8_t *) p, (size_t) n, &outLen);
    (*env)->ReleaseByteArrayElements(env, text, p, JNI_ABORT);
    if (o == NULL) return NULL;
    jbyteArray res = (*env)->NewByteArray(env, (jsize) outLen);
    if (res != NULL) (*env)->SetByteArrayRegion(env, res, 0, (jsize) outLen, (const jbyte *) o);
    mojo_free(o, outLen);
    return res;
}

JNIEXPORT jint JNICALL
Java_git_artdeell_mojo_utils_RustCore_skinSlim(JNIEnv *env, jclass cls, jbyteArray png) {
    jsize n = (*env)->GetArrayLength(env, png);
    jbyte *p = (*env)->GetByteArrayElements(env, png, NULL);
    if (p == NULL) return -1;
    int32_t r = mojo_skin_slim((const uint8_t *) p, (size_t) n);
    (*env)->ReleaseByteArrayElements(env, png, p, JNI_ABORT);
    return r;
}
