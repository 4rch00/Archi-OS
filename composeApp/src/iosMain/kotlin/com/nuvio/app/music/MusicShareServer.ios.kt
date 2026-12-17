@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import platform.Foundation.NSURL
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread

/**
 * iOS Music Share manager: starts/stops the on-LAN web player that lets a computer on the same
 * network browse the local library, stream or download each file (with HTTP Range support) and
 * download a ZIP of everything. The URL carries a random token, exactly like Android.
 */
actual object MusicShareServerManager {
    private val lock = SynchronizedObject()
    private val _state = MutableStateFlow(MusicShareState())
    actual val state: StateFlow<MusicShareState> = _state.asStateFlow()

    private var server: IosMusicShareServer? = null

    actual fun start() {
        synchronized(lock) {
            if (server != null) return
            val token = randomLanToken(12)
            val candidate = IosMusicShareServer(token, iosDeviceDisplayName())
            var port = -1
            var failureMessage: String? = null
            try {
                port = candidate.start()
            } catch (failure: Throwable) {
                failureMessage = failure.message ?: "Couldn't start sharing."
            }
            if (failureMessage != null) {
                runCatching { candidate.stop() }
                _state.value = MusicShareState(error = failureMessage)
                return
            }
            server = candidate
            val ip = DeviceIpAddress.get()
            _state.value = if (ip.isNullOrBlank()) {
                MusicShareState(
                    running = true,
                    url = null,
                    error = "No network address was found. Connect this device to Wi-Fi or Ethernet.",
                )
            } else {
                MusicShareState(running = true, url = "http://$ip:$port/m/$token/")
            }
        }
    }

    actual fun stop() {
        val old = synchronized(lock) {
            val current = server
            server = null
            _state.value = MusicShareState()
            current
        }
        runCatching { old?.stop() }
    }
}

/**
 * HTTP handler for the share server. Mirrors Android's `MusicShareServer` routes under
 * `/m/<token>/`:
 *  - `` -> dark web player page with inline track list (search, queue, seek, volume)
 *  - `file/<index>` -> audio file (full or `Range` 206 with `Content-Range`, `Accept-Ranges`)
 *  - `art/<index>` -> track artwork if it is a local file (iOS local tracks have no artwork)
 *  - `zip` -> streamed Store-only ZIP of every readable local track
 * Requests outside the token prefix get 403 "Forbidden.".
 */
