//! Activity Android **murni Rust** (`android.app.NativeActivity`).
//!
//! Seluruh UI dibangun di sini: font bitmap, tombol, hit-testing sentuh,
//! navigasi layar, dan rendering EGL/OpenGL ES 2. Tidak ada kelas Activity
//! Java untuk entri ini, dan tidak ada pemanggilan JNI untuk menggambar.

mod font;

use android_activity::input::{InputEvent, MotionAction};
use android_activity::{AndroidApp, InputStatus, MainEvent, PollEvent};
use std::ffi::{c_void, CString};
use std::ptr;
use std::time::{Duration, Instant};

// --- EGL ---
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
const EGL_WIDTH: i32 = 0x3056;
const EGL_HEIGHT: i32 = 0x3057;

// --- GLES2 ---
const GL_VERTEX_SHADER: u32 = 0x8B31;
const GL_FRAGMENT_SHADER: u32 = 0x8B30;
const GL_FLOAT: u32 = 0x1406;
const GL_TRIANGLES: u32 = 0x0004;
const GL_COLOR_BUFFER_BIT: u32 = 0x0000_4000;

const VERTEX_SHADER: &[u8] = b"attribute vec2 aPos;\n\
uniform vec2 uRes;\n\
void main(){\n\
  vec2 c=(aPos/uRes)*2.0-1.0;\n\
  gl_Position=vec4(c.x,-c.y,0.0,1.0);\n\
}\0";

const FRAGMENT_SHADER: &[u8] = b"precision mediump float;\n\
uniform vec4 uColor;\n\
void main(){gl_FragColor=uColor;}\0";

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
    fn eglQuerySurface(
        display: EglDisplay,
        surface: EglSurface,
        attribute: i32,
        value: *mut i32,
    ) -> i32;
    fn eglDestroySurface(display: EglDisplay, surface: EglSurface) -> i32;
    fn eglDestroyContext(display: EglDisplay, ctx: EglContext) -> i32;
}

#[link(name = "GLESv2")]
extern "C" {
    fn glViewport(x: i32, y: i32, width: i32, height: i32);
    fn glClearColor(red: f32, green: f32, blue: f32, alpha: f32);
    fn glClear(mask: u32);
    fn glCreateShader(kind: u32) -> u32;
    fn glShaderSource(shader: u32, count: i32, string: *const *const u8, length: *const i32);
    fn glCompileShader(shader: u32);
    fn glCreateProgram() -> u32;
    fn glAttachShader(program: u32, shader: u32);
    fn glLinkProgram(program: u32);
    fn glUseProgram(program: u32);
    fn glGetAttribLocation(program: u32, name: *const u8) -> i32;
    fn glGetUniformLocation(program: u32, name: *const u8) -> i32;
    fn glUniform2f(location: i32, x: f32, y: f32);
    fn glUniform4f(location: i32, x: f32, y: f32, z: f32, w: f32);
    fn glEnableVertexAttribArray(index: u32);
    fn glVertexAttribPointer(
        index: u32,
        size: i32,
        kind: u32,
        normalized: u8,
        stride: i32,
        pointer: *const c_void,
    );
    fn glDrawArrays(mode: u32, first: i32, count: i32);
}

#[link(name = "log")]
extern "C" {
    fn __android_log_print(prio: i32, tag: *const u8, fmt: *const u8, ...) -> i32;
}

fn log_info(msg: &str) {
    if let Ok(text) = CString::new(msg) {
        unsafe {
            __android_log_print(
                4,
                b"MojoNativeRust\0".as_ptr(),
                b"%s\0".as_ptr(),
                text.as_ptr(),
            );
        }
    }
}

type Color = [f32; 4];

/// Renderer EGL/GLES2 dengan primitive segi empat dan font bitmap.
struct Gles {
    display: EglDisplay,
    context: EglContext,
    surface: EglSurface,
    program: u32,
    pos_loc: i32,
    color_loc: i32,
    res_loc: i32,
}

impl Gles {
    unsafe fn compile_shader(kind: u32, source: &[u8]) -> Option<u32> {
        let shader = glCreateShader(kind);
        if shader == 0 {
            return None;
        }
        let source_ptr = source.as_ptr();
        glShaderSource(shader, 1, &source_ptr, ptr::null());
        glCompileShader(shader);
        Some(shader)
    }

