// Songs for Windows: the Songs website in its own window, plus what a music app needs from Windows.
//
// - The website (player, library, Connect) comes from the server, so it is always the current one.
// - Windows' media controls and media keys, with the cover (media.rs), filled in from the website's Media Session
//   calls (bridge.js -> now_playing).
// - A tray icon: what's playing, play or pause, next, previous, open, start with Windows, quit.
// - Closing the window while a song plays here keeps it playing in the tray; closing it otherwise quits.
//   While hidden and silent, WebView2 is asked to use less memory.
// - When the website can't load at all (no internet and nothing kept offline), a local "You're offline" page
//   (web/offline.html) that opens Songs again by itself when the connection is back.
// - The window's size and place are kept (tauri-plugin-window-state).
//
// Google refuses to sign in inside an app's web view, so the website (frontend/src/lib/desktop.js) starts the same
// sign-in the Android app uses: it goes to /api/auth/app/start, which this window opens in the real browser instead.
// When the person is done, the browser opens songs-desktop://auth?code=..., Windows starts (or wakes) this app with
// that link, and the window goes to /login?app_code=..., where the website trades the code for its own session.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

#[cfg(windows)]
mod media;

use std::io::Write as _;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU8, Ordering::SeqCst};
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

use base64::Engine as _;
use serde::Deserialize;
use tauri::menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::webview::{NewWindowResponse, PageLoadEvent};
use tauri::{AppHandle, Manager, Url, WebviewUrl, WebviewWindowBuilder, WindowEvent, Wry};
use tauri_plugin_autostart::ManagerExt as _;
use tauri_plugin_deep_link::DeepLinkExt;
use tauri_plugin_opener::OpenerExt;
use tauri_plugin_window_state::StateFlags;

const SITE: &str = "https://songs.abinaavk.com/";
const SCHEME: &str = "songs-desktop";
const LOCAL_HOST: &str = "tauri.localhost";
const OFFLINE: &str = "http://tauri.localhost/offline.html";
const BRIDGE: &str = include_str!("bridge.js");
/// WebView2's usual switches (the ones wry passes), plus: no WebView2 media keys (media.rs does them, with the
/// cover), and songs may start without a click in the window, as when the phone sends playback here.
const BROWSER_ARGS: &str = "--disable-features=msWebOOUI,msPdfOOUI,msSmartScreenProtection,HardwareMediaKeyHandling \
                            --autoplay-policy=no-user-gesture-required";

/// What the website last said is playing.
#[derive(Default, Clone)]
struct Now {
    title: String,
    artist: String,
    album: String,
    /// a song is loaded (on any device of the account)
    has: bool,
    playing: bool,
    /// sound is coming out of this window
    here: bool,
}

struct TrayItems {
    now: MenuItem<Wry>,
    play: MenuItem<Wry>,
    next: MenuItem<Wry>,
    prev: MenuItem<Wry>,
    auto: CheckMenuItem<Wry>,
}

#[derive(Default)]
struct Shared {
    now: Mutex<Now>,
    art: Mutex<Option<Vec<u8>>>,
    tray: Mutex<Option<TrayItems>>,
    hidden: AtomicBool,
    /// WebView2 memory level last asked for: 0 not yet, 1 normal, 2 low
    memory: AtomicU8,
    offline_seen: AtomicBool,
}

/// SONGS_SELFTEST=<file>: the app tries itself on CI (selftest below) and writes what happened to that file.
static SELFTEST: OnceLock<PathBuf> = OnceLock::new();

fn tlog(line: &str) {
    if let Some(p) = SELFTEST.get() {
        if let Ok(mut f) = std::fs::OpenOptions::new().create(true).append(true).open(p) {
            let _ = writeln!(f, "{}", line);
        }
    }
}

/// The Songs server: SONGS_URL for testing against another one, otherwise the live site.
fn site() -> Url {
    std::env::var("SONGS_URL")
        .ok()
        .and_then(|s| Url::parse(&s).ok())
        .unwrap_or_else(|| Url::parse(SITE).expect("SITE is a valid address"))
}

/// Set when something was handed to the browser (the self-test checks downloads go there).
static TO_BROWSER: AtomicBool = AtomicBool::new(false);

fn in_browser(app: &AppHandle, url: &Url) {
    TO_BROWSER.store(true, SeqCst);
    tlog(&format!("to the browser: {}", url.path()));
    let _ = app.opener().open_url(url.as_str(), None::<&str>);
}

