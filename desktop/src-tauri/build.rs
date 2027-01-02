fn main() {
    // The website may call exactly one of the app's own commands (see capabilities/site.json).
    tauri_build::try_build(
        tauri_build::Attributes::new()
            .app_manifest(tauri_build::AppManifest::new().commands(&["now_playing"])),
    )
    .expect("tauri build step failed");
}