    unsafe fn init_program() -> Option<(u32, i32, i32, i32)> {
        let vertex = Self::compile_shader(GL_VERTEX_SHADER, VERTEX_SHADER)?;
        let fragment = Self::compile_shader(GL_FRAGMENT_SHADER, FRAGMENT_SHADER)?;
        let program = glCreateProgram();
        if program == 0 {
            return None;
        }
        glAttachShader(program, vertex);
        glAttachShader(program, fragment);
        glLinkProgram(program);
        glUseProgram(program);
        let pos_loc = glGetAttribLocation(program, b"aPos\0".as_ptr());
        let color_loc = glGetUniformLocation(program, b"uColor\0".as_ptr());
        let res_loc = glGetUniformLocation(program, b"uRes\0".as_ptr());
        if pos_loc < 0 || color_loc < 0 || res_loc < 0 {
            return None;
        }
        glEnableVertexAttribArray(pos_loc as u32);
        Some((program, pos_loc, color_loc, res_loc))
    }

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
            if eglChooseConfig(display, config_attrs.as_ptr(), &mut config, 1, &mut count)
                == EGL_FALSE
                || count == 0
            {
                log_info("EGL: tidak ada config");
                return None;
            }
            let surface = eglCreateWindowSurface(display, config, window, ptr::null());
            if surface.is_null() {
                log_info("EGL: surface gagal");
                return None;
            }
            let context_attrs: [i32; 3] = [EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE];
            let context = eglCreateContext(display, config, ptr::null_mut(), context_attrs.as_ptr());
            if context.is_null() {
                log_info("EGL: context gagal");
                eglDestroySurface(display, surface);
                return None;
            }
            if eglMakeCurrent(display, surface, surface, context) == EGL_FALSE {
                log_info("EGL: makeCurrent gagal");
                eglDestroyContext(display, context);
                eglDestroySurface(display, surface);
                return None;
            }
            let (program, pos_loc, color_loc, res_loc) = match Self::init_program() {
                Some(value) => value,
                None => {
                    log_info("GLES: shader/program gagal");
                    eglDestroyContext(display, context);
                    eglDestroySurface(display, surface);
                    return None;
                }
            };
            log_info("UI Rust siap (EGL/GLES2)");
            Some(Self {
                display,
                context,
                surface,
                program,
                pos_loc,
                color_loc,
                res_loc,
            })
        }
    }

    fn begin(&self, width: i32, height: i32, background: Color) {
        unsafe {
            glViewport(0, 0, width.max(1), height.max(1));
            glClearColor(background[0], background[1], background[2], background[3]);
            glClear(GL_COLOR_BUFFER_BIT);
            glUseProgram(self.program);
            glUniform2f(self.res_loc, width as f32, height as f32);
        }
    }

    fn end(&self) {
        unsafe {
            eglSwapBuffers(self.display, self.surface);
        }
    }

    /// Ukuran buffer dari EGL lebih awal tersedia daripada ANativeWindow_getWidth,
    /// yang bisa masih 0 saat event InitWindow pertama.
    fn size(&self) -> (i32, i32) {
        let mut width = 0;
        let mut height = 0;
        unsafe {
            eglQuerySurface(self.display, self.surface, EGL_WIDTH, &mut width);
            eglQuerySurface(self.display, self.surface, EGL_HEIGHT, &mut height);
        }
        (width, height)
    }

    fn set_color(&self, color: Color) {
        unsafe {
            glUniform4f(self.color_loc, color[0], color[1], color[2], color[3]);
        }
    }

    fn quad(&self, x: f32, y: f32, width: f32, height: f32) {
        let vertices = [
            x, y, x + width, y, x + width, y + height, x, y, x + width, y + height, x, y + height,
        ];
        unsafe {
            glVertexAttribPointer(
                self.pos_loc as u32,
                2,
                GL_FLOAT,
                0,
                0,
                vertices.as_ptr() as *const c_void,
            );
            glDrawArrays(GL_TRIANGLES, 0, 6);
        }
    }

    fn rect(&self, x: f32, y: f32, width: f32, height: f32, color: Color) {
        self.set_color(color);
        self.quad(x, y, width, height);
    }

    /// Font bitmap: tiap piksel glyph digambar sebagai satu quad.
    fn text(&self, value: &str, x: f32, y: f32, scale: f32, color: Color) {
        self.set_color(color);
        let mut cursor = x;
        for byte in value.bytes() {
            let rows = font::glyph(byte);
            for (row, bits) in rows.iter().enumerate() {
                for column in 0..5 {
                    if *bits & (1u8 << (4 - column)) != 0 {
                        self.quad(
                            cursor + column as f32 * scale,
                            y + row as f32 * scale,
                            scale,
                            scale,
                        );
                    }
                }
            }
            cursor += font::CELL_W * scale;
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

#[derive(Clone, Copy, PartialEq, Eq)]
enum Screen {
    Home,
    About,
    Help,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Action {
    About,
    Help,
    Back,
    Exit,
}

struct Button {
    x: f32,
    y: f32,
    width: f32,
    height: f32,
    action: Action,
}

fn hit(buttons: &[Button], x: f32, y: f32) -> Option<usize> {
    buttons
        .iter()
        .position(|button| x >= button.x && x <= button.x + button.width && y >= button.y && y <= button.y + button.height)
}

fn activate(action: Action, screen: &mut Screen, terminate: &mut bool) {
    match action {
        Action::About => *screen = Screen::About,
        Action::Help => *screen = Screen::Help,
        Action::Back => *screen = Screen::Home,
        Action::Exit => *terminate = true,
    }
    log_info("tombol ditekan");
}

fn add_button(
    gles: &Gles,
    buttons: &mut Vec<Button>,
    x: f32,
    y: f32,
    width: f32,
    height: f32,
    label: &str,
    action: Action,
    scale: f32,
    pressed: Option<usize>,
) {
    let index = buttons.len();
    let color: Color = if pressed == Some(index) {
        [0.27, 0.58, 0.98, 1.0]
    } else {
        [0.13, 0.32, 0.58, 1.0]
    };
    gles.rect(x, y, width, height, color);
    gles.text(
        label,
        x + 14.0 * scale,
        y + (height - 7.0 * 1.6 * scale) / 2.0,
        1.6 * scale,
        [1.0, 1.0, 1.0, 1.0],
    );
    buttons.push(Button {
        x,
        y,
        width,
        height,
        action,
    });
}

/// Bungkus teks panjang supaya tidak terpotong di tepi layar.
fn text_wrapped(
    gles: &Gles,
    value: &str,
    x: f32,
    y: f32,
    max_width: f32,
    scale: f32,
    color: Color,
    line_height: f32,
) -> f32 {
    let mut cursor_y = y;
    let mut line = String::new();
    for word in value.split(' ') {
        let candidate = if line.is_empty() {
            word.to_string()
        } else {
            format!("{} {}", line, word)
        };
        if candidate.len() as f32 * font::CELL_W * scale > max_width && !line.is_empty() {
            gles.text(&line, x, cursor_y, scale, color);
            cursor_y += line_height;
            line = word.to_string();
        } else {
            line = candidate;
        }
    }
    if !line.is_empty() {
        gles.text(&line, x, cursor_y, scale, color);
        cursor_y += line_height;
    }
    cursor_y
}

fn draw_ui(
    gles: &Gles,
    width: i32,
    height: i32,
    screen: Screen,
    pressed: Option<usize>,
    touch: (f32, f32),
    fps: u32,
    buttons: &mut Vec<Button>,
) {
    let scale = (width as f32 / 420.0).max(1.0);
    let margin = 24.0 * scale;
    let full_width = width as f32 - 2.0 * margin;
    let white: Color = [1.0, 1.0, 1.0, 1.0];
    let muted: Color = [0.60, 0.80, 1.0, 1.0];
    let accent: Color = [0.38, 0.68, 1.0, 1.0];

    gles.begin(width, height, [0.05, 0.07, 0.12, 1.0]);
    buttons.clear();

    // Header panel.
    gles.rect(margin, 22.0 * scale, full_width, 66.0 * scale, [0.10, 0.20, 0.36, 1.0]);
    let header = match screen {
        Screen::Home => "MOJO EXTENDED",
        Screen::About => "ABOUT",
        Screen::Help => "HELP",
    };
    gles.text(header, margin + 12.0 * scale, 28.0 * scale, 2.0 * scale, white);
    if screen == Screen::Home {
        gles.text("RUST NATIVE UI", margin + 12.0 * scale, 62.0 * scale, 1.1 * scale, accent);
    }

    let content_x = margin + 12.0 * scale;
    let content_width = full_width - 24.0 * scale;

    match screen {
        Screen::Home => {
            add_button(gles, buttons, margin, 118.0 * scale, full_width, 48.0 * scale,
                "ABOUT", Action::About, scale, pressed);
            add_button(gles, buttons, margin, 182.0 * scale, full_width, 48.0 * scale,
                "HELP", Action::Help, scale, pressed);
            add_button(gles, buttons, margin, 246.0 * scale, full_width, 48.0 * scale,
                "EXIT", Action::Exit, scale, pressed);
        }
        Screen::About => {
            let mut y = 112.0 * scale;
            y = text_wrapped(gles, "BUILT ENTIRELY IN RUST", content_x, y, content_width,
                1.3 * scale, white, 26.0 * scale);
            y = text_wrapped(gles, "EGL GLES2 RENDERER", content_x, y, content_width,
                1.3 * scale, accent, 26.0 * scale);
            text_wrapped(gles, "ANDROID NATIVE ACTIVITY", content_x, y, content_width,
                1.3 * scale, muted, 26.0 * scale);
            add_button(gles, buttons, margin, height as f32 - 150.0 * scale, full_width,
                46.0 * scale, "BACK", Action::Back, scale, pressed);
        }
        Screen::Help => {
            let mut y = 112.0 * scale;
            y = text_wrapped(gles, "TOUCH BUTTON TO SELECT", content_x, y, content_width,
                1.3 * scale, white, 26.0 * scale);
            text_wrapped(gles, "TOUCH SHOWS X Y", content_x, y, content_width,
                1.3 * scale, muted, 26.0 * scale);
            add_button(gles, buttons, margin, height as f32 - 150.0 * scale, full_width,
                46.0 * scale, "BACK", Action::Back, scale, pressed);
        }
    }

    // Status bar.
    gles.rect(margin, height as f32 - 70.0 * scale, full_width, 1.5 * scale,
        [0.18, 0.32, 0.50, 1.0]);
    let status = format!(
        "{} FPS {}X{} X:{} Y:{}",
        fps, width, height, touch.0 as i32, touch.1 as i32
    );
    gles.text(&status, margin, height as f32 - 56.0 * scale, 1.15 * scale, muted);
    gles.end();
}

/// Titik masuk yang dipanggil glue NativeActivity dari thread native.
#[no_mangle]
fn android_main(app: AndroidApp) {
    log_info("android_main masuk");

    let mut gfx: Option<Gles> = None;
    let mut terminate = false;
    let mut redraw = false;
    let mut screen = Screen::Home;
    let mut pressed: Option<usize> = None;
    let mut touch: (f32, f32) = (0.0, 0.0);
    let mut buttons: Vec<Button> = Vec::new();
    let mut first_frame = true;
    let mut fps = 0u32;
    let mut frames = 0u32;
    let mut fps_tick = Instant::now();

    while !terminate {
        // Poll berkala supaya UI tetap ter-render walau tidak ada event sentuh
        // (frame pertama sering datang sebelum ukuran surface siap).
        app.poll_events(Some(Duration::from_millis(16)), |event| match event {
            PollEvent::Timeout | PollEvent::Wake => {
                redraw = true;
            }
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
                        let read = events.next(|event| {
                            let InputEvent::MotionEvent(motion) = event else {
                                return InputStatus::Unhandled;
                            };
                            if motion.pointer_count() == 0 {
                                return InputStatus::Unhandled;
                            }
                            let pointer = motion.pointer_at_index(0);
                            let (x, y) = (pointer.x(), pointer.y());
                            match motion.action() {
                                MotionAction::Down => {
                                    pressed = hit(&buttons, x, y);
                                    touch = (x, y);
                                    redraw = true;
                                }
                                MotionAction::Up => {
                                    if let Some(index) = hit(&buttons, x, y) {
                                        if pressed == Some(index) {
                                            let action = buttons[index].action;
                                            activate(action, &mut screen, &mut terminate);
                                        }
                                    }
                                    pressed = None;
                                    touch = (x, y);
                                    redraw = true;
                                }
                                MotionAction::Move => {
                                    touch = (x, y);
                                    redraw = true;
                                }
                                _ => {}
                            }
                            InputStatus::Handled
                        });
                        if !read {
                            break;
                        }
                    }
                }
            }
            PollEvent::Main(MainEvent::Destroy) => {
                terminate = true;
            }
            _ => {}
        });

        if terminate {
            break;
        }
        if redraw {
            redraw = false;
            if let Some(gles) = gfx.as_ref() {
                // Ukuran ANativeWindow adalah ukuran layar asli. EGL bisa
                // melaporkan buffer yang lebih kecil (mis. saat surface belum
                // di-resize), yang membuat viewport hanya mencakup setengah layar.
                let (mut w, mut h) = app
                    .native_window()
                    .map_or((0, 0), |window| (window.width(), window.height()));
                if w <= 0 || h <= 0 {
                    let (egl_w, egl_h) = gles.size();
                    w = egl_w;
                    h = egl_h;
                }
                if first_frame {
                    first_frame = false;
                    log_info(&format!("frame pertama {}x{}", w, h));
                }
                frames += 1;
                let now = Instant::now();
                if now.duration_since(fps_tick) >= Duration::from_secs(1) {
                    fps = frames;
                    frames = 0;
                    fps_tick = now;
                }
                draw_ui(gles, w.max(1), h.max(1), screen, pressed, touch, fps, &mut buttons);
            }
        }
    }

    gfx = None;
    log_info("android_main keluar");
}