fn clip(s: &str, n: usize) -> String {
    if s.chars().count() <= n {
        return s.to_string();
    }
    let mut out: String = s.chars().take(n.saturating_sub(1)).collect();
    out.push('…');
    out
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

/// Links Windows handed over (when the app starts, or to the running app). `bring`: show the window too.
fn follow_links<I: IntoIterator<Item = String>>(app: &AppHandle, args: I, bring: bool) {
    let Some(win) = app.get_webview_window("main") else { return };
    let mut followed = false;
    for a in args {
        if let Some(to) = back_from_browser(&a) {
            let _ = win.navigate(to);
            followed = true;
        }
    }
    if bring || followed {
        show(app);
    }
}

fn show(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.unminimize();
        let _ = w.show();
        let _ = w.set_focus();
    }
    app.state::<Shared>().hidden.store(false, SeqCst);
    fit_memory(app);
}

fn hide(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.hide();
    }
    app.state::<Shared>().hidden.store(true, SeqCst);
    fit_memory(app);
}

/// Hidden and silent: ask WebView2 to give memory back. Shown, or playing in the tray: normal.
fn fit_memory(app: &AppHandle) {
    let st = app.state::<Shared>();
    let low = st.hidden.load(SeqCst) && !st.now.lock().unwrap().here;
    let want = if low { 2 } else { 1 };
    if st.memory.swap(want, SeqCst) == want {
        return;
    }
    tlog(if low { "memory: low" } else { "memory: normal" });
    #[cfg(windows)]
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.with_webview(move |wv| unsafe {
            use webview2_com::Microsoft::Web::WebView2::Win32::{
                ICoreWebView2_19, COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_LOW, COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_NORMAL,
            };
            use windows::core::Interface;
            if let Ok(core) = wv.controller().CoreWebView2() {
                if let Ok(c) = core.cast::<ICoreWebView2_19>() {
                    let _ = c.SetMemoryUsageTargetLevel(if low {
                        COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_LOW
                    } else {
                        COREWEBVIEW2_MEMORY_USAGE_TARGET_LEVEL_NORMAL
                    });
                }
            }
        });
    }
}

/// Run the website's own handler for a media button: play, pause, nexttrack, previoustrack, seekto (seconds).
fn act(app: &AppHandle, name: &str, secs: Option<f64>) {
    let Some(w) = app.get_webview_window("main") else { return };
    let arg = secs.map(|s| format!("{:.3}", s)).unwrap_or_else(|| "undefined".to_string());
    let _ = w.eval(format!("window.__songsDesktopAct && window.__songsDesktopAct('{}', {})", name, arg));
    tlog(&format!("action: {}", name));
}

fn play_pause(app: &AppHandle) {
    let playing = app.state::<Shared>().now.lock().unwrap().playing;
    act(app, if playing { "pause" } else { "play" }, None);
}

#[derive(Deserialize)]
struct NowPlaying {
    title: String,
    artist: String,
    album: String,
    /// "playing", "paused" or "none"
    state: String,
    here: bool,
    pos_ms: Option<f64>,
    dur_ms: Option<f64>,
    /// None: the same cover as before. "": no cover. Otherwise the cover, base64.
    art: Option<String>,
}

/// The website says what is playing (bridge.js). The only command the website may call (capabilities/site.json).
#[tauri::command]
fn now_playing(app: AppHandle, np: NowPlaying) {
    let st = app.state::<Shared>();
    let next = Now {
        has: np.state != "none" && !np.title.is_empty(),
        playing: np.state == "playing",
        here: np.here,
        title: clip(&np.title, 200),
        artist: clip(&np.artist, 200),
        album: clip(&np.album, 200),
    };
    let new_art = np.art.is_some();
    if let Some(b64) = np.art {
        let bytes = if b64.is_empty() { None } else { base64::engine::general_purpose::STANDARD.decode(b64).ok() };
        *st.art.lock().unwrap() = bytes;
    }
    let old = std::mem::replace(&mut *st.now.lock().unwrap(), next.clone());
    let changed =
        new_art || old.title != next.title || old.artist != next.artist || old.album != next.album || old.has != next.has;

    #[cfg(windows)]
    {
        let art = if changed { st.art.lock().unwrap().clone() } else { None };
        let pos = match (np.pos_ms, np.dur_ms) {
            (Some(p), Some(d)) if d > 0.0 => Some((p, d)),
            _ => None,
        };
        let shown = media::Shown {
            title: next.title.clone(),
            artist: next.artist.clone(),
            album: next.album.clone(),
            has: next.has,
            playing: next.playing,
        };
        if let Err(e) = media::show(&shown, art.as_deref(), changed, pos) {
            tlog(&format!("media controls: {}", e));
        }
    }

    if changed || old.playing != next.playing {
        refresh_tray(&app, &next);
    }
    if changed || old.playing != next.playing || old.here != next.here {
        let art = st.art.lock().unwrap().as_ref().map_or(0, |b| b.len());
        tlog(&format!(
            "now: title={} artist={} playing={} here={} art={}",
            next.title, next.artist, next.playing, next.here, art
        ));
    }
    fit_memory(&app);
}

