# Songs — internal API contract (backend <-> frontend)

All JSON. Browser writes (POST/PUT/PATCH/DELETE) need header `X-Request: GaiaSongs`. Session cookie `gs_session`.
Errors: `{"error": "<code>", "message": "<human text>"}` with proper HTTP status. Never tracebacks.
Only `published` tracks are visible to non-admins. IDs are integers. Track object (`T`):
`{id,title,artist:{id,name},artists:[{id,name}],album:{id,title}|null,album_artist,track_no,disc_no,year,genres:[],explicit,duration_ms,cover_id|null,color|null,liked:bool,play_count,has_lyrics,status}`
Cover image: `GET /api/covers/<id>?size=96|300|800`. Artist image: `/api/covers/<image_id>` too.

## Auth  (/api/auth)
- GET  /api/auth/config -> {registration, google:bool, setup_needed:bool, transcoding:bool, downloads:bool, api_version:int, android:{version_code,version_name,min_version_code}|null}  (transcoding false: every quality streams the uploaded file; downloads false: listeners cannot save song files)
- GET  /api/me -> {user:{id,email,display_name,avatar_id,role,google_linked,has_password}} | 401
- POST /api/auth/login {email,password}; POST /api/auth/register {email,password,display_name,invite}; POST /api/auth/logout; POST /api/auth/logout-all
- GET  /api/auth/google/start -> 302 ; GET /api/auth/google/callback ; POST /api/auth/google/link {password}
- POST /api/auth/reset/request {email}; POST /api/auth/reset/confirm {token,password}
- PATCH /api/me {display_name}; POST /api/me/password {current,new}; POST /api/me/avatar (multipart image); DELETE /api/me {password}
- GET /api/me/sessions -> [{id,device_name,last_seen,current}]; DELETE /api/me/sessions/<id>
- GET /api/me/export ; POST /api/me/import

## Android app (routes/app_android.py)
- GET /api/app/android -> {version_code,version_name,size,sha256,notes,min_version_code,url} | 404 when the server has no APK (auth required). Read from android/release/latest.json.
- GET /api/app/android/songs.apk (auth required; Range supported). For the app's updater only: a browser (Accept: text/html) is redirected to the Gaia Store page. POST /api/app/android/link -> 410 (people install with the Gaia Store app). /api/auth/config android also has store_url, store_package.
- GET /api/auth/app/start?challenge=<base64url sha256(verifier)>&scheme=songs|songs-debug -> 302 to /api/auth/app/done (signed in) or Google sign-in; Google's callback then returns there instead of "/"
- GET /api/auth/app/done -> 302 songs://auth?code=... (or ?error=...)
- POST /api/auth/app/exchange {code, verifier, device_name?} -> {user} + session cookie. Codes are single use and expire after 120 s.

## Library (read, auth required)
- GET /api/home -> {greeting, shelves:[{id,title,kind:'tracks'|'albums'|'artists'|'playlists'|'mixes',items:[...]}]}
- GET /api/tracks?sort=&order=&offset=&limit=&q=&genre=&liked=1 -> {total,items:[T]}
- GET /api/tracks/<id> -> T + {info:{codec,bitrate,sample_rate,channels,licence,credit_text,source_url,composer,label,isrc,lyrics_text,lyrics_lrc,notes}}
- GET /api/albums?offset&limit&sort ; GET /api/albums/<id> -> {album, discs:[{disc_no,tracks:[T]}]}
- GET /api/artists ; GET /api/artists/<id> -> {artist,top_tracks:[T],albums:[],appears_on:[]}
- GET /api/genres -> [{name,count,color}] ; GET /api/genres/<name>
- GET /api/search?q= -> {top,songs,artists,albums,playlists}
- GET /api/tracks/<id>/stream?quality=original|high|normal|low  (Range, 206, ETag, Accept-Ranges)
- Save files (403 `downloads_disabled` for listeners when the admin turned it off): GET /api/tracks/<id>/download (attachment "Artist - Title.ext", the original upload when kept); GET /api/albums/<id>/download.zip ; GET /api/playlists/<id>/download.zip ; GET /api/likes/download.zip  (stored ZIPs, max 500 songs / 4 GB)
- GET /api/tracks/<id>/lyrics -> {lrc,text}
- POST /api/tracks/<id>/like ; DELETE /api/tracks/<id>/like ; GET /api/likes
- POST /api/history {track_id, ms_played, completed}
- GET /api/stats?range=week|month|year|all -> {total_ms,top_tracks,top_artists,top_genres,by_day:[{day,ms}]}
- GET /api/wrapped?year= -> wrapped summary (top songs/artists/genres/minutes/busiest day/first & last song/streak)
- GET /api/activity?offset&limit&type= -> personal activity log [{id,type,detail,created_at}]
- Playlists: GET/POST /api/playlists; GET/PATCH/DELETE /api/playlists/<id>; POST /api/playlists/<id>/tracks {track_ids,position?}; DELETE /api/playlists/<id>/tracks/<entry_id>; PATCH .../tracks/<entry_id> {before_id|after_id}; POST /api/playlists/<id>/duplicate; GET /api/playlists/<id>/export.m3u; POST /api/playlists/import-m3u; smart rules in `rules` JSON.
- Settings: GET/PUT /api/settings (user settings blob)

