slint::include_modules!();

fn main() -> Result<(), slint::PlatformError> {
    let ui = AppWindow::new()?;

    // UI-only wiring: mirror the original menu actions as status feedback.
    // In a full port these would call real launcher logic.
    {
        let ui_weak = ui.as_weak();
        ui.on_open_settings(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Settings (UI-only placeholder)".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_select_account(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Account selector (UI-only placeholder)".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_manage_files(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Manage files".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_download(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Download".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_custom_skin(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Custom skin".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_custom_controls(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Custom controls".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_install_jar(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Execute a .jar".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_share_logs(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Share log file".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_open_directory(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Open game directory".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_edit_profile(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Edit profile / version".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_select_version(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Version selector".into());
            }
        });
    }
    {
        let ui_weak = ui.as_weak();
        ui.on_play(move || {
            if let Some(ui) = ui_weak.upgrade() {
                ui.set_status("Play pressed (UI-only; no launcher backend)".into());
            }
        });
    }

    ui.run()
}
