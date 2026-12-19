**Nuvio One TV 1.2.0-beta.6 - Curio, OneTube, Music, 24/7 and more (Part 1 of 3)**

🎬 **Meet Curio, your personalized movie curator**
- **Rebuilt engine:** learns taste from history and ratings, saves picks per profile, rebuilds daily and re-ranks instantly on rate/hide
- **Studio layout:** movie/series/documentary/anime choices, mood descriptions, backdrop/trailer, "Something different" shelf and "Why this?" in the poster menu
- **Rate and hide:** rate with undo; "Not for me" removes a title from Curio, Home and Library
- **Roll the dice:** pick type, mood, length, genre and era, then roll for one fitting pick. Watch the trailer, play, open details, roll again or mark Not for me; "Rolled before" keeps earlier rolls close
- **Watch stats:** "Your taste" card (genres, decades, languages, people, rated titles) and "How Curio is doing" 30-day counts
- **Ratings and hidden titles:** "Ask how it was after watching" card once per movie/season; Settings > Curio has Trakt import/export, tracker export and hidden titles with Unhide

▶️ **New OneTube interface**
- **New look:** top bar, tabs, focus wash and card styling; colors follow Nuvio's Appearance theme and AMOLED setting
- **Tabs:** Home, Subscriptions, History, Playlists, Live, Music, Gaming, News, Sports, Shorts and Channels; grids for Subscriptions, History, Playlists, Shorts and Channels
- **Search:** on-screen keyboard, recent searches, suggestions, and one press to the TV keyboard with voice and phone typing; hold Back jumps to Search from anywhere
- **Shorts:** tall video, Up/Down to move between shorts, OK to pause, action rail beside it
- **Settings and account:** new OneTube Settings page with all its categories, QR sign-in/account sheet, and the same settings as Nuvio's OneTube settings
- **Player card:** Chapters, Up next and Comments tabs, plus playlist and reply views over the playing video; Down opens the up-next card with an on-screen hint. Movies and Series players keep their existing controls

**Nuvio One TV 1.2.0-beta.6 - Curio, OneTube, Music, 24/7 and more (Part 2 of 3)**

🎵 **Music**
- **Dislikes stick:** disliked songs disappear from Home, Discover, Explore, Search, Library, playlists, Downloads, Local/server browsers and queues, across versions by the same artist. Current track skips; un-disliking restores
- **Video focus fixed:** Down from Play/transport and Up from Back/Minimize stay on the video controls
- **Minimized videos and lyrics:** leaving Music returns to the song at its audio position (or pauses); lyrics get proper padding and width; "Keep video playing when browsing" minimizes a video
- **Emby/Jellyfin:** shared libraries (folder or artist/album layout) play in the normal Music queue

🏠 **Home & Calendar**
- **Row alignment:** rows no longer stay shifted left after refresh; they reset to the first card when it changes, and saved-at-start rows stay at item 0
- **Calendar:** past releases are left out and an upcoming episode already in Continue Watching is not repeated; in-progress shows still list their next episode
- **Release timing:** date-only releases use the viewer's local day, fixing stale Next Up badges; future episodes show unavailable and unlock automatically

📺 **On Demand**
- **Provider copies:** appear next to embedded streams, more are checked, re-checks after import, capped at six best quality first
- **Continue Watching:** completed series episodes become Next Up cards with remaining counts; finished movies/series drop off. Hold OK for Details, Remove, Mark watched and Start from beginning
- **Provider player:** provider-only series use provider seasons/episodes, Watched/Resume labels and auto next after 3 seconds

⭐ **Ratings and fixes**
- **Ratings:** Ratings Map uses a reliable source again; rating cache uses both TMDB and IMDb IDs
- **Fixes:** Back on Home opens the side menu first (Back again shows exit prompt); embedded add-on streams show immediately and provider copies merge without restarting auto-selection

**Nuvio One TV 1.2.0-beta.6 - Curio, OneTube, Music, 24/7 and more (Part 3 of 3)**

