// Shim JNI tipis untuk pustaka Rust "mojocore" (lihat src/main/rust/mojocore).
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

extern void mojo_pacer_config(int32_t fps, float hz);
extern int64_t mojo_recording_step(uint8_t *state, int32_t operation, int64_t value);
extern void mojo_pacer_wait(uintptr_t surface);
extern int32_t mojo_pacer_active(void);

__attribute__((visibility("default"))) int mojo_pacing_enabled(void) {
    return mojo_pacer_active();
}

JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_setPacing(JNIEnv *env, jclass cls, jint fps, jfloat hz) {
    mojo_pacer_config(fps, hz);
}

__attribute__((visibility("default"))) void mojo_pace_frame(void *surface) {
    mojo_pacer_wait((uintptr_t)surface);
}

extern uint8_t *mojo_catalog(int32_t op, const uint8_t *data, size_t len, size_t *out_len);
extern void mojo_motion(int32_t kind, float factor, float *out, size_t count);
extern void mojo_touch_batch(const float (*bounds)[4], size_t count, void *points, size_t len);
extern int32_t mojo_gyro_step(float *state, float x, float y, float z, float w,
                              float sensitivity, int32_t smooth, int32_t warmup);
extern void mojo_gamepad_joystick(float x, float y, float *out);
extern void mojo_gamepad_delta(double magnitude, double angle, double sensitivity,
                               double max_acceleration, double delta_nanos, float *out);
extern void mojo_hue_pixels(int32_t width, int32_t height, uint32_t *out);
extern void mojo_sv_pixels(int32_t width, int32_t height, uint32_t base, uint32_t *out);
extern void mojo_skin_mesh(int32_t face, float multiplier, float offset, float *out);

static void *direct_bytes(JNIEnv *env, jobject buffer, jlong bytes) {
    if (!buffer || (*env)->GetDirectBufferCapacity(env, buffer) < bytes) return NULL;
    void *p = (*env)->GetDirectBufferAddress(env, buffer);
    return (uintptr_t)p % sizeof(float) ? NULL : p;
}

JNIEXPORT jlong JNICALL
Java_git_artdeell_mojo_utils_RustCore_recordingStep(JNIEnv *env, jclass cls, jobject buffer,
                                                   jint operation, jlong value) {
    uint8_t *state = direct_bytes(env, buffer, 6 * sizeof(int64_t));
    if (!state) return INT64_MIN;
    return mojo_recording_step(state, operation, value);
}

