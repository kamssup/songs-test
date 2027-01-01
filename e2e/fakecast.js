// Stands in for Google's Cast script and a Chromecast: the parts Songs uses, with a receiver that really plays the
// links it is sent. It fetches them without cookies first, as a Chromecast would.
(() => {
  const later = (f) => setTimeout(f, 15);
  const el = document.createElement('audio');
  const rx = { el, vol: 0.35, items: [], cur: null, media: null, loads: 0, reach: !window.__castUnreachable, statuses: [] };
  window.__rx = rx;
  let ids = 0, session = null;
  const ctxL = {};
  const fire = (type, e) => (ctxL[type] || []).forEach((f) => f(e));

  class Media {
    constructor() { this.l = []; this.idleReason = null; this.playerState = 'BUFFERING'; }
    get media() { return rx.cur?.media; }
    get items() { return rx.items; }
    get currentItemId() { return rx.cur?.itemId; }
    addUpdateListener(f) { this.l.push(f); }
    say(state, idle = null) { later(() => { if (rx.media !== this) return; this.playerState = state; this.idleReason = idle; this.l.forEach((f) => f(state !== 'IDLE')); }); }
    getEstimatedTime() { return el.currentTime; }
    play(_, ok) { el.play(); ok?.(); }
    pause(_, ok) { el.pause(); ok?.(); }
    seek(r, ok) { el.currentTime = r.currentTime; ok?.(); }
    stop(_, ok) { el.removeAttribute('src'); el.load(); this.say('IDLE', 'CANCELLED'); ok?.(); }
    queueInsertItems(r, ok) { later(() => { rx.items = [...rx.items, ...r.items.map((i) => ({ ...i, itemId: ++ids }))]; ok(); }); }
    queueRemoveItems(r, ok) { later(() => { rx.items = rx.items.filter((i) => !r.itemIds.includes(i.itemId)); ok(); }); }
  }
  async function start(item, at, autoplay) {
    rx.cur = item;
    const m = rx.media;
    m.say('BUFFERING');
    const r = rx.reach ? await fetch(item.media.contentId, { credentials: 'omit', headers: { Range: 'bytes=0-1' } }).catch(() => null) : null;
    rx.statuses.push(r?.status ?? 0);
    if (rx.cur !== item) return;
    if (!r || r.status !== 206) { m.say('IDLE', 'ERROR'); return; }
    el.src = item.media.contentId;
    el.currentTime = at;
    if (autoplay) el.play().catch(() => {}); else m.say('PAUSED');
  }
  el.addEventListener('playing', () => rx.media?.say('PLAYING'));
  el.addEventListener('pause', () => { if (!el.ended) rx.media?.say('PAUSED'); });
  el.addEventListener('ended', () => {
    const next = rx.items[rx.items.indexOf(rx.cur) + 1];
    if (next) start(next, 0, true); else rx.media.say('IDLE', 'FINISHED');
  });

  class Session {
    constructor() { this.l = {}; }
    addEventListener(t, f) { (this.l[t] ||= []).push(f); }
    getCastDevice() { return { friendlyName: 'Kitchen speaker' }; }
    getVolume() { return rx.vol; }
    setVolume(v) { rx.vol = v; later(() => (this.l.VOLUME || []).forEach((f) => f({ volume: v }))); return Promise.resolve(); }
    getMediaSession() { return rx.media; }
    loadMedia(req) {
      rx.loads += 1;
      rx.media = new Media();
      rx.items = req.queueData.items.map((i) => ({ ...i, itemId: ++ids }));
      start(rx.items[0], req.currentTime, req.autoplay);
      return new Promise((ok) => later(ok));
    }
  }
  const ctx = {
    setOptions(o) { rx.options = o; },
    addEventListener(t, f) { (ctxL[t] ||= []).push(f); },
    getCastState: () => (session ? 'CONNECTED' : 'NOT_CONNECTED'),
    async requestSession() { session = new Session(); fire('SESSION', { sessionState: 'SESSION_STARTED', session }); fire('CAST', {}); },
    endCurrentSession() { if (!session) return; const s = session; session = null; el.pause(); rx.media = null; fire('SESSION', { sessionState: 'SESSION_ENDED', session: s }); fire('CAST', {}); },
  };
  rx.unplug = () => ctx.endCurrentSession();
  const bag = class { constructor(...a) { this.a = a; } };
  window.cast = { framework: { CastContext: { getInstance: () => ctx }, CastContextEventType: { CAST_STATE_CHANGED: 'CAST', SESSION_STATE_CHANGED: 'SESSION' },
    SessionEventType: { MEDIA_SESSION: 'MEDIA', VOLUME_CHANGED: 'VOLUME' } } };
  window.chrome = window.chrome || {};
  window.chrome.cast = {
    AutoJoinPolicy: { TAB_AND_ORIGIN_SCOPED: 'tab' }, Image: class { constructor(url) { this.url = url; } },
    media: { DEFAULT_MEDIA_RECEIVER_APP_ID: 'CC1AD845', StreamType: { BUFFERED: 'BUFFERED' },
      MediaInfo: class { constructor(id, type) { this.contentId = id; this.contentType = type; } }, MusicTrackMediaMetadata: bag, QueueData: bag, SeekRequest: bag,
      QueueItem: class { constructor(media) { this.media = media; } }, LoadRequest: class { constructor(media) { this.media = media; } },
      QueueInsertItemsRequest: class { constructor(items) { this.items = items; } }, QueueRemoveItemsRequest: class { constructor(i) { this.itemIds = i; } } },
  };
  later(() => window.__onGCastApiAvailable(true));
})();