📡 **Live TV, Sports & Sync**
- **24/7 sync:** your own 24/7 channels sync with your account, stay separate per profile and follow you between TVs; signing out clears the previous account's channels
- **Nuvio One 24/7:** channels behave as local generated channels, not provider playlists — no regular playlist row/loading, URL reads or guide matching/unused guide sources — while still showing in Live TV and the guide with their own schedules. Provider-owned 24/7 channels keep normal guide matching
- **24/7 playback:** series channels stay on the tuned episode/offset after reconnect and Next advances correctly; subtitled HD is preferred; a dead custom-channel pool gives up after five skipped entries. Removing a show also removes it from build-your-own 24/7 and cleans the aggregate playlist
- **Streams and DRM:** direct HTTP sources prefer 1080p then 720p/HD; DRM playlists using current Kodi guidelines play; blank legacy DRM tags no longer hide a valid type; ClearKey JSON with pipes parses correctly; per-host User-Agent fallback recovers if rejected
- **Sports:** "Only games on my channels" matches channels only; saved scores load alongside saved weeks/fixtures/listings; channels matching a listed network show as possible matches even without a guide show, and the quick name pass skips guide lookups
- **Settings and sync:** new "Group duplicate channels" switch; small-caps quality tags count as quality tags; switching profiles cancels old guide/channel jobs. Drive connect no longer auto backs up/restores, automatic sync starts off, failed backup reads cannot overwrite saved copies, and sign-out clears guide/poster cache, On Demand data, catch-up links, recording art, start guard and adult marks

🌍 **Localization**
- **Full pass:** Arabic, German, Spanish, French, Brazilian Portuguese and Polish now cover all current app strings, including the new Curio and OneTube screens

# Nuvio One 1.2.0-beta.5.11

## Highlights
- New **Remote buttons** settings page: customize what each remote button does in each part of the app.
- Curio mood switching is now instant, with smoother backdrops and trailers.
- Music: hold Back jumps to the player bar, and Like/Dislike are in the hold-OK menus.
- Widevine license redirects (HTTP 307/308) are fixed.

## Remote buttons
- New Settings → Remote buttons page for remapping the remote on this TV.
- Separate button layouts for Watching Live TV, TV Guide, Sports, Multi-view and Watching a movie.
- Choose different actions for a normal press and a press-and-hold.
- Actions include channel up/down, guide, channel list, info, options, audio, subtitles, seek, play/pause, chapters, favourites, return/stop and screen-specific shortcuts.
- Pick a button by pressing it on the remote, add other buttons, find a button by name, and apply an action on every screen where it works.
- Undo the last change, restore one button or put all buttons back to normal. Changes are saved on this TV and don't sync to other TVs.
- The remote's Stop button now stops Live TV playback from full screen and from the guide.
- Searching Settings finds the Remote buttons page.

## Music
- Hold Back in Music jumps to the player bar; the Menu button still does the same. A normal Back works as before, and with nothing playing or the player bar already focused, holding Back opens the Nuvio menu.
- Hold OK on a song now has Like and Dislike options; the same options are in the hold-OK menu for upcoming songs in the Now Playing queue. They behave like the player bar buttons, including the connected-service sync and removing/moving off disliked songs.

## Curio
- Changing mood switches shelves instantly instead of rebuilding them with a visible wait.
- Smoother Curio backdrops and trailers with less stutter.

## Live TV
- Widevine channels whose license server answers with an HTTP 307/308 redirect now follow the redirect with the license request intact, fixing channels that failed with HTTP 307 when VPN was off (such as TVNZ/Three).

# Nuvio One 1.2.0-beta.5.10

## Hotfix
- OneTube videos and Music tracks recover when YouTube refuses a stream's links partway through (HTTP 403): fresh links are fetched from another client and playback carries on from where it stopped (up to twice per video/track in ten minutes).
- Any OneTube playback error drops the cached links, so opening the video again asks YouTube anew instead of failing the same way at once.
- When a OneTube video still fails, the error screen names the YouTube client that served the links, so a screenshot shows which one failed.
- Music's Play button works again after an error (on screen or from the remote/system controls) by looking the track up with fresh links.
- YouTube hosts (googlevideo.com / youtube.com) no longer go through the HTTP/2 retry on a 403, so live streams start without the wait and later requests keep the client's own user agent.

# Nuvio One 1.2.0-beta.5.9

## Highlights
- Brand-new Music interface: redesigned shell and pages, hold-OK menus, pins, and a rebuilt Now Playing.
- Build your own 24/7 channels from any series or movie, with season picking and shuffle order.
- Dual subtitles: a second subtitle track with its own size, colour and position.
- Watch Stats now match the phone app's numbers.
- Catch-up limit setting caps how far back restart and catch-up work.
- Fire TV shortcut icon fixed.

