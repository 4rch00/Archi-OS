# Nuvio One 1.2.0-beta.5.8

## Highlights
- OneTube navigation now returns to the card you left and starts new rows on their first card.
- Favorites renumber 1…N and update after reordering.
- Channel Order saves arrow moves and the Group by choice.
- Curio paints its first shelf sooner.
- Usenet beta with built-in indexers and on-device playback.

## Live TV
- Channel Order now saves playlist/add-on, quality and preferred-group order.
- Favorites always number 1…N in display order and renumber after a reorder.
- Favorites and custom groups follow Name/Number sort until arranged by hand; A–Z sort added.
- Custom 24/7 restored in the guide playlist column and in settings.
- Confirmation before removing a Custom 24/7 channel.
- Series playlists no longer run in the automatic update cycle or appear in playlist lists.
- 24/7 playlists with no registered series keep their channels instead of failing the update.
- Hold-OK menu can choose a stream for grouped channels.
- Series recordings fall back to the same channel in another playlist when catch-up fails.
- Favorited search-only channels now appear in Favorites and heal when the channel is found again.
- Hand-matched guide channels keep their built-in guide across TV/phone sync.
- Saved playlists are re-read once so channels pick up newer Kodi DRM lines; quotes are stripped from `#EXTVLCOPT`.
- Hide/show-all in the guide uses a safer cancel-first menu.
- Playback restarts if the picture freezes after leaving full screen.
- Multiview keeps a game’s add-on stream in the first pane when opened from the play bar.
- Picked/playing items in Multiview and Sports use the theme colour; only the remote highlight is an outline.
- Backups match channel names regardless of spacing (`itv1` / `itv 1`).

## Sports
- Add Watch and optional autoplay for live games.
- “Sort channels” now works and persists.
- Tap/hold game actions can be swapped with a toggle in Sports settings.
- Scores load with VPN enabled, using the shared copy when ESPN refuses.
- Removed the fake Chrome browser name sent to ESPN.
- Game pages show readable weight labels, full standings and scrolling details.
- No score alerts for the game currently on screen; goal pop-ups only for low-scoring sports.
- Turning scoring alerts off clears pending alert cards.
- Game Card can be shown on the Info Panel.
- The video window’s channel starts again when returning to Sports.
- Home/Sports read all saved scores when a Sports row appears; remove-from-home fixed.

## Recordings & On Demand
- Recording resume position syncs across TVs and phones, with minutes left shown on cards.
- Resume merge handles legacy untimed spots, future device clocks, cleared entries and old spots without overwriting newer account progress.
- Recording resume is always synced, not tied to Favorites.
- New setting to record future shows live instead of saving them from catch-up.
- On Demand downloads are shared by every profile on the TV, like recordings.

## OneTube
- 3-column and late-card focus issue fixed.
- Chapters button restored in the bottom control row and for search playback.
- One report button instead of duplicates.
- Stream links renew on HTTP 403.
- Buffering is capped near the playhead.

## Curio
- History reads run in parallel; the deck paints from mood pools/catalogs before TMDB finishes.
- TMDB seed lookups run in parallel with caching.
- 48dp chips, poster focus outline and delayed focus requests.
- Rate moved to the top of poster menus.

## Playback
- ClearKey DRM streams from add-on keys.
- Add-on subtitles served as ZIP archives supported.
- TrueHD SIGSEGV fixed on armeabi-v7a.
- Non-ASCII HTTP headers sanitized.
- Media3 extractor updated for empty out-of-band tx3g cues.
- Start-playback buffer values clamped to safe minimums.
- Stream autoplay exclusion regex guarded against bad patterns.

## Sync & data safety
- Sync manifests stop older builds from deleting keys they don’t know.
- Profile backups claim only their own keys; exact key names are used for claims.
- Main sync keeps local keys that the remote cannot claim, including profiles with their own Drive backup.
- Catalog cache is schema-versioned, validated on read, drops corrupt entries and trims only the oldest past the cap.

## Trakt
- Sync rebuilt on the snapshot engine.
- Only the engine rating provider is registered.
- Rating writes are profile-pinned; add/remove responses validate added/not-found.
- Connect/disconnect clears rating caches and the library snapshot.
- Cancelled episode lookups complete their waiters.
- 60-second gated refresh restored; stats respect `reset_at`.
- Ticker runs only in the foreground with exponential backoff.
- Identity changes clear old caches, refresh the snapshot, then load stats.

## Usenet (beta)
- Built-in Usenet indexer sources.
- Results merged into the normal stream lists.
- On-device NNTP playback/download path.
- Encrypted credential storage.
- Order, filters, dedupe and failure handling.
- Built-in row keeps focus and is inert during add-on moves.
- Prefetch is filtered and opt-in.
- Availability checks require IMDb/TMDb IDs.
- Downloads refuse ephemeral sidecar URLs.

## Performance, memory & startup
- Home startup reworked with a prefs snapshot gate, lazy activity injection, catalog disk cache and de-janked loading; startup no longer blocks on the library premieres fetch.
- Continue Watching metadata stored persistently.
- Live TV releases off-screen guide hours and pictures under memory pressure, keeps one channel list, and makes fewer copies on large playlists.
- Guide matching on huge playlists uses far less memory, fixing the open crash; completed guide updates release each guide’s full channel list so a second guide fits on small TVs.
- Mapped guide keys are read without building guide groups.
- Sports checks the score list less often when nobody is viewing scores.
- Background work waits at most 10 minutes for idle, then proceeds.
- Trailers start sooner and steadier.
- Blurred unwatched thumbnails use quarter-size bitmaps.
- Startup prefs with wrong value types seed defaults instead of crashing.

## Other fixes
- TV focus/accessibility: dead-Up fix, scrollable stream picker, stronger focus-ring contrast, destructive-dialog focus.
- Hero carousel active index clamped when items shrink.
- Profile DataStore cache removed only after scope cancellation.
- Fixed non-finite rating writes.
- OneTube renewal captures playback position earlier.
