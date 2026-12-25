# Nuvio One TV 1.2.0-beta.7.5

**Merry Christmas and Happy Holidays!**

This holiday update brings Franchise Road Maps, a major Music update with phone–TV sync, OneTube improvements, better 24/7 playback, and a large-playlist performance pass for Live TV.

## Highlights
- **Franchise Road Maps:** follow each franchise's movies and shows in watch order, with progress, a full road map, and a Home row.
- **Music that syncs and keeps playing:** likes, playlists, albums, followed artists, recents and stats sync through your Nuvio account; songs play through without stopping partway; music videos start faster and look sharper.
- **OneTube improvements:** a new **Autoplay in row order** setting plays the next video to the right, and News shows your local area while signed in.
- **24/7 channels:** episodes play to their real end, the next episode starts without a loading screen, and better episode matching reduces wrong-show and repeated-episode plays.
- **Large playlists load better on low-memory TVs:** full guides load, use less memory, and playback stays smooth while updates run.

## Franchise Road Maps
- **New Home row:** “Franchise Road Maps” lists each franchise's movies and shows in watch order, with where you are: **Continue**, **Up next**, or **Starts with**, plus a watched count.
- **Road map screen:** open a franchise to see its route with chapters, sagas, crossovers, release timing, and which titles you've watched or are in progress.
- **Continue Route:** jump straight to the next unwatched title or episode; Back from a title or player returns to the road map.
- **Per-profile progress:** road-map progress follows the active profile's watched state; showing and hiding franchises is saved per profile.
- **Manage franchises:** choose which franchises show on Home by category, or move/turn off the row in **Reorder Home Catalogs**.
- **Included and updated:** road-map packs come included, update automatically when new packs are available, and keep the saved copy for offline use.

## Music
- **OneTube and Music no longer sign you out when you close and reopen the app.** If you were already signed out before this update, sign in once more.
- **Library sync:** your likes, playlists, saved albums, followed artists, recents, dislikes and listening stats now sync between your phone and TV through your Nuvio account (or Google Drive), and Music add-ons sync too. Works without a YouTube sign-in; sync with the phone requires the matching Nuvio phone app update.
- **Songs play through:** songs no longer stop after about a minute; streams are cached while playing and refused links are refreshed.
- **Music videos:** start faster, play in higher quality, sharpen while you watch, and support seeking. Switching between a song and its video no longer interrupts the sound.
- **Better matching and recommendations:** official music videos are preferred, liked videos appear as their songs, and radio, autoplay and search avoid playing the same song twice.
- **Better library tools:** saved albums, playlist editing, Apple Music and Tidal playlist imports, and playlists that open from a saved copy.
- **Separate libraries per YouTube account:** each YouTube account keeps its own music data; existing music stays with the first account.
- **Now Playing:** choose a song's source or music video, see stream info, and get smoother lyrics.
- **Home and stats:** new Most played, History, Live shows and New from your artists rows, a listening stats page, and Libre.fm support.
- **Add-on songs:** if an add-on doesn't have the file, lower qualities and then YouTube Music are tried instead of skipping the song.
- **More fixes:** Follow artist now works signed out, Watch Later is hidden, and covers fill the screen without black bars.

## OneTube
- **Autoplay in row order:** a new setting (off by default) plays the next video to the right in the same row.
- **Local news while signed in:** News now shows your local area when you're signed in.
- **Stays signed in:** closing and reopening the app no longer signs you out of OneTube or Music.

## 24/7 channels
- Episodes play to their real end instead of stopping early.
- The next episode loads during the last minute and starts without the loading screen.
- **Better episode matching:** 24/7 channels prefer the source whose episode number, season/episode metadata, filename and show title match the scheduled episode, reducing wrong-show and repeated-episode matches when add-ons return conflicting sources.

## Performance, Live TV and Sports
- **Very large playlists now load their full TV guides on low-memory TVs.**
- **Large guides load faster and use less memory:** in large-playlist testing on a 1.5 GB Fire TV, guides loaded about 32–41% faster and used about 31–40% less memory after loading.
- **Smoother playback while updates run:** guide building waits for playback when a guide is already on screen, and heavy background jobs run one at a time.
- **Fewer dropped frames during updates:** dropped frames fell by about two-thirds in large-playlist testing.
- **Automatic On Demand imports wait for playback on low-memory TVs and take turns with guide and Sports work;** manual updates start immediately.
- **Sports does less background work on low-memory TVs until you open Sports or Multiview:** it still handles followed, pinned, reminder and alert games and games in Home Sports rows; opening Sports or Multiview searches everything, with live games matched first.
- **More reliable guides:** interrupted guide reads keep the published guide and retry; after repeated failures the app suggests hiding unwatched groups in each profile.
- **No brief hidden-channel flash:** the channel list is built from the saved profile's settings, and the guide shows “Loading…” until ready.
- **Clean profile switching:** switching profiles clears the previous profile's listings.
- **Music playback stays smooth:** long background jobs, mainly Sports matching, slow down while Now Playing is on screen.

---

**Credits:** Franchise Road Maps are based on [Doomsday](https://github.com/tjklint/jellyfin-doomsday) by tjklint (GPLv3). Franchise emblems are from game-icons.net (CC BY 3.0), and the display typeface is Big Shoulders Display (SIL OFL 1.1).