JNIEXPORT jboolean JNICALL
Java_git_artdeell_mojo_utils_RustCore_touchBatch(JNIEnv *env, jclass cls, jobject buffer,
                                                jint count, jobject points, jint fingers) {
    if (count <= 0 || fingers <= 0 || fingers > 32) return JNI_FALSE;
    const float (*bounds)[4] = direct_bytes(env, buffer, (jlong)count * 16);
    void *data = direct_bytes(env, points, fingers * 12);
    if (!bounds || !data) return JNI_FALSE;
    mojo_touch_batch(bounds, count, data, fingers);
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_git_artdeell_mojo_utils_RustCore_gyroStep(JNIEnv *env, jclass cls, jobject buffer,
                                              jfloat x, jfloat y, jfloat z, jfloat w,
                                              jfloat sensitivity, jboolean smooth, jboolean warmup) {
    float *state = direct_bytes(env, buffer, 9 * sizeof(float));
    if (!state) return -1;
    return mojo_gyro_step(state, x, y, z, w, sensitivity, smooth, warmup);
}
JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_gamepadJoystick(JNIEnv *env, jclass cls,
                                                      jfloat x, jfloat y, jfloatArray out) {
    if (!out || (*env)->GetArrayLength(env, out) < 3) return;
    jfloat *values = (*env)->GetFloatArrayElements(env, out, NULL);
    if (!values) return;
    mojo_gamepad_joystick(x, y, values);
    (*env)->ReleaseFloatArrayElements(env, out, values, 0);
}

JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_gamepadDelta(JNIEnv *env, jclass cls,
                                                   jdouble magnitude, jdouble angle,
                                                   jdouble sensitivity, jdouble max_accel,
                                                   jlong delta_nanos, jobject out) {
    float *values = direct_bytes(env, out, 2 * sizeof(float));
    if (!values) return;
    mojo_gamepad_delta(magnitude, angle, sensitivity, max_accel, (double) delta_nanos, values);
}

JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_huePixels(JNIEnv *env, jclass cls,
                                                jint width, jint height, jintArray out) {
    if (width <= 0 || height <= 0 || !out) return;
    jsize count = (*env)->GetArrayLength(env, out);
    if (count < (jlong) width * height) return;
    jint *pixels = (*env)->GetIntArrayElements(env, out, NULL);
    if (!pixels) return;
    mojo_hue_pixels(width, height, (uint32_t *) pixels);
    (*env)->ReleaseIntArrayElements(env, out, pixels, 0);
}

JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_svPixels(JNIEnv *env, jclass cls,
                                               jint width, jint height, jint base, jintArray out) {
    if (width <= 0 || height <= 0 || !out) return;
    jsize count = (*env)->GetArrayLength(env, out);
    if (count < (jlong) width * height) return;
    jint *pixels = (*env)->GetIntArrayElements(env, out, NULL);
    if (!pixels) return;
    mojo_sv_pixels(width, height, (uint32_t) base, (uint32_t *) pixels);
    (*env)->ReleaseIntArrayElements(env, out, pixels, 0);
}

JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_skinMesh(JNIEnv *env, jclass cls,
                                               jint face, jfloat multiplier, jfloat offset,
                                               jfloatArray out) {
    if (!out || (*env)->GetArrayLength(env, out) < 8) return;
    jfloat *values = (*env)->GetFloatArrayElements(env, out, NULL);
    if (!values) return;
    mojo_skin_mesh(face, multiplier, offset, values);
    (*env)->ReleaseFloatArrayElements(env, out, values, 0);
}

typedef int32_t (*exchange_fn)(void *, int64_t, uint8_t *, size_t);
extern int32_t mojo_transfer(const uint8_t *data, size_t len, int64_t size, void *ctx, exchange_fn exchange);

extern int32_t mojo_hash_file(const uint8_t *path, size_t len, int32_t kind, uint8_t *out);
extern void mojo_long_hash(const uint8_t *input, size_t len, char out[28]);
extern int32_t mojo_verify_sha1(const uint8_t *path, size_t len, const uint8_t hex[40]);
extern uint8_t *mojo_parse_lrc(const uint8_t *data, size_t len, size_t *out_len);
extern void mojo_free(uint8_t *p, size_t len);
extern int32_t mojo_skin_slim(const uint8_t *data, size_t len);
extern int32_t mojo_lyric_index(const int64_t *times, size_t n, int64_t pos, int64_t slack);
extern size_t mojo_ui_start(void *env, void *surface, int32_t mode, uint32_t argb);
extern void mojo_ui_set_level(size_t h, int32_t level);
extern void mojo_ui_set_visible(size_t h, int32_t visible);
extern void mojo_ui_stop(size_t h);
extern void mojo_ui_set_style(size_t h, uint32_t track, uint32_t thumb, int32_t pressed);
extern int32_t mojo_render_circle(int32_t size, uint32_t argb, uint32_t *out);
extern uint8_t *mojo_zip_extract(const uint8_t *zip, size_t zip_len, const uint8_t *prefix, size_t prefix_len,
                                 const uint8_t *dest, size_t dest_len, int32_t *out_status, size_t *out_len);

JNIEXPORT jbyteArray JNICALL
Java_git_artdeell_mojo_utils_RustCore_catalog(JNIEnv *env, jclass cls, jint op, jbyteArray data) {
    jsize n = (*env)->GetArrayLength(env, data);
    jbyte *p = (*env)->GetByteArrayElements(env, data, NULL);
    if (!p) return NULL;
    size_t len = 0;
    uint8_t *out = mojo_catalog(op, (const uint8_t *)p, n, &len);
    (*env)->ReleaseByteArrayElements(env, data, p, JNI_ABORT);
    if (!out) return NULL;
    jbyteArray result = len <= INT32_MAX ? (*env)->NewByteArray(env, (jsize)len) : NULL;
    if (result && len) (*env)->SetByteArrayRegion(env, result, 0, len, (const jbyte *)out);
    mojo_free(out, len);
    return result;
}

JNIEXPORT jfloatArray JNICALL
Java_git_artdeell_mojo_utils_RustCore_motion(JNIEnv *env, jclass cls, jint kind, jfloat factor) {
    jfloat samples[257];
    mojo_motion(kind, factor, samples, 257);
    jfloatArray result = (*env)->NewFloatArray(env, 257);
    if (result) (*env)->SetFloatArrayRegion(env, result, 0, 257, samples);
    return result;
}

typedef struct {
    JNIEnv *env;
    jobject transport;
    jmethodID exchange;
    jbyteArray chunk;
} transfer_context;

static int32_t exchange_chunk(void *context, int64_t offset, uint8_t *out, size_t cap) {
    transfer_context *ctx = context;
    JNIEnv *env = ctx->env;
    jint n = (*env)->CallIntMethod(env, ctx->transport, ctx->exchange, (jlong)offset, ctx->chunk);
    if ((*env)->ExceptionCheck(env)) return -2;
    if (n > 0) {
        if ((size_t)n > cap || n > 65536) return -2;
        (*env)->GetByteArrayRegion(env, ctx->chunk, 0, n, (jbyte *)out);
        if ((*env)->ExceptionCheck(env)) return -2;
    }
    return n;
}

JNIEXPORT jint JNICALL
Java_git_artdeell_mojo_utils_RustCore_transfer(JNIEnv *env, jclass cls, jbyteArray data, jlong size, jobject transport) {
    jclass type = (*env)->GetObjectClass(env, transport);
    if (!type) return -2;
    jmethodID method = (*env)->GetMethodID(env, type, "exchange", "(J[B)I");
    if (!method) return -2;
    jbyteArray chunk = (*env)->NewByteArray(env, 65536);
    if (!chunk) return -2;
    transfer_context ctx = {env, transport, method, chunk};
    jsize n = (*env)->GetArrayLength(env, data);
    jbyte *p = (*env)->GetByteArrayElements(env, data, NULL);
    if (!p) return -2;
    int32_t result = mojo_transfer((const uint8_t *)p, n, size, &ctx, exchange_chunk);
    (*env)->ReleaseByteArrayElements(env, data, p, JNI_ABORT);
    return result;
}

JNIEXPORT jstring JNICALL
Java_git_artdeell_mojo_utils_RustCore_longHash(JNIEnv *env, jclass cls, jbyteArray input) {
    jsize n = (*env)->GetArrayLength(env, input);
    jbyte *p = (*env)->GetByteArrayElements(env, input, NULL);
    if (!p) return NULL;
    char key[28];
    mojo_long_hash((const uint8_t *)p, (size_t)n, key);
    (*env)->ReleaseByteArrayElements(env, input, p, JNI_ABORT);
    return (*env)->NewStringUTF(env, key);
}

JNIEXPORT jint JNICALL
Java_git_artdeell_mojo_utils_RustCore_verifySha1(JNIEnv *env, jclass cls, jbyteArray path, jbyteArray expected) {
    if ((*env)->GetArrayLength(env, expected) != 40) return -1;
    jbyte hex[40];
    (*env)->GetByteArrayRegion(env, expected, 0, 40, hex);
    if ((*env)->ExceptionCheck(env)) return -1;
    jsize n = (*env)->GetArrayLength(env, path);
    jbyte *p = (*env)->GetByteArrayElements(env, path, NULL);
    if (!p) return -1;
    int32_t result = mojo_verify_sha1((const uint8_t *)p, (size_t)n, (const uint8_t *)hex);
    (*env)->ReleaseByteArrayElements(env, path, p, JNI_ABORT);
    return result;
}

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

// Hasil: byte[0] = status (0 ok, 1 tidak didukung, 2 gagal), sisanya pesan UTF-8.
JNIEXPORT jbyteArray JNICALL
Java_git_artdeell_mojo_utils_RustCore_zipExtract(JNIEnv *env, jclass cls, jbyteArray zip, jbyteArray prefix, jbyteArray dest) {
    jsize zn = (*env)->GetArrayLength(env, zip);
    jsize pn = (*env)->GetArrayLength(env, prefix);
    jsize dn = (*env)->GetArrayLength(env, dest);
    jbyte *zp = (*env)->GetByteArrayElements(env, zip, NULL);
    jbyte *pp = (*env)->GetByteArrayElements(env, prefix, NULL);
    jbyte *dp = (*env)->GetByteArrayElements(env, dest, NULL);
    jbyteArray res = NULL;
    if (zp != NULL && pp != NULL && dp != NULL) {
        int32_t status = 2;
        size_t mlen = 0;
        uint8_t *msg = mojo_zip_extract((const uint8_t *) zp, (size_t) zn, (const uint8_t *) pp, (size_t) pn,
                                        (const uint8_t *) dp, (size_t) dn, &status, &mlen);
        res = (*env)->NewByteArray(env, (jsize) (mlen + 1));
        if (res != NULL) {
            jbyte st = (jbyte) status;
            (*env)->SetByteArrayRegion(env, res, 0, 1, &st);
            if (msg != NULL && mlen > 0) (*env)->SetByteArrayRegion(env, res, 1, (jsize) mlen, (const jbyte *) msg);
        }
        if (msg != NULL) mojo_free(msg, mlen);
    }
    if (zp != NULL) (*env)->ReleaseByteArrayElements(env, zip, zp, JNI_ABORT);
    if (pp != NULL) (*env)->ReleaseByteArrayElements(env, prefix, pp, JNI_ABORT);
    if (dp != NULL) (*env)->ReleaseByteArrayElements(env, dest, dp, JNI_ABORT);
    return res;
}

JNIEXPORT jint JNICALL
Java_git_artdeell_mojo_utils_RustCore_lyricIndex(JNIEnv *env, jclass cls, jlongArray times, jlong pos, jlong slack) {
    jsize n = (*env)->GetArrayLength(env, times);
    jlong *p = (*env)->GetLongArrayElements(env, times, NULL);
    if (p == NULL) return -2;
    jint r = mojo_lyric_index((const int64_t *) p, (size_t) n, (int64_t) pos, (int64_t) slack);
    (*env)->ReleaseLongArrayElements(env, times, p, JNI_ABORT);
    return r;
}

JNIEXPORT jlong JNICALL
Java_git_artdeell_mojo_utils_RustCore_uiStart(JNIEnv *env, jclass cls, jobject surface, jint mode, jint argb) {
    return (jlong) mojo_ui_start((void *) env, (void *) surface, mode, (uint32_t) argb);
}

JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_uiSetLevel(JNIEnv *env, jclass cls, jlong h, jint level) {
    mojo_ui_set_level((size_t) h, level);
}

JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_uiSetVisible(JNIEnv *env, jclass cls, jlong h, jboolean visible) {
    mojo_ui_set_visible((size_t) h, visible ? 1 : 0);
}

JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_uiStop(JNIEnv *env, jclass cls, jlong h) {
    mojo_ui_stop((size_t) h);
}

JNIEXPORT void JNICALL
Java_git_artdeell_mojo_utils_RustCore_uiSetStyle(JNIEnv *env, jclass cls, jlong h, jint track, jint thumb, jboolean pressed) {
    mojo_ui_set_style((size_t) h, (uint32_t) track, (uint32_t) thumb, pressed ? 1 : 0);
}

JNIEXPORT jintArray JNICALL
Java_git_artdeell_mojo_utils_RustCore_renderCircle(JNIEnv *env, jclass cls, jint size, jint argb) {
    if (size <= 0 || size > 4096) return NULL;
    uint32_t *buf = (uint32_t *) malloc((size_t) size * (size_t) size * sizeof(uint32_t));
    if (buf == NULL) return NULL;
    jintArray res = NULL;
    if (mojo_render_circle(size, (uint32_t) argb, buf) == 1) {
        res = (*env)->NewIntArray(env, size * size);
        if (res != NULL) (*env)->SetIntArrayRegion(env, res, 0, size * size, (const jint *) buf);
    }
    free(buf);
    return res;
}
