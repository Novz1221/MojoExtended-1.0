//! Activity Android murni Rust (`android.app.NativeActivity`).
//!
//! Tidak ada kelas Activity Java untuk entri ini. Sistem memanggil `android_main`
//! setelah glue `android-activity` menerima `ANativeActivity_onCreate`.
//!
//! Yang dilakukan activity ini:
//!  - menunggu `NativeWindow` (`InitWindow`), lalu membuat context EGL / OpenGL ES 2;
//!  - menggambar warna latar setiap kali diminta (`RedrawNeeded`, resize, atau input);
//!  - merespons sentuh dan tombol dengan mengubah warna;
//!  - membersihkan EGL saat jendela dihancurkan atau activity di-destroy.
//!
//! EGL/GLES dan log Android dipanggil lewat FFI langsung supaya tidak perlu crate
//! tambahan (dan tidak ada dependensi JNI).

use android_activity::{input::InputEvent, AndroidApp, InputStatus, MainEvent, PollEvent};
use std::ffi::{c_void, CString};
use std::ptr;

// --- EGL / GLES konstanta (nilai dari header Khronos) ---
const EGL_FALSE: i32 = 0;
const EGL_NONE: i32 = 0x3038;
const EGL_SURFACE_TYPE: i32 = 0x3033;
const EGL_WINDOW_BIT: i32 = 0x0004;
const EGL_RENDERABLE_TYPE: i32 = 0x3040;
const EGL_OPENGL_ES2_BIT: i32 = 0x0004;
const EGL_RED_SIZE: i32 = 0x3024;
const EGL_GREEN_SIZE: i32 = 0x3023;
const EGL_BLUE_SIZE: i32 = 0x3022;
const EGL_ALPHA_SIZE: i32 = 0x3028;
const EGL_CONTEXT_CLIENT_VERSION: i32 = 0x3098;
const GL_COLOR_BUFFER_BIT: u32 = 0x0000_4000;

type EglDisplay = *mut c_void;
type EglConfig = *mut c_void;
type EglSurface = *mut c_void;
type EglContext = *mut c_void;

#[link(name = "EGL")]
extern "C" {
    fn eglGetDisplay(display: *mut c_void) -> EglDisplay;
    fn eglInitialize(display: EglDisplay, major: *mut i32, minor: *mut i32) -> i32;
    fn eglChooseConfig(
        display: EglDisplay,
        attribs: *const i32,
        configs: *mut EglConfig,
        config_size: i32,
        num_config: *mut i32,
    ) -> i32;
    fn eglCreateWindowSurface(
        display: EglDisplay,
        config: EglConfig,
        window: *mut c_void,
        attribs: *const i32,
    ) -> EglSurface;
    fn eglCreateContext(
        display: EglDisplay,
        config: EglConfig,
        share: EglContext,
        attribs: *const i32,
    ) -> EglContext;
    fn eglMakeCurrent(
        display: EglDisplay,
        draw: EglSurface,
        read: EglSurface,
        ctx: EglContext,
    ) -> i32;
    fn eglSwapBuffers(display: EglDisplay, surface: EglSurface) -> i32;
    fn eglDestroySurface(display: EglDisplay, surface: EglSurface) -> i32;
    fn eglDestroyContext(display: EglDisplay, ctx: EglContext) -> i32;
}

#[link(name = "GLESv2")]
extern "C" {
    fn glViewport(x: i32, y: i32, width: i32, height: i32);
    fn glClearColor(red: f32, green: f32, blue: f32, alpha: f32);
    fn glClear(mask: u32);
}

#[link(name = "log")]
extern "C" {
    fn __android_log_print(prio: i32, tag: *const u8, fmt: *const u8, ...) -> i32;
}

fn log_info(msg: &str) {
    if let Ok(text) = CString::new(msg) {
        unsafe {
            __android_log_print(
                4, // ANDROID_LOG_INFO
                b"MojoNativeRust\0".as_ptr(),
                b"%s\0".as_ptr(),
                text.as_ptr(),
            );
        }
    }
}

/// Context EGL yang dipakai selama `NativeWindow` hidup.
struct Gles {
    display: EglDisplay,
    context: EglContext,
    surface: EglSurface,
}