## Realtime / player
- GET /api/realtime?device_id=  SSE. events: `state` (full state), `devices` (list), `device_command` (targeted at that device), `toast`, `library` (live sync), `jam` (Jam info, below), `ping` every 10s.
- POST /api/devices/register {id?,name,type} -> {device_id}; POST /api/devices/<id>/heartbeat {position_ms?,playing?,track_id?,qid?,control_id?,rs?,seq?}; PATCH /api/devices/<id> {name}; DELETE /api/devices/<id>
- GET /api/player/state -> state:
  `{active_device_id,track:T|null,position_ms,server_ts,is_playing,volume(0-100),shuffle,repeat:'off'|'all'|'one',queue:[{qid,track:T,source,o?}],queue_index,context:{type,id,title}|null,devices:[{id,name,type,online,volume,active}],version,seek_id,control_id}`
  `o` is the entry's place in the list it came from (shuffle off puts it back); a device handing its queue back sends it as `orders`. `seek_id` goes up when the position is set on purpose (playing devices jump to it); `control_id` goes up on every seek, play, skip, pause or resume, and when playback stops at the end of the queue (a song ending and moving on to another entry that keeps playing leaves it as it is).
- POST /api/player/command {device_id(sender), cmd, target_device_id?, ...args}
  cmds: play {track_ids|context:{type,id},index?,position_ms?,target_device_id?,follow_active?}, pause, resume, toggle, next, prev, seek {position_ms}, volume {value, target_device_id?}, shuffle {value}, repeat {value}, queue_add {track_ids,next:bool}, queue_remove {qid}, queue_move {qid,to_index}, queue_clear, transfer {target_device_id}, report {position_ms,is_playing,track_id,qid?,control_id?,rs?,seq?,ended?,next_qid?,queue_index?} (sent by active device on progress/ended).
  The active device receives state events and plays; non-active devices act as remotes. Server computes live position from position_ms+server_ts. Active device with no heartbeat for 20s -> server pauses and sets active=null.
  Progress (heartbeat position/playing, and report without ended) is ignored when it names another song or queue entry (`track_id`, `qid`), a `control_id` older than the server's, or a `seq` not newer than one already taken in the same report session `rs` (one per page load or app start, shared by heartbeats and reports). So a late report can't undo a skip, seek, pause or resume, or move the position back; the heartbeat still marks the device online. A new `rs` starts its own numbering.
  A song-ended report (`ended`) with a `control_id` older than the server's is refused: the queue stays put and the response shows the server's song, which the device then plays (or holds paused) instead of the one it had started. Repeating the same report after a dropped answer moves the queue once.
  **Older clients.** Apps that don't send `control_id` (before 1.7.6) keep the old rules: their song-ended reports always move the queue, and their progress is ignored only for 3 s after a seek, pause, resume, restart or stop of the same song; a report older than that can still move the position. Apps that don't send `rs`/`seq` (before 1.7.7) have their progress taken in arrival order. Only clients that send `control_id`, `rs` and `seq` get guaranteed ordering.

## Chromecast (routes/cast.py)
- POST /api/cast/links {track_ids: [1-20]} -> {links: {"<id>": {url, type, cover|null}}, refused: {"<id>": "missing"|"format"}, expires_in}. `url` and `cover` are paths on this server that open without a login, for 12 h or until the session that asked ends.
- GET /api/cast/track/<id>?s&e&k (byte ranges, CORS open), GET /api/cast/cover/<id>?s&e&k -> 403 bad_link when wrong, expired or signed out.

## Jam (listen together, jam.py)
- GET /api/jam -> `{active:false}` or `{active:true,code,link:"/jam/CODE",control:'host'|'everyone',host_user_id,you_are_host,can_control,members:[{id,name,host,online,you}],max_members,version}`
- POST /api/jam {device_id} starts a Jam from your queue; POST /api/jam/join {device_id,code} (422 bad_code, 404 no_jam, 409 jam_full, 429); POST /api/jam/leave; POST /api/jam/control {control} (host only, 403 not_host).
- While in a Jam, state.context is `{type:'jam',id:CODE,title:'Jam'}`; play/pause/seek/next/prev/queue_move/queue_clear need the host or control=everyone (403 not_host), shuffle/repeat answer 409 jam_mode, queue_add works for everyone, and a guest's play adds the chosen song to the Jam's queue. The `jam` SSE event carries the same info object for the receiving listener.
- Invite page: GET /jam/<CODE> (website route).