fn refresh_tray(app: &AppHandle, n: &Now) {
    let line = match (n.has, n.artist.is_empty()) {
        (false, _) => String::new(),
        (true, true) => n.title.clone(),
        (true, false) => format!("{} · {}", n.title, n.artist),
    };
    if let Some(t) = app.state::<Shared>().tray.lock().unwrap().as_ref() {
        let _ = t.now.set_text(if line.is_empty() { "Nothing playing".to_string() } else { clip(&line, 60) });
        let _ = t.play.set_text(if n.playing { "Pause" } else { "Play" });
        let _ = t.play.set_enabled(n.has);
        let _ = t.next.set_enabled(n.has);
        let _ = t.prev.set_enabled(n.has);
    }
    if let Some(tray) = app.tray_by_id("main") {
        let tip = if line.is_empty() { "Songs".to_string() } else { clip(&format!("Songs: {}", line), 120) };
        let _ = tray.set_tooltip(Some(tip));
    }
}

fn toggle_autostart(app: &AppHandle) {
    let al = app.autolaunch();
    let _ = if al.is_enabled().unwrap_or(false) { al.disable() } else { al.enable() };
    let on = al.is_enabled().unwrap_or(false);
    if let Some(t) = app.state::<Shared>().tray.lock().unwrap().as_ref() {
        let _ = t.auto.set_checked(on);
    }
}

fn make_tray(app: &AppHandle) -> tauri::Result<()> {
    let auto_on = app.autolaunch().is_enabled().unwrap_or(false);
    let open = MenuItem::with_id(app, "open", "Open Songs", true, None::<&str>)?;
    let now = MenuItem::with_id(app, "now", "Nothing playing", false, None::<&str>)?;
    let play = MenuItem::with_id(app, "play", "Play", false, None::<&str>)?;
    let next = MenuItem::with_id(app, "next", "Next song", false, None::<&str>)?;
    let prev = MenuItem::with_id(app, "prev", "Previous song", false, None::<&str>)?;
    let auto = CheckMenuItem::with_id(app, "autostart", "Start with Windows", true, auto_on, None::<&str>)?;
    let quit = MenuItem::with_id(app, "quit", "Quit Songs", true, None::<&str>)?;
    let s1 = PredefinedMenuItem::separator(app)?;
    let s2 = PredefinedMenuItem::separator(app)?;
    let s3 = PredefinedMenuItem::separator(app)?;
    let menu = Menu::with_items(app, &[&open, &s1, &now, &play, &next, &prev, &s2, &auto, &s3, &quit])?;
    let mut tray = TrayIconBuilder::with_id("main")
        .tooltip("Songs")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, e| match e.id().0.as_str() {
            "open" => show(app),
            "play" => play_pause(app),
            "next" => act(app, "nexttrack", None),
            "prev" => act(app, "previoustrack", None),
            "autostart" => toggle_autostart(app),
            "quit" => app.exit(0),
            _ => {}
        })
        .on_tray_icon_event(|tray, e| {
            if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = e {
                show(tray.app_handle());
            }
        });
    if let Some(icon) = app.default_window_icon() {
        tray = tray.icon(icon.clone());
    }
    tray.build(app)?;
    *app.state::<Shared>().tray.lock().unwrap() = Some(TrayItems { now, play, next, prev, auto });
    Ok(())
}