private class IosMusicShareServer(
    private val token: String,
    private val deviceName: String,
) {
    private val http = MusicLanHttpServer(tag = TAG) { request -> handle(request) }

    fun start(): Int = http.start()

    fun stop() {
        http.stop()
    }

    private fun handle(request: LanHttpRequest): LanHttpResponse {
        val prefix = "/m/$token"
        val path = request.path
        if (path != prefix && !path.startsWith("$prefix/")) return lanForbidden()
        if (request.method != "GET" && request.method != "HEAD") {
            return LanHttpResponse(
                status = 405,
                contentType = "text/plain; charset=utf-8",
                body = LanHttpBody.Bytes("Method not allowed.".encodeToByteArray()),
                headers = listOf("Allow" to "GET, HEAD", "Cache-Control" to "no-store"),
            )
        }
        val relative = path.removePrefix(prefix).trimStart('/')
        val tracks = LocalMusicRepository.tracks.value
        return try {
            when {
                relative.isEmpty() -> lanHtmlResponse(webPlayerPage(tracks))
                relative == "zip" -> zipResponse(tracks)
                relative.startsWith("file/") -> fileResponse(
                    tracks = tracks,
                    indexText = relative.removePrefix("file/"),
                    rangeHeader = request.header("range"),
                )
                relative.startsWith("art/") -> artResponse(tracks, relative.removePrefix("art/"))
                else -> lanNotFound()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            InAppLogger.warn(TAG, "request ${request.path} failed: ${failure.message}")
            lanTextResponse("Couldn't read that file.", status = 500)
        }
    }

    private fun fileResponse(
        tracks: List<Song>,
        indexText: String,
        rangeHeader: String?,
    ): LanHttpResponse {
        val track = tracks.getOrNull(indexText.toIntOrNull() ?: -1) ?: return lanNotFound()
        val path = trackFilePath(track) ?: return lanNotFound()
        val name = downloadName(track, path)
        return lanFileResponse(
            path = path,
            contentType = mimeTypeForPath(path, defaultMime = "audio/mpeg"),
            rangeHeader = rangeHeader,
            headers = listOf("Content-Disposition" to "inline; filename=\"$name\""),
        ) ?: lanNotFound()
    }

    private fun artResponse(tracks: List<Song>, indexText: String): LanHttpResponse {
        val track = tracks.getOrNull(indexText.toIntOrNull() ?: -1) ?: return lanNotFound()
        val uri = track.thumbnailUrl?.takeIf { it.isNotBlank() } ?: return lanNotFound()
        val path = when {
            uri.startsWith("file://", ignoreCase = true) ->
                runCatching { NSURL(string = uri).path }.getOrNull()
            uri.startsWith("/") -> uri
            else -> null
        }?.takeIf { it.isNotBlank() } ?: return lanNotFound()
        return lanFileResponse(
            path = path,
            contentType = mimeTypeForPath(path, defaultMime = "image/jpeg"),
            rangeHeader = null,
        ) ?: lanNotFound()
    }

    private fun trackFilePath(track: Song): String? {
        track.localPath?.takeIf { it.isNotBlank() }?.let { return it }
        val uri = track.localUri?.takeIf { it.isNotBlank() } ?: return null
        return when {
            uri.startsWith("file://", ignoreCase = true) ->
                runCatching { NSURL(string = uri).path }.getOrNull()?.takeIf { it.isNotBlank() }
            uri.startsWith("/") -> uri
            else -> null
        }
    }

    // ---- web player page (same markup/behaviour as Android's MusicShareServer.webPlayerPage) ----

    private fun webPlayerPage(tracks: List<Song>): String {
        val device = escapeHtml(deviceName)
        val json = buildJsonArray {
            tracks.forEachIndexed { index, song ->
                add(
                    buildJsonObject {
                        put("i", index)
                        put("title", song.title)
                        put("artist", song.artist)
                        put("album", song.albumName.orEmpty())
                        put("duration", song.durationText.orEmpty())
                        put("art", if (!song.thumbnailUrl.isNullOrBlank()) "art/$index" else "")
                        put("file", "file/$index")
                    }
                )
            }
        }.toString().replace("</", "<\\/")

        val html = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width, initial-scale=1">
              <base href="/m/$token/">
              <title>Nuvio Music</title>
              <style>
                :root { color-scheme: dark; --bg:#07070a; --surface:#15151c; --surface2:#20202a;
                        --line:#2a2a36; --text:#f5f5f7; --muted:#a6a6b2; --dim:#74747f; --accent:#0a84ff; }
                * { box-sizing: border-box; }
                html, body { margin:0; height:100%; }
                body { background:var(--bg); color:var(--text); font-family:system-ui,-apple-system,"Segoe UI",sans-serif; }
                main { max-width:980px; margin:0 auto; padding:24px 18px 150px; }
                header { display:flex; flex-wrap:wrap; align-items:center; gap:12px; padding-bottom:16px;
                         border-bottom:1px solid var(--line); }
                .brand { font-size:28px; font-weight:800; letter-spacing:-.03em; }
                .sub { color:var(--muted); font-size:13px; margin-right:auto; }
                #search { background:var(--surface); border:1px solid var(--line); color:var(--text);
                          border-radius:999px; padding:9px 15px; min-width:220px; outline:none; }
                #search:focus { border-color:var(--accent); }
                .zip { color:#071018; background:var(--accent); text-decoration:none; font-weight:700;
                       font-size:12px; padding:9px 14px; border-radius:999px; white-space:nowrap; }
                ul { list-style:none; margin:14px 0 0; padding:0; }
                li { display:grid; grid-template-columns:34px 46px minmax(0,1fr) auto 30px; gap:12px;
                     align-items:center; padding:8px 6px; border-bottom:1px solid #1b1b24; border-radius:8px; }
                li:hover, li.on { background:var(--surface); }
                li.on { box-shadow:inset 3px 0 0 var(--accent); }
                .rowPlay { border:0; background:transparent; color:var(--text); font-size:15px; cursor:pointer;
                           width:30px; height:30px; border-radius:50%; }
                .rowPlay:hover { background:var(--surface2); }
                .art, .nowArt { overflow:hidden; border-radius:8px; background:linear-gradient(135deg,#242433,#101015);
                                display:flex; align-items:center; justify-content:center; }
                .art { width:46px; height:46px; }
                .art img, .nowArt img { width:100%; height:100%; object-fit:cover; }
                .note { color:var(--dim); font-size:20px; }
                .meta { min-width:0; }
                .title { font-weight:600; font-size:14px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
                .sub2 { color:var(--muted); font-size:12px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
                .dur { color:var(--dim); font-size:12px; }
                .dl { color:var(--dim); text-decoration:none; font-size:18px; width:28px; text-align:center; }
                .dl:hover { color:var(--accent); }
                .empty { color:var(--muted); padding:30px 0; }
                #player { position:fixed; left:0; right:0; bottom:0; background:rgba(12,12,17,.96);
                          border-top:1px solid var(--line); backdrop-filter:blur(18px);
                          padding:10px 18px 12px; display:grid; grid-template-columns:56px minmax(0,1fr) auto;
                          grid-template-areas:"art meta controls" "seek seek seek" "vol vol vol";
                          gap:8px 14px; align-items:center; }
                .nowArt { grid-area:art; width:56px; height:56px; }
                .nowMeta { grid-area:meta; min-width:0; }
                #nowTitle { font-weight:700; font-size:14px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
                #nowArtist { color:var(--muted); font-size:12px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
                .controls { grid-area:controls; display:flex; align-items:center; gap:4px; }
                .controls button { border:0; background:transparent; color:var(--text); font-size:18px;
                                   width:38px; height:38px; border-radius:50%; cursor:pointer; }
                .controls button:hover, .controls button.on { background:var(--surface2); color:var(--accent); }
                #play { background:var(--text); color:var(--bg); width:44px; height:44px; font-size:18px; }
                #play:hover { background:var(--accent); color:#fff; }
                .seek { grid-area:seek; display:flex; align-items:center; gap:10px; }
                .seek span { color:var(--dim); font-size:11px; min-width:34px; text-align:center; }
                input[type=range] { -webkit-appearance:none; appearance:none; height:4px; border-radius:2px;
                                    background:#3a3a48; outline:none; }
                input[type=range]::-webkit-slider-thumb { -webkit-appearance:none; width:12px; height:12px;
                                                          border-radius:50%; background:var(--text); cursor:pointer; }
                #seek { flex:1; }
                #vol { grid-area:vol; width:120px; justify-self:end; }
                #audio { display:none; }
                @media (max-width:620px) {
                  header { align-items:stretch; }
                  #search { flex:1 1 100%; order:5; }
                  li { grid-template-columns:30px 42px minmax(0,1fr) auto; }
                  .dur { display:none; }
                  #player { grid-template-columns:48px minmax(0,1fr); grid-template-areas:"art meta" "controls controls" "seek seek" "vol vol"; }
                  .controls { justify-content:center; }
                  #vol { justify-self:center; width:100%; }
                }
              </style>
            </head>
            <body>
              <main>
                <header>
                  <div>
                    <div class="brand">Nuvio Music</div>
                    <div class="sub">${tracks.size} track${if (tracks.size == 1) "" else "s"} on $device</div>
                  </div>
                  <input id="search" type="search" placeholder="Search title, artist or album" autocomplete="off">
                  <a class="zip" href="zip">Download all (.zip)</a>
                </header>
                <ul id="list"></ul>
                <p id="empty" class="empty" hidden>No tracks match that search.</p>
              </main>

              <div id="player">
                <div id="nowArt" class="nowArt"><span class="note">&#9834;</span></div>
                <div class="nowMeta">
                  <div id="nowTitle">Choose a track</div>
                  <div id="nowArtist">Your music, streamed from this device</div>
                </div>
                <div class="controls">
                  <button id="shuffle" title="Shuffle">&#128256;</button>
                  <button id="prev" title="Previous">&#9198;</button>
                  <button id="play" title="Play">&#9654;</button>
                  <button id="next" title="Next">&#9197;</button>
                  <button id="repeat" title="Repeat off">&#128257;</button>
                </div>
                <div class="seek">
                  <span id="cur">0:00</span>
                  <input id="seek" type="range" min="0" max="100" value="0" step="0.1">
                  <span id="dur">0:00</span>
                </div>
                <input id="vol" type="range" min="0" max="1" value="1" step="0.01" title="Volume">
              </div>
              <audio id="audio" preload="metadata"></audio>

              <script>
                var TRACKS = $json;
                var list = document.getElementById('list');
                var empty = document.getElementById('empty');
                var search = document.getElementById('search');
                var audio = document.getElementById('audio');
                var nowArt = document.getElementById('nowArt');
                var nowTitle = document.getElementById('nowTitle');
                var nowArtist = document.getElementById('nowArtist');
                var playBtn = document.getElementById('play');
                var prevBtn = document.getElementById('prev');
                var nextBtn = document.getElementById('next');
                var shuffleBtn = document.getElementById('shuffle');
                var repeatBtn = document.getElementById('repeat');
                var seek = document.getElementById('seek');
                var cur = document.getElementById('cur');
                var dur = document.getElementById('dur');
                var vol = document.getElementById('vol');
                var visible = TRACKS.slice();
                var currentId = null;
                var playing = false;
                var shuffle = false;
                var repeatAll = false;
                var repeatOne = false;
                var dragging = false;

                function esc(value) {
                  return String(value == null ? '' : value)
                    .replace(/&/g, '&amp;').replace(/</g, '&lt;')
                    .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
                }
                function fmt(seconds) {
                  if (!isFinite(seconds) || seconds < 0) return '0:00';
                  var total = Math.floor(seconds);
                  return Math.floor(total / 60) + ':' + String(total % 60).padStart(2, '0');
                }
                function art(t) {
                  return t.art ? '<img src="' + t.art + '" alt="" loading="lazy">' : '<span class="note">&#9834;</span>';
                }
                function trackById(id) {
                  for (var i = 0; i < TRACKS.length; i++) if (TRACKS[i].i === id) return TRACKS[i];
                  return null;
                }
                function visibleIndex() {
                  for (var i = 0; i < visible.length; i++) if (visible[i].i === currentId) return i;
                  return -1;
                }
                function render() {
                  var q = search.value.trim().toLowerCase();
                  visible = TRACKS.filter(function(t) {
                    return !q || (t.title + ' ' + t.artist + ' ' + t.album).toLowerCase().indexOf(q) >= 0;
                  });
                  var html = '';
                  for (var i = 0; i < visible.length; i++) {
                    var t = visible[i];
                    var on = t.i === currentId;
                    html += '<li data-i="' + i + '" class="' + (on ? 'on' : '') + '">' +
                      '<button class="rowPlay" title="Play">' + (on && playing ? '&#10074;&#10074;' : '&#9654;') + '</button>' +
                      '<div class="art">' + art(t) + '</div>' +
                      '<div class="meta"><div class="title">' + esc(t.title) + '</div>' +
                      '<div class="sub2">' + esc(t.artist) + (t.album ? ' &middot; ' + esc(t.album) : '') + '</div></div>' +
                      '<div class="dur">' + esc(t.duration) + '</div>' +
                      '<a class="dl" href="' + t.file + '" download title="Download">&#8681;</a></li>';
                  }
                  list.innerHTML = html;
                  empty.hidden = visible.length !== 0;
                }
                function updateBar() {
                  var t = currentId === null ? null : trackById(currentId);
                  nowTitle.textContent = t ? t.title : 'Choose a track';
                  nowArtist.textContent = t ? t.artist : 'Your music, streamed from this device';
                  nowArt.innerHTML = t ? art(t) : '<span class="note">&#9834;</span>';
                  playBtn.innerHTML = playing ? '&#10074;&#10074;' : '&#9654;';
                  if (t) {
                    var length = isFinite(audio.duration) ? audio.duration : 0;
                    seek.max = Math.max(1, length);
                    if (!dragging) seek.value = audio.currentTime || 0;
                    cur.textContent = fmt(audio.currentTime || 0);
                    dur.textContent = fmt(length);
                  }
                }
                function playIndex(i) {
                  if (i < 0 || i >= visible.length) return;
                  var t = visible[i];
                  currentId = t.i;
                  audio.src = t.file;
                  audio.play();
                  updateBar();
                  render();
                }
                function toggle() {
                  if (currentId === null) { playIndex(0); return; }
                  if (audio.paused) audio.play(); else audio.pause();
                }
                function next() {
                  var at = visibleIndex();
                  if (shuffle && visible.length > 1) {
                    var pick;
                    do { pick = Math.floor(Math.random() * visible.length); } while (pick === at);
                    playIndex(pick);
                    return;
                  }
                  if (at < visible.length - 1) { playIndex(at + 1); return; }
                  if (repeatAll) { playIndex(0); return; }
                  playing = false;
                  updateBar();
                  render();
                }
                function previous() {
                  var at = visibleIndex();
                  if (at > 0) playIndex(at - 1);
                  else if (visible.length) playIndex(visible.length - 1);
                }
                function updateRepeat() {
                  repeatBtn.classList.toggle('on', repeatAll || repeatOne);
                  repeatBtn.innerHTML = repeatOne ? '&#128257;' : '&#128259;';
                  repeatBtn.title = repeatOne ? 'Repeat one' : (repeatAll ? 'Repeat all' : 'Repeat off');
                }
                list.addEventListener('click', function(event) {
                  if (event.target.closest('.dl')) return;
                  var row = event.target.closest('li');
                  if (!row) return;
                  playIndex(parseInt(row.getAttribute('data-i'), 10));
                });
                search.addEventListener('input', render);
                playBtn.addEventListener('click', toggle);
                nextBtn.addEventListener('click', next);
                prevBtn.addEventListener('click', previous);
                shuffleBtn.addEventListener('click', function() {
                  shuffle = !shuffle;
                  shuffleBtn.classList.toggle('on', shuffle);
                });
                repeatBtn.addEventListener('click', function() {
                  if (!repeatAll && !repeatOne) repeatAll = true;
                  else if (repeatAll) { repeatAll = false; repeatOne = true; }
                  else { repeatOne = false; }
                  updateRepeat();
                });
                seek.addEventListener('pointerdown', function() { dragging = true; });
                seek.addEventListener('pointerup', function() { dragging = false; });
                seek.addEventListener('input', function() {
                  if (isFinite(audio.duration)) audio.currentTime = parseFloat(seek.value);
                });
                vol.addEventListener('input', function() { audio.volume = parseFloat(vol.value); });
                audio.addEventListener('play', function() { playing = true; updateBar(); render(); });
                audio.addEventListener('pause', function() { playing = false; updateBar(); render(); });
                audio.addEventListener('timeupdate', updateBar);
                audio.addEventListener('ended', function() {
                  if (repeatOne) { audio.currentTime = 0; audio.play(); }
                  else next();
                });
                document.addEventListener('keydown', function(event) {
                  if (event.target && event.target.tagName === 'INPUT') return;
                  if (event.code === 'Space') { event.preventDefault(); toggle(); }
                  else if (event.code === 'ArrowRight' && isFinite(audio.duration)) {
                    audio.currentTime = Math.min(audio.duration, audio.currentTime + 5);
                  } else if (event.code === 'ArrowLeft') {
                    audio.currentTime = Math.max(0, audio.currentTime - 5);
                  }
                });
                render();
                updateBar();
              </script>
            </body>
            </html>
        """.trimIndent()
        return html
    }

    // ---- ZIP of the whole library (Store method + data descriptors, CRC32 computed while streaming) ----

    private fun zipResponse(tracks: List<Song>): LanHttpResponse {
        val sources = ArrayList<ZipEntrySource>()
        val usedNames = HashSet<String>()
        tracks.forEachIndexed { index, track ->
            val path = trackFilePath(track) ?: return@forEachIndexed
            val size = lanFileSize(path) ?: return@forEachIndexed
            if (size < 0L || size > MAX_ZIP32_VALUE) return@forEachIndexed
            val baseName = downloadName(track, path)
            var name = baseName
            var suffix = index + 1
            while (!usedNames.add(name)) {
                name = "$suffix-$baseName"
                suffix++
            }
            val nameBytes = name.encodeToByteArray()
            if (nameBytes.size > 0xFFFF) return@forEachIndexed
            sources.add(ZipEntrySource(path = path, nameBytes = nameBytes, size = size))
        }
        var totalLength = ZIP_EOCD_SIZE.toLong()
        for (entry in sources) {
            totalLength += ZIP_LOCAL_HEADER_SIZE + entry.nameBytes.size + entry.size + ZIP_DATA_DESCRIPTOR_SIZE
            totalLength += ZIP_CENTRAL_HEADER_SIZE + entry.nameBytes.size
        }
        if (sources.size > 0xFFFF || totalLength > MAX_ZIP32_VALUE) {
            return lanTextResponse("The music library is too large for a .zip download.", status = 500)
        }
        return LanHttpResponse(
            status = 200,
            contentType = "application/zip",
            body = LanHttpBody.Stream(totalLength) { output -> writeZip(output, sources) },
            headers = listOf(
                "Content-Disposition" to "attachment; filename=\"nuvio-music.zip\"",
                "Cache-Control" to "no-store",
            ),
        )
    }

    private fun writeZip(output: LanHttpOutput, entries: List<ZipEntrySource>) {
        val written = ArrayList<WrittenZipEntry>(entries.size)
        var offset = 0L
        for (entry in entries) {
            val localOffset = offset
            val localHeader = localFileHeader(entry.nameBytes)
            if (!output.writeBytes(localHeader)) return
            offset += localHeader.size
            val file = fopen(entry.path, "rb") ?: return
            var crc = -1
            var remaining = entry.size
            val buffer = ByteArray(ZIP_BUFFER_BYTES)
            var ok = true
            try {
                while (remaining > 0L) {
                    val want = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = buffer.usePinned { pinned ->
                        fread(pinned.addressOf(0), 1.convert(), want.convert(), file)
                    }.toInt()
                    if (read <= 0) {
                        ok = false
                        break
                    }
                    crc = crc32Update(crc, buffer, 0, read)
                    if (!output.writeBytes(buffer, 0, read)) {
                        ok = false
                        break
                    }
                    remaining -= read
                }
            } finally {
                fclose(file)
            }
            if (!ok) return
            offset += entry.size
            val checksum = (crc xor 0xFFFFFFFF.toInt()).toLong() and 0xFFFFFFFFL
            val descriptor = dataDescriptor(checksum, entry.size)
            if (!output.writeBytes(descriptor)) return
            offset += descriptor.size
            written.add(
                WrittenZipEntry(
                    nameBytes = entry.nameBytes,
                    crc = checksum,
                    size = entry.size,
                    localOffset = localOffset,
                )
            )
        }
        val centralStart = offset
        var centralSize = 0L
        for (entry in written) {
            val directoryEntry = centralDirectoryHeader(entry)
            if (!output.writeBytes(directoryEntry)) return
            centralSize += directoryEntry.size
        }
        output.writeBytes(endOfCentralDirectory(written.size, centralStart, centralSize))
    }

    private fun localFileHeader(nameBytes: ByteArray): ByteArray = concatBytes(
        le32(ZIP_LOCAL_SIGNATURE),
        le16(ZIP_VERSION),
        le16(ZIP_FLAGS),
        le16(ZIP_METHOD_STORED),
        le16(ZIP_DOS_TIME),
        le16(ZIP_DOS_DATE),
        le32(0L),
        le32(0L),
        le32(0L),
        le16(nameBytes.size),
        le16(0),
        nameBytes,
    )

    private fun dataDescriptor(crc: Long, size: Long): ByteArray = concatBytes(
        le32(ZIP_DATA_DESCRIPTOR_SIGNATURE),
        le32(crc),
        le32(size),
        le32(size),
    )

    private fun centralDirectoryHeader(entry: WrittenZipEntry): ByteArray = concatBytes(
        le32(ZIP_CENTRAL_SIGNATURE),
        le16(ZIP_VERSION),
        le16(ZIP_VERSION),
        le16(ZIP_FLAGS),
        le16(ZIP_METHOD_STORED),
        le16(ZIP_DOS_TIME),
        le16(ZIP_DOS_DATE),
        le32(entry.crc),
        le32(entry.size),
        le32(entry.size),
        le16(entry.nameBytes.size),
        le16(0),
        le16(0),
        le16(0),
        le16(0),
        le32(0L),
        le32(entry.localOffset),
        entry.nameBytes,
    )

    private fun endOfCentralDirectory(count: Int, centralStart: Long, centralSize: Long): ByteArray =
        concatBytes(
            le32(ZIP_END_SIGNATURE),
            le16(0),
            le16(0),
            le16(count),
            le16(count),
            le32(centralSize),
            le32(centralStart),
            le16(0),
        )

    private class ZipEntrySource(
        val path: String,
        val nameBytes: ByteArray,
        val size: Long,
    )

    private class WrittenZipEntry(
        val nameBytes: ByteArray,
        val crc: Long,
        val size: Long,
        val localOffset: Long,
    )

    private companion object {
        const val TAG = "MusicShareIos"
        const val MAX_ZIP32_VALUE = 0xFFFFFFFFL
        const val ZIP_VERSION = 20
        const val ZIP_FLAGS = 0x0808 // data descriptor (bit 3) + UTF-8 names (bit 11)
        const val ZIP_METHOD_STORED = 0
        const val ZIP_DOS_TIME = 0
        const val ZIP_DOS_DATE = 0x5821 // 2024-01-01
        const val ZIP_LOCAL_SIGNATURE = 0x04034b50L
        const val ZIP_CENTRAL_SIGNATURE = 0x02014b50L
        const val ZIP_END_SIGNATURE = 0x06054b50L
        const val ZIP_DATA_DESCRIPTOR_SIGNATURE = 0x08074b50L
        const val ZIP_LOCAL_HEADER_SIZE = 30
        const val ZIP_CENTRAL_HEADER_SIZE = 46
        const val ZIP_DATA_DESCRIPTOR_SIZE = 16
        const val ZIP_EOCD_SIZE = 22
        const val ZIP_BUFFER_BYTES = 64 * 1024
    }
}

private val UNSAFE_FILENAME_CHARS = Regex("""[\\/:*?"<>|]""")
private val WHITESPACE_RUN = Regex("\\s+")

private fun mimeTypeForPath(path: String, defaultMime: String): String {
    val extension = path.substringAfterLast('.', "").lowercase()
    return when (extension) {
        "mp3" -> "audio/mpeg"
        "m4a", "mp4" -> "audio/mp4"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "aif", "aiff" -> "audio/aiff"
        "ogg", "opus" -> "audio/ogg"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "heic" -> "image/heic"
        else -> defaultMime
    }
}

private fun downloadName(track: Song, path: String): String {
    val safeTitle = track.title
        .replace(UNSAFE_FILENAME_CHARS, "_")
        .replace(WHITESPACE_RUN, " ")
        .trim()
        .ifBlank { "track" }
        .take(140)
        .trim()
        .ifBlank { "track" }
    val mime = mimeTypeForPath(path, defaultMime = "audio/mpeg")
    val extension = path.substringAfterLast('.', "")
        .takeIf { it.length in 1..5 && it.all { ch -> ch.isLetterOrDigit() } }
        ?: when {
            mime.contains("flac") -> "flac"
            mime.contains("mp4") || mime.contains("m4a") -> "m4a"
            mime.contains("ogg") -> "ogg"
            mime.contains("wav") -> "wav"
            else -> "mp3"
        }
    return "$safeTitle.$extension"
}

private fun escapeHtml(value: String): String = value
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&#39;")

private val crc32Table: IntArray = IntArray(256) { index ->
    var value = index
    repeat(8) {
        value = if ((value and 1) != 0) (value ushr 1) xor 0xEDB88320.toInt() else value ushr 1
    }
    value
}

private fun crc32Update(crc: Int, data: ByteArray, offset: Int, length: Int): Int {
    var value = crc
    val end = offset + length
    var index = offset
    while (index < end) {
        value = crc32Table[(value xor data[index].toInt()) and 0xFF] xor (value ushr 8)
        index++
    }
    return value
}

private fun le16(value: Int): ByteArray = byteArrayOf(
    (value and 0xFF).toByte(),
    ((value shr 8) and 0xFF).toByte(),
)

private fun le32(value: Long): ByteArray = byteArrayOf(
    (value and 0xFFL).toByte(),
    ((value shr 8) and 0xFFL).toByte(),
    ((value shr 16) and 0xFFL).toByte(),
    ((value shr 24) and 0xFFL).toByte(),
)

private fun concatBytes(vararg parts: ByteArray): ByteArray {
    var total = 0
    for (part in parts) total += part.size
    val result = ByteArray(total)
    var offset = 0
    for (part in parts) {
        part.copyInto(result, offset)
        offset += part.size
    }
    return result
}