## Waveform
- GET /api/tracks/<id>/waveform -> `{track_id,bars:[80 numbers 0..100]}` (cached a week), 404 no_waveform without ffmpeg or a file.

## Submissions (review only)
Listeners can no longer send songs (the /api/contribute endpoints were removed in 1.7.4). Submissions made before then can still be reviewed.
- GET /api/jobs/<id>
- Admin: GET /api/admin/submissions?status= ; GET/PATCH /api/admin/submissions/<id> (edit metadata before approval); POST .../approve ; POST .../reject {note}. Approval publishes the track (public to all users).

## Uploads (/api/uploads) — admins
- GET /api/uploads/limits -> {max_upload_mb, chunk_size, max_chunk, extensions}
- POST /api/uploads {filename,size} -> {upload_id,chunk_size}. 403 forbidden for non-admins.
- PUT /api/uploads/<id>?offset=N (raw bytes, at most max_chunk per request; streamed to disk) -> {received}; 409 with {received} when the offset is stale
- GET /api/uploads/<id> -> {received,size}; DELETE /api/uploads/<id> cancels. Uploads are private to their owner and expire after 24 hours.

## Admin (/api/admin, admin role)
- GET /api/admin/dashboard; GET /api/admin/tracks?status=&q= ; PATCH/DELETE /api/admin/tracks/<id>; POST /api/admin/tracks/<id>/publish|unpublish|reconvert|restore; POST /api/admin/tracks/bulk {ids,action}
- Upload (same as /api/uploads; kept for older clients): POST /api/admin/uploads {filename,size} -> {upload_id,chunk_size}; PUT /api/admin/uploads/<id>?offset=N (raw bytes); GET /api/admin/uploads/<id> -> {received}; POST /api/admin/uploads/<id>/complete -> {job_id,track_id}
- Jobs: GET /api/admin/jobs ; POST /api/admin/jobs/<id>/retry|cancel
- Albums/Artists CRUD+merge: /api/admin/albums, /api/admin/artists, POST /api/admin/artists/<id>/merge {into_id}; cover upload POST /api/admin/tracks/<id>/cover (multipart), /api/admin/artists/<id>/image
- Users: GET/PATCH /api/admin/users ; invites: GET/POST/DELETE /api/admin/invites ; POST /api/admin/users/<id>/reset-link
- Tokens: GET/POST/DELETE /api/admin/tokens
- Settings: GET/PUT /api/admin/settings
- Audit: GET /api/admin/audit?offset&limit&actor&action ; Activity (all users): GET /api/admin/activity?user_id=&type= ; GET /api/admin/stats (global listening stats)
- POST /api/admin/import-folder {path}
- Navidrome: GET /api/admin/navidrome -> {state, ready, url, version, status, songs_published, songs_linked, last_sync, scan, accounts[], log[]}; POST /api/admin/navidrome/sync|restart (202); DELETE /api/admin/navidrome/accounts/<user_id>
- Add songs (Downtify): GET /api/admin/downtify -> {ready, status, version, waiting_files, imports[], log[]}; GET /api/admin/downtify/find?q= (name or link) -> {kind, name, subtitle, cover_url, albums[], songs[{id,title,artists,album,cover_url,duration_ms,raw}]}; POST /api/admin/downtify/add {songs:[raw], rights} -> 202 {ids, imports}; GET /api/admin/downtify/imports; POST /api/admin/downtify/imports/<id>/retry; DELETE /api/admin/downtify/imports (clears done and failed); POST /api/admin/downtify/import-folder {rights}; POST /api/admin/downtify/restart; GET /api/admin/downtify/cover?url= (covers from known music image hosts only)
- 409 navidrome_not_ready / downtify_not_ready / addons_off while a part is installing, starting or off; 424 navidrome_error / downtify_error when the part answered with an error. (Not 502/503, which the site reads as the server being down.)

## Other music apps (Navidrome inside Songs)
- GET /api/me/navidrome -> {available, ready, state, url, username|null, password_set_at|null}
- POST /api/me/navidrome/password -> {url, username, password}: makes the user's Navidrome account if needed and gives it a new password, shown only in this answer (10 an hour)
- DELETE /api/me/navidrome: removes the user's Navidrome account
- /navidrome/... is Navidrome itself (web player; Subsonic API at /navidrome/rest for apps)

## Agent API /api/v1 (Bearer token) — see openapi.json
Scopes: tracks:read tracks:write playlists:write library:read publish.

## Activity log event types
login, logout, register, password_change, play, like, unlike, playlist_create, playlist_edit, device_transfer, remote_command, upload, contribute, search, settings_change. Plays are also stored in play_history (ms_played, completed, device_id, ts) and power Stats and Wrapped.

Frontend served from `dist/` at `/`, SPA fallback for non-/api paths. `/admin` is an SPA route.