/// No internet (and nothing kept offline): the WebView2 error page would be a dead end, so show ours instead.
#[cfg(windows)]
fn watch_load_errors(win: &tauri::WebviewWindow, host: String) {
    let w = win.clone();
    let _ = win.with_webview(move |wv| unsafe {
        use webview2_com::Microsoft::Web::WebView2::Win32::COREWEBVIEW2_WEB_ERROR_STATUS;
        use webview2_com::{take_pwstr, NavigationCompletedEventHandler};
        let Ok(core) = wv.controller().CoreWebView2() else { return };
        let mut token = 0i64;
        let handler = NavigationCompletedEventHandler::create(Box::new(move |sender, args| {
            let (Some(sender), Some(args)) = (sender, args) else { return Ok(()) };
            let mut ok = windows::core::BOOL::default();
            args.IsSuccess(&mut ok)?;
            if ok.as_bool() {
                return Ok(());
            }
            let mut status = COREWEBVIEW2_WEB_ERROR_STATUS::default();
            args.WebErrorStatus(&mut status)?;
            // timeout, bad answer, aborted, reset, disconnected, can't connect, no such host, server unreachable
            if !matches!(status.0, 6..=13) {
                return Ok(());
            }
            let mut uri = windows::core::PWSTR::null();
            sender.Source(&mut uri)?;
            let Ok(from) = Url::parse(&take_pwstr(uri)) else { return Ok(()) };
            if from.host_str() != Some(host.as_str()) {
                return Ok(());
            }
            if let Ok(mut to) = Url::parse(OFFLINE) {
                to.query_pairs_mut().append_pair("to", from.as_str());
                tlog(&format!("load failed (WebView2 error {}): offline page", status.0));
                let _ = w.navigate(to);
            }
            Ok(())
        }));
        let _ = core.add_NavigationCompleted(&handler, &mut token);
    });
}

/// CI only (SONGS_SELFTEST, with SONGS_URL on a test page that plays a song): checks the parts that only work on a
/// real Windows with WebView2, writes each step to the log, and quits with 0 when all of them worked.
fn selftest(app: AppHandle) {
    std::thread::spawn(move || {
        let wait = |what: &str, secs: u64, f: &dyn Fn(&AppHandle) -> bool| -> bool {
            for _ in 0..secs * 10 {
                if f(&app) {
                    tlog(&format!("ok: {}", what));
                    return true;
                }
                std::thread::sleep(Duration::from_millis(100));
            }
            tlog(&format!("FAIL: {}", what));
            false
        };
        let now = |a: &AppHandle| a.state::<Shared>().now.lock().unwrap().clone();
        let pause = |ms: u64| std::thread::sleep(Duration::from_millis(ms));
        let ok = wait("the page told the app a song is playing here", 60, &|a| {
            let n = now(a);
            n.has && n.playing && n.here
        }) && wait("the cover reached the app", 15, &|a| {
            a.state::<Shared>().art.lock().unwrap().as_ref().is_some_and(|b| !b.is_empty())
        }) && {
            tlog("SHOT page");
            pause(2500);
            if let Some(w) = app.get_webview_window("main") {
                let _ = w.close();
            }
            wait("closing the window while playing keeps Songs in the tray", 10, &|a| {
                a.get_webview_window("main").is_some_and(|w| !w.is_visible().unwrap_or(true))
            })
        } && {
            act(&app, "pause", None);
            wait("pause from the media controls reached the page", 10, &|a| !now(a).playing && !now(a).here)
        } && wait("hidden and silent asks WebView2 for less memory", 5, &|a| {
            a.state::<Shared>().memory.load(SeqCst) == 2
        }) && {
            act(&app, "play", None);
            wait("play from the media controls reached the page", 10, &|a| now(a).playing)
        } && {
            show(&app);
            if let Some(w) = app.get_webview_window("main") {
                let _ = w.eval("location.href = '/download/windows'");
            }
            wait("a download opens in the browser, not in the window", 10, &|_| TO_BROWSER.load(SeqCst))
                && wait("the window stays on the page", 3, &|a| {
                    a.get_webview_window("main")
                        .and_then(|w| w.url().ok())
                        .is_some_and(|u| u.path() == "/")
                })
        } && {
            if let (Some(w), Ok(dead)) = (app.get_webview_window("main"), Url::parse("http://127.0.0.1:9/")) {
                let _ = w.navigate(dead);
            }
            wait("a page that can't load shows the offline screen", 40, &|a| {
                a.state::<Shared>().offline_seen.load(SeqCst)
            })
        };
        if ok {
            pause(1500);
            tlog("SHOT offline");
            pause(2500);
        }
        tlog(if ok { "SELFTEST PASSED" } else { "SELFTEST FAILED" });
        app.exit(if ok { 0 } else { 1 });
    });
}