impl Gles {
    /// `window` adalah pointer `ANativeWindow` yang diperoleh dari `NativeWindow::ptr()`.
    fn create(window: *mut c_void) -> Option<Self> {
        if window.is_null() {
            return None;
        }
        unsafe {
            let display = eglGetDisplay(ptr::null_mut());
            if display.is_null() {
                log_info("EGL: eglGetDisplay gagal");
                return None;
            }
            let mut major = 0;
            let mut minor = 0;
            if eglInitialize(display, &mut major, &mut minor) == EGL_FALSE {
                log_info("EGL: eglInitialize gagal");
                return None;
            }

            let config_attrs: [i32; 13] = [
                EGL_SURFACE_TYPE,
                EGL_WINDOW_BIT,
                EGL_RENDERABLE_TYPE,
                EGL_OPENGL_ES2_BIT,
                EGL_RED_SIZE,
                8,
                EGL_GREEN_SIZE,
                8,
                EGL_BLUE_SIZE,
                8,
                EGL_ALPHA_SIZE,
                8,
                EGL_NONE,
            ];
            let mut config: EglConfig = ptr::null_mut();
            let mut count = 0i32;
            if eglChooseConfig(
                display,
                config_attrs.as_ptr(),
                &mut config,
                1,
                &mut count,
            ) == EGL_FALSE
                || count == 0
            {
                log_info("EGL: tidak ada config yang cocok");
                return None;
            }

            let surface = eglCreateWindowSurface(display, config, window, ptr::null());
            if surface.is_null() {
                log_info("EGL: eglCreateWindowSurface gagal");
                return None;
            }

            let context_attrs: [i32; 3] =
                [EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE];
            let context =
                eglCreateContext(display, config, ptr::null_mut(), context_attrs.as_ptr());
            if context.is_null() {
                log_info("EGL: eglCreateContext gagal");
                eglDestroySurface(display, surface);
                return None;
            }

            if eglMakeCurrent(display, surface, surface, context) == EGL_FALSE {
                log_info("EGL: eglMakeCurrent gagal");
                eglDestroyContext(display, context);
                eglDestroySurface(display, surface);
                return None;
            }

            log_info("EGL/GLES2 siap");
            Some(Self {
                display,
                context,
                surface,
            })
        }
    }

    fn draw(&self, width: i32, height: i32, color: [f32; 3]) {
        unsafe {
            glViewport(0, 0, width.max(1), height.max(1));
            glClearColor(color[0], color[1], color[2], 1.0);
            glClear(GL_COLOR_BUFFER_BIT);
            eglSwapBuffers(self.display, self.surface);
        }
    }
}

impl Drop for Gles {
    fn drop(&mut self) {
        unsafe {
            eglMakeCurrent(
                self.display,
                ptr::null_mut(),
                ptr::null_mut(),
                ptr::null_mut(),
            );
            eglDestroySurface(self.display, self.surface);
            eglDestroyContext(self.display, self.context);
        }
    }
}

/// Titik masuk yang dipanggil glue NativeActivity dari thread native.
#[no_mangle]
fn android_main(app: AndroidApp) {
    log_info("android_main masuk");

    let mut gfx: Option<Gles> = None;
    let mut terminate = false;
    let mut redraw = false;
    let mut color: [f32; 3] = [0.10, 0.30, 0.55];

    while !terminate {
        app.poll_events(None, |event| match event {
            PollEvent::Main(MainEvent::InitWindow { .. }) => {
                if let Some(window) = app.native_window() {
                    let raw = window.ptr().as_ptr() as *mut c_void;
                    gfx = Gles::create(raw);
                    redraw = true;
                }
            }
            PollEvent::Main(MainEvent::WindowResized { .. })
            | PollEvent::Main(MainEvent::RedrawNeeded { .. }) => {
                redraw = true;
            }
            PollEvent::Main(MainEvent::TerminateWindow { .. }) => {
                gfx = None;
            }
            PollEvent::Main(MainEvent::InputAvailable) => {
                if let Ok(mut events) = app.input_events_iter() {
                    loop {
                        let read = events.next(|event| match event {
                            InputEvent::MotionEvent(motion) => {
                                if motion.pointer_count() > 0 {
                                    let pointer = motion.pointer_at_index(0);
                                    color = [
                                        (pointer.x() / 1080.0).clamp(0.0, 1.0),
                                        (pointer.y() / 1920.0).clamp(0.0, 1.0),
                                        0.60,
                                    ];
                                    redraw = true;
                                }
                                InputStatus::Handled
                            }
                            InputEvent::KeyEvent(_) => {
                                color = [0.85, 0.45, 0.15];
                                redraw = true;
                                InputStatus::Unhandled
                            }
                            _ => InputStatus::Unhandled,
                        });
                        if !read {
                            break;
                        }
                    }
                }
            }
            PollEvent::Main(MainEvent::Destroy) | PollEvent::Main(MainEvent::Terminate) => {
                terminate = true;
            }
            _ => {}
        });

        if terminate {
            break;
        }
        if redraw {
            redraw = false;
            if let Some(g) = gfx.as_ref() {
                let (w, h) = app
                    .native_window()
                    .map_or((1, 1), |window| (window.width(), window.height()));
                g.draw(w, h, color);
            }
        }
    }

    gfx = None;
    log_info("android_main keluar");
}
