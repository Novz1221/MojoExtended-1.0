// Glue tipis untuk bagian Rust dari libmojoawt: hal yang bergantung header NDK / layout internal Android.
// Logika AWT ada di src/main/rust/mojoawt.
#include <stdint.h>
#include <jni.h>

#ifdef __ANDROID__
#include <android/native_window.h>
#include <android/hardware_buffer.h>
#include "anw.h"

#define CANVAS_WIDTH 1024
#define CANVAS_HEIGHT 768

jint translate_awt_mouse(jint android_mousekey);
jint translate_awt_keycode(jint android_keycode);

void mojo_anw_set_geometry(void *window) {
    ANativeWindow_setBuffersGeometry((ANativeWindow *) window, CANVAS_WIDTH, CANVAS_HEIGHT,
                                     AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM);
}

void mojo_anw_disconnect(void *window) {
    native_window_api_disconnect((ANativeWindow *) window, NATIVE_WINDOW_API_CPU);
}

int32_t mojo_awt_keycode(int32_t k) { return translate_awt_keycode(k); }
int32_t mojo_awt_mouse(int32_t b) { return translate_awt_mouse(b); }
#endif
