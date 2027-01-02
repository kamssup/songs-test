// Windows' own media controls (the box by the volume pop-up, the lock screen, keyboard media keys, headset buttons),
// filled in from what the website says is playing (bridge.js -> now_playing in main.rs).
//
// WebView2's own handling of media keys is turned off (HardwareMediaKeyHandling in main.rs), so these are the only
// controls Windows shows for Songs, with the song's cover even though the cover needs the window's sign-in.
use std::sync::Mutex;

use tauri::AppHandle;
use windows::core::HSTRING;
use windows::Foundation::{TimeSpan, TypedEventHandler};
use windows::Media::{
    MediaPlaybackStatus, MediaPlaybackType, PlaybackPositionChangeRequestedEventArgs, SystemMediaTransportControls,
    SystemMediaTransportControlsButton, SystemMediaTransportControlsButtonPressedEventArgs,
    SystemMediaTransportControlsTimelineProperties,
};
use windows::Storage::Streams::{IRandomAccessStream, RandomAccessStreamReference};
use windows::Win32::Foundation::{E_OUTOFMEMORY, HWND};
use windows::Win32::System::WinRT::{CreateRandomAccessStreamOverStream, ISystemMediaTransportControlsInterop, BSOS_DEFAULT};
use windows::Win32::UI::Shell::SHCreateMemStream;

static CONTROLS: Mutex<Option<SystemMediaTransportControls>> = Mutex::new(None);

/// What Windows shows. Only changes are sent to Windows.
pub struct Shown {
    pub title: String,
    pub artist: String,
    pub album: String,
    pub has: bool,
    pub playing: bool,
}

/// Ask Windows for the media controls of the Songs window and send presses on them to the website.
pub fn start(app: &AppHandle, hwnd: HWND) -> windows::core::Result<()> {
    let interop = windows::core::factory::<SystemMediaTransportControls, ISystemMediaTransportControlsInterop>()?;
    let c: SystemMediaTransportControls = unsafe { interop.GetForWindow(hwnd)? };
    c.SetIsEnabled(true)?;
    c.SetIsPlayEnabled(true)?;
    c.SetIsPauseEnabled(true)?;
    c.SetIsStopEnabled(true)?;
    c.SetIsNextEnabled(true)?;
    c.SetIsPreviousEnabled(true)?;
    c.SetPlaybackStatus(MediaPlaybackStatus::Closed)?;

    let a = app.clone();
    c.ButtonPressed(&TypedEventHandler::<SystemMediaTransportControls, SystemMediaTransportControlsButtonPressedEventArgs>::new(
        move |_, args| {
            let name = match args.ok()?.Button()? {
                SystemMediaTransportControlsButton::Play => "play",
                SystemMediaTransportControlsButton::Pause | SystemMediaTransportControlsButton::Stop => "pause",
                SystemMediaTransportControlsButton::Next => "nexttrack",
                SystemMediaTransportControlsButton::Previous => "previoustrack",
                _ => return Ok(()),
            };
            crate::act(&a, name, None);
            Ok(())
        },
    ))?;

    let a = app.clone();
    c.PlaybackPositionChangeRequested(&TypedEventHandler::<SystemMediaTransportControls, PlaybackPositionChangeRequestedEventArgs>::new(
        move |_, args| {
            let t = args.ok()?.RequestedPlaybackPosition()?.Duration; // in 100 ns steps
            crate::act(&a, "seekto", Some(t as f64 / 10_000_000.0));
            Ok(())
        },
    ))?;

    *CONTROLS.lock().unwrap() = Some(c);
    Ok(())
}

fn span(ms: f64) -> TimeSpan {
    TimeSpan { Duration: (ms.max(0.0) * 10_000.0) as i64 }
}

/// A JPEG or PNG held in memory, as something Windows can show.
fn picture(bytes: &[u8]) -> windows::core::Result<RandomAccessStreamReference> {
    let Some(mem) = (unsafe { SHCreateMemStream(Some(bytes)) }) else {
        return Err(E_OUTOFMEMORY.into());
    };
    let stream: IRandomAccessStream = unsafe { CreateRandomAccessStreamOverStream(&mem, BSOS_DEFAULT)? };
    RandomAccessStreamReference::CreateFromStream(&stream)
}

/// Song, artist, album and cover (only when `changed`), playing or paused, and where in the song.
pub fn show(s: &Shown, art: Option<&[u8]>, changed: bool, pos: Option<(f64, f64)>) -> windows::core::Result<()> {
    let guard = CONTROLS.lock().unwrap();
    let Some(c) = guard.as_ref() else { return Ok(()) };
    if !s.has {
        c.SetPlaybackStatus(MediaPlaybackStatus::Closed)?;
        if changed {
            let d = c.DisplayUpdater()?;
            d.ClearAll()?;
            d.Update()?;
        }
        return Ok(());
    }
    if changed {
        let d = c.DisplayUpdater()?;
        d.ClearAll()?;
        d.SetType(MediaPlaybackType::Music)?;
        let m = d.MusicProperties()?;
        m.SetTitle(&HSTRING::from(s.title.as_str()))?;
        m.SetArtist(&HSTRING::from(s.artist.as_str()))?;
        m.SetAlbumTitle(&HSTRING::from(s.album.as_str()))?;
        if let Some(b) = art {
            if let Ok(p) = picture(b) {
                d.SetThumbnail(&p)?;
            }
        }
        d.Update()?;
    }
    c.SetPlaybackStatus(if s.playing { MediaPlaybackStatus::Playing } else { MediaPlaybackStatus::Paused })?;
    if let Some((at, dur)) = pos {
        let t = SystemMediaTransportControlsTimelineProperties::new()?;
        t.SetStartTime(span(0.0))?;
        t.SetMinSeekTime(span(0.0))?;
        t.SetEndTime(span(dur))?;
        t.SetMaxSeekTime(span(dur))?;
        t.SetPosition(span(at.min(dur)))?;
        c.UpdateTimelineProperties(&t)?;
    }
    Ok(())
}