fn main() {
    tauri::Builder::default()
        .manage(Shared::default())
        // one Songs window: a second start (or a songs-desktop:// link) goes to the window already open
        .plugin(tauri_plugin_single_instance::init(|app, argv, _cwd| follow_links(app, argv, true)))
        .plugin(tauri_plugin_deep_link::init())
        .plugin(tauri_plugin_opener::init())
        // size, place and maximized are kept; whether it was hidden in the tray is not
        .plugin(
            tauri_plugin_window_state::Builder::default()
                .with_state_flags(StateFlags::all().difference(StateFlags::VISIBLE))
                .build(),
        )
        // "Start with Windows" (tray): starts quietly in the tray
        .plugin(tauri_plugin_autostart::Builder::new().args(["--tray"]).app_name("Songs").build())
        .invoke_handler(tauri::generate_handler![now_playing])
        .on_window_event(|w, e| {
            if let WindowEvent::CloseRequested { api, .. } = e {
                if w.label() != "main" {
                    return;
                }
                let app = w.app_handle();
                if app.state::<Shared>().now.lock().unwrap().here {
                    api.prevent_close();
                    hide(app);
                    tlog("closed while playing: kept in the tray");
                }
            }
        })
        .setup(|app| {
            if let Ok(p) = std::env::var("SONGS_SELFTEST") {
                let _ = SELFTEST.set(PathBuf::from(p));
            }
            tlog("start");
            // songs-desktop:// opens this app (for this Windows user, no admin rights needed)
            let _ = app.deep_link().register_all();
            let home = site();
            let host = home.host_str().unwrap_or_default().to_string();
            let nav_host = host.clone();
            let nav_app = app.handle().clone();
            let pop_app = app.handle().clone();
            let start_hidden = std::env::args().any(|a| a == "--tray");
            let script = BRIDGE.replace("__VERSION__", &app.package_info().version.to_string());
            let win = WebviewWindowBuilder::new(app, "main", WebviewUrl::External(home))
                .title("Songs")
                .inner_size(1280.0, 820.0)
                .min_inner_size(360.0, 560.0)
                .visible(false)
                .additional_browser_args(BROWSER_ARGS)
                .initialization_script(script)
                .on_navigation(move |url| {
                    let ours = url.host_str() == Some(nav_host.as_str());
                    // Google sign-in, and downloads (the Windows app update): in the real browser. A download in the
                    // window ends its navigation as "aborted", which would look like being offline.
                    if ours && (url.path() == "/api/auth/app/start" || url.path().starts_with("/download/")) {
                        in_browser(&nav_app, url);
                        return false;
                    }
                    if ours || url.host_str() == Some(LOCAL_HOST) || matches!(url.scheme(), "about" | "blob" | "data") {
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
                .on_page_load(|w, p| {
                    if matches!(p.event(), PageLoadEvent::Finished) {
                        if p.url().host_str() == Some(LOCAL_HOST) {
                            w.app_handle().state::<Shared>().offline_seen.store(true, SeqCst);
                        }
                        tlog(&format!("page: {}", p.url()));
                    }
                })
                .build()?;

            if let Err(e) = make_tray(app.handle()) {
                tlog(&format!("tray failed: {}", e));
            } else {
                tlog("tray ready");
            }
            #[cfg(windows)]
            {
                let started = win
                    .hwnd()
                    .map_err(|e| e.to_string())
                    .and_then(|h| media::start(app.handle(), h).map_err(|e| e.to_string()));
                match started {
                    Ok(()) => tlog("media controls ready"),
                    Err(e) => tlog(&format!("media controls failed: {}", e)),
                }
                watch_load_errors(&win, host);
            }
            #[cfg(not(windows))]
            let _ = host;

            if start_hidden {
                hide(app.handle());
            } else {
                let _ = win.show();
                let _ = win.set_focus();
            }
            follow_links(app.handle(), std::env::args().skip(1), false);
            if SELFTEST.get().is_some() {
                selftest(app.handle().clone());
            }
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("Songs could not start");
}
