// Songs for Windows: a window onto the Songs website. Everything the website does, this does; the app adds its own
// window, taskbar and Start menu entry, and Google sign-in through the computer's browser.
//
// Google refuses to sign in inside an app's web view, so the website (frontend/src/lib/desktop.js) starts the same
// sign-in the Android app uses: it goes to /api/auth/app/start, which this window opens in the real browser instead.
// When the person is done, the browser opens songs-desktop://auth?code=..., Windows starts (or wakes) this app with
// that link, and the window goes to /login?app_code=..., where the website trades the code for its own session.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use tauri::webview::NewWindowResponse;
use tauri::{AppHandle, Manager, Url, WebviewUrl, WebviewWindowBuilder};
use tauri_plugin_deep_link::DeepLinkExt;
use tauri_plugin_opener::OpenerExt;

const SITE: &str = "https://songs.abinaavk.com/";
const SCHEME: &str = "songs-desktop";

/// The Songs server: SONGS_URL for testing against another one, otherwise the live site.
fn site() -> Url {
    std::env::var("SONGS_URL")
        .ok()
        .and_then(|s| Url::parse(&s).ok())
        .unwrap_or_else(|| Url::parse(SITE).expect("SITE is a valid address"))
}

fn in_browser(app: &AppHandle, url: &Url) {
    let _ = app.opener().open_url(url.as_str(), None::<&str>);
}

/// songs-desktop://auth?code=X (or ?error=Y) -> <site>/login?app_code=X (or ?app_error=Y)
fn back_from_browser(link: &str) -> Option<Url> {
    let got = Url::parse(link).ok()?;
    if got.scheme() != SCHEME {
        return None;
    }
    let mut to = site().join("login").ok()?;
    {
        let mut q = to.query_pairs_mut();
        for (k, v) in got.query_pairs() {
            match k.as_ref() {
                "code" => {
                    q.append_pair("app_code", &v);
                }
                "error" => {
                    q.append_pair("app_error", &v);
                }
                _ => {}
            }
        }
    }
    Some(to)
}

/// Links Windows handed over (when the app starts, or to the running app), then bring the window to the front.
fn follow_links<I: IntoIterator<Item = String>>(app: &AppHandle, args: I) {
    let Some(win) = app.get_webview_window("main") else { return };
    for a in args {
        if let Some(to) = back_from_browser(&a) {
            let _ = win.navigate(to);
        }
    }
    let _ = win.unminimize();
    let _ = win.show();
    let _ = win.set_focus();
}

fn main() {
    tauri::Builder::default()
        // one Songs window: a second start (or a songs-desktop:// link) goes to the window already open
        .plugin(tauri_plugin_single_instance::init(|app, argv, _cwd| follow_links(app, argv)))
        .plugin(tauri_plugin_deep_link::init())
        .plugin(tauri_plugin_opener::init())
        .setup(|app| {
            // songs-desktop:// opens this app (for this Windows user, no admin rights needed)
            let _ = app.deep_link().register_all();
            let home = site();
            let host = home.host_str().unwrap_or_default().to_string();
            let nav_app = app.handle().clone();
            let pop_app = app.handle().clone();
            let script = format!(
                "window.__SONGS_DESKTOP__ = {{ version: '{}', os: 'windows' }};",
                app.package_info().version
            );
            WebviewWindowBuilder::new(app, "main", WebviewUrl::External(home))
                .title("Songs")
                .inner_size(1280.0, 820.0)
                .min_inner_size(360.0, 560.0)
                .initialization_script(script)
                .on_navigation(move |url| {
                    let ours = url.host_str() == Some(host.as_str());
                    if ours && url.path() == "/api/auth/app/start" {
                        in_browser(&nav_app, url); // Google sign-in, in the real browser
                        return false;
                    }
                    if ours || matches!(url.scheme(), "about" | "blob" | "data") {
                        return true;
                    }
                    // other sites (the Gaia Store, Google, mail links) open in the browser, not in this window
                    if matches!(url.scheme(), "http" | "https" | "mailto") {
                        in_browser(&nav_app, url);
                    }
                    false
                })
                .on_new_window(move |url, _features| {
                    in_browser(&pop_app, &url);
                    NewWindowResponse::Deny
                })
                .build()?;
            follow_links(app.handle(), std::env::args().skip(1));
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("Songs could not start");
}
