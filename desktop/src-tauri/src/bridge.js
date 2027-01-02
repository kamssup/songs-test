// Runs in the Songs window before the website's own scripts (main.rs puts it there), in every page it opens.
//
// 1. Tells the website it is inside the app: window.__SONGS_DESKTOP__ (frontend/src/lib/desktop.js reads it).
// 2. The website already tells browsers what is playing through the Media Session API (player/mediasession.js).
//    This passes the same thing (song, artist, album, cover, playing or paused, position, and whether sound is
//    coming out of this window) to the app, which shows it in Windows' media controls and the tray; and it runs
//    the website's own play, pause, next, previous and seek handlers when those are pressed. The website needs
//    no change for any of it.
(function () {
  if (window.top !== window || window.__SONGS_DESKTOP__) return;
  window.__SONGS_DESKTOP__ = { version: '__VERSION__', os: 'windows' };
  var ms = navigator.mediaSession;
  if (!ms || typeof MediaSession === 'undefined') return;

  var handlers = {};
  var now = { title: '', artist: '', album: '', state: 'none', pos_ms: null, dur_ms: null };
  var artSrc = '';
  var media = [];
  var timer = 0;
  var lastSent = 0;

  function invoke(np) {
    var t = window.__TAURI_INTERNALS__;
    if (!t || !t.invoke) return;
    try { Promise.resolve(t.invoke('now_playing', { np: np })).catch(function () {}); } catch (e) { /* not in the app */ }
  }
  // Sound comes out of this window (not just a song playing on the phone, which the website also shows).
  function here() {
    for (var i = 0; i < media.length; i++) if (!media[i].paused && !media[i].ended) return true;
    return false;
  }
  // art: null = the same cover as before, '' = no cover, otherwise the cover as base64
  function send(art) {
    clearTimeout(timer);
    lastSent = Date.now();
    invoke({
      title: now.title, artist: now.artist, album: now.album, state: now.state, here: here(),
      pos_ms: now.pos_ms, dur_ms: now.dur_ms, art: art === undefined ? null : art,
    });
  }
  function push(soon) {
    clearTimeout(timer);
    timer = setTimeout(function () { send(); }, soon ? 30 : 150);
  }

  function pick(list) {
    if (!list || !list.length) return '';
    for (var i = 0; i < list.length; i++) if (/^300x/.test(list[i].sizes || '')) return list[i].src;
    return list[list.length - 1].src || '';
  }
  // Windows can't open the cover itself (it needs this window's sign-in), so the window fetches it and hands it over.
  function loadArt(src) {
    fetch(src, { credentials: 'same-origin' })
      .then(function (r) { if (!r.ok) throw new Error('cover ' + r.status); return r.blob(); })
      .then(function (b) {
        if (b.size > 600000) throw new Error('cover too big');
        return new Promise(function (ok, no) {
          var f = new FileReader();
          f.onload = function () { ok(String(f.result).split(',')[1] || ''); };
          f.onerror = no;
          f.readAsDataURL(b);
        });
      })
      .then(function (data) { if (src === artSrc) send(data); })
      .catch(function () { if (src === artSrc) send(''); });
  }
  function onMeta(m) {
    now.title = (m && m.title) || '';
    now.artist = (m && m.artist) || '';
    now.album = (m && m.album) || '';
    var src = m ? pick(m.artwork) : '';
    push(true);
    if (src === artSrc) return;
    artSrc = src;
    if (src) loadArt(src); else send('');
  }

  var proto = MediaSession.prototype;
  var md = Object.getOwnPropertyDescriptor(proto, 'metadata');
  var sd = Object.getOwnPropertyDescriptor(proto, 'playbackState');
  if (md && md.set) {
    Object.defineProperty(ms, 'metadata', {
      configurable: true, enumerable: true,
      get: function () { return md.get.call(ms); },
      set: function (v) { md.set.call(ms, v); onMeta(v); },
    });
  }
  if (sd && sd.set) {
    Object.defineProperty(ms, 'playbackState', {
      configurable: true, enumerable: true,
      get: function () { return sd.get.call(ms); },
      set: function (v) { sd.set.call(ms, v); now.state = String(v); push(true); },
    });
  }
  var realHandler = proto.setActionHandler;
  ms.setActionHandler = function (name, fn) {
    if (fn) handlers[name] = fn; else delete handlers[name];
    return realHandler.call(ms, name, fn);
  };
  var realPos = proto.setPositionState;
  if (realPos) {
    ms.setPositionState = function (p) {
      if (p && p.duration > 0) { now.dur_ms = p.duration * 1000; now.pos_ms = (p.position || 0) * 1000; }
      else { now.dur_ms = null; now.pos_ms = null; }
      if (Date.now() - lastSent > 900) push();
      return realPos.call(ms, p);
    };
  }

  // Watch the website's audio, to know whether sound comes out of this window.
  var realPlay = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function () {
    if (media.indexOf(this) < 0) {
      media.push(this);
      var el = this;
      ['playing', 'pause', 'ended', 'emptied'].forEach(function (e) { el.addEventListener(e, function () { push(); }); });
    }
    return realPlay.apply(this, arguments);
  };

  // Pressed in Windows' media controls, on a media key, or in the tray (main.rs calls this).
  window.__songsDesktopAct = function (name, secs) {
    var f = handlers[name] || (name === 'pause' ? handlers.stop : null);
    if (!f) return false;
    try { f(name === 'seekto' ? { action: name, seekTime: secs } : { action: name }); } catch (e) { /* the website's own error */ }
    return true;
  };

  // Leaving the page (a reload, or the offline screen): nothing plays here until the next page says so.
  window.addEventListener('pagehide', function () {
    now = { title: '', artist: '', album: '', state: 'none', pos_ms: null, dur_ms: null };
    media = [];
    artSrc = '';
    send('');
  });
})();
