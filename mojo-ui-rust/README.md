# Mojo Extended 1 - Rust UI rewrite (UI only)

This is a **UI-only** rewrite of the Mojo Extended 1 (MojoLauncher fork) main launcher screen in **Rust + Slint**.

It mirrors the original Android layout/structure:
- Top bar: account selector + settings button (`activity_mojo_ui.xml`)
- Menu rows: Manage file / Download / Custom skin / Custom controls / Execute a .jar / Share log file / Open game directory (`fragment_launcher.xml`)
- Bottom bar: version selector + edit profile + PLAY button
- Colors based on `res/values/colors.xml` (`#181818` background, `#232323` bottom bar, `#91dffb` play button)

## What this is / isn't
- **Is:** the same UI layout rebuilt in Rust (Slint).
- **Is not:** a working Minecraft launcher. Buttons only update a status line; no Android/Java launcher logic is included.

## Build & run (desktop)
Requires Rust toolchain (`cargo`).

```sh
cd mojo-ui-rust
cargo run
```

## Files
- `ui/app.slint` — the UI (layout + styling)
- `src/main.rs` — wires UI callbacks (placeholders)
- `build.rs` — compiles the Slint UI

## Notes
The original project is an Android (Java/C/JNI) launcher. Rewriting the *actual Android UI layer* in Rust would require an Android Rust UI stack (e.g. Slint on Android / Tauri-mobile / custom NDK glue) and re-binding all launcher logic. This crate provides the faithful Rust UI reimplementation of the main screen as a portable starting point.