## Music
- New Music interface across Home, Discover, Explore, Library, Search, Local, Servers and Settings, plus artist, album and playlist pages.
- Hold OK on songs and cards for Play next, Add to queue, Pin to Home and more; pinned items lead the Home row.
- Now Playing: tilted cover, Lyrics/Queue/Info tabs, reorderable and hideable buttons, lyrics size/alignment/width, lyrics over the music video, and full-screen Up Next.
- Audio visualizer that reads the song's own audio inside the player (no microphone), with an ambient animation until readings arrive.
- Search by remote mic key, on-screen keyboard, or your phone via QR code.
- Follow artists from detail pages (a sign-in sheet opens when signed out); the Servers tab shows only when a music server is connected.
- Dislike a song and it leaves the queue, radio and future picks — across all versions by that artist.
- Song matching is accent-insensitive; synced lyrics decode escaped punctuation; the sleep timer fades out over its last 30 seconds.
- The Menu key jumps straight to the player bar from anywhere in Music.

## Live TV
- Tidy View is back in On Demand: a switch in the top bar arranges movies and shows into tidy collections and folders you can browse in the Classic, Grid or Modern layouts (adult folders ask for the parental PIN).
- Your own 24/7 channels: pick whole seasons of a series or a movie from the title page or poster menu, name the channel, and optionally shuffle the order so everything plays once before repeats. Channel definitions sync to your other TVs automatically.
- Custom channel add/edit/remove in Settings no longer re-reads playlists or re-matches the guide in the background.
- Catch-up limit setting (provider default, or 1–7 days) caps how far back restart and catch-up work.
- Playlist style chooser in settings: collapsed foldable playlist headings inside groups, or a separate playlist column.
- 24/7 tuning is much more reliable: partial stream results are kept instead of discarded, waits for subtitles, language and debrid are capped, bad and sample/trailer links are excluded, and the whole pick gives up to a reconnect after 45 seconds instead of hanging.
- SMB "delete oldest" stops with about 500MB free instead of deleting every finished recording.
- Removing a half-watched episode from Continue Watching no longer brings it back as Next Up.
- Channel-name matching folds unicode lookalikes (including tiny-letter tags) before cleaning.
- Sports follow search opens the keyboard on OK instead of when the row is focused.
- Sports channel rows match the upcoming-row layout, with channel counts in the headings.
- Sports OK/hold hints follow your swap setting everywhere, and a held OK no longer carries through into full screen.
- "Only games on my channels" now explains that it matches channels from your Live TV playlists in the guide, not stream sources.
- Live TV subtitle look now actually applies: bold, outline, text colour and background choices in the gear panel are saved and used (previously they were saved but ignored).
- Multiview panes no longer freeze on the extra panes after a focus change (frame-by-frame feeding on all boxes, not just Amlogic).
- Open a title from Live TV search or the guide straight on its Nuvio page, episode focused; Back returns to the guide.
- "Find & stream" from the guide or player now searches Nuvio's catalogs and On Demand (not Live TV channels).

## Playback & subtitles
- VPN profile restores never interrupt playback: with protection off they skip entirely, and while a restore runs, playback ignores settings restarts instead of failing or restarting the video.
- DRM lines with the `drm_legacy` alias and Kodi ClearKey `keyids` JSON now play.
- Dual subtitles on ExoPlayer: pick a second add-on subtitle to show above the main line or at the top, with its own size, colour and position, saved per profile.
- Home rows no longer sit shifted left after a refresh.
- The playback bug-report button asks for confirmation first, and the report ID stays visible until dismissed.
- OneTube tabs no longer refresh themselves unless you turn auto-refresh back on in settings.
- OneTube seek-bar thumbnails now have their own switch in OneTube settings, separate from the main player's.
- OneTube starts faster on videos with many caption tracks (linear manifest scan instead of a whole-manifest regex).

## Curio & stats
- Watch Stats use the phone app's calculation exactly: per-activity maximum of tracked time and estimated runtime, with real runtimes hydrated in the background — TV and phone totals now agree.
- Type balance, episode counts and taste segments ported from mobile.
- Watch Stats layout no longer clips at 1080p.

## Performance, memory & startup
- The account client is built on a background startup thread so cold start no longer blocks the first frame on it.
- Nothing decodes larger than the screen (Coil bitmap cap), cutting oversized logo and backdrop decode cost.
- The details hero gradient draws only its visible portion.
- The auth diagnostics queue is read once and rewritten only when something was sent or added.
- MDBList ratings already in cache now show with the detail page's first frame instead of a layout-shifting moment later.
- Fixed a credential-sync failure on every launch (the device-local Gemini key is no longer sent to a server that rejects it) and stopped sync errors from logging auth headers.

## Other fixes
- The Fire TV home-screen and app-launcher icon now appears (artwork moved to the drawable folders Fire's launcher reads).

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
