/**
 * Time actually listened to each play of a song. It counts only while the audio is really playing, so seeking ahead,
 * buffering and pauses add nothing, and each play gets its own number, so playing a short song twice counts twice.
 */
export class ListenMeter {
  constructor(now = () => Date.now()) { this.now = now; this.cur = null; this.seq = 0; }
  /** A new play starts (or none, with no track). Returns what the play that ended was worth. */
  begin(track) {
    const ended = this.current();
    this.cur = track ? { track, ms: 0, since: null, occ: ++this.seq } : null;
    return ended;
  }
  /** The audio is playing. */
  run() { if (this.cur && this.cur.since == null) this.cur.since = this.now(); }
  /** The audio stopped (pause, buffering, end). */
  stop() { if (this.cur && this.cur.since != null) { this.cur.ms += this.now() - this.cur.since; this.cur.since = null; } }
  /** The play under way: its song, the time listened so far and which play it is. */
  current() {
    const c = this.cur;
    if (!c) return null;
    return { track: c.track, ms: c.ms + (c.since != null ? this.now() - c.since : 0), occ: c.occ };
  }
}
