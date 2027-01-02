"""Plays small clips with the video engine that ships with the Windows app: from disk, over HTTP with a
sign-in header, after a redirect, with a jump, and as a live list. Run on Windows after changing the engine."""
import ctypes, http.server, os, pathlib, sys, threading, time

DLL, CLIPS = pathlib.Path(sys.argv[1]).resolve(), pathlib.Path(sys.argv[2]).resolve()
asked = []


class Server(http.server.SimpleHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def __init__(self, *args):
        super().__init__(*args, directory=str(CLIPS))

    def log_message(self, *args):
        pass

    def do_GET(self):
        asked.append((self.path, self.headers.get("X-Sign-In"), self.headers.get("User-Agent"), self.headers.get("Range")))
        if self.path.startswith("/moved/"):
            self.send_response(302)
            self.send_header("Location", "/" + self.path[7:])
            self.send_header("Content-Length", "0")
            return self.end_headers()
        if self.headers.get("X-Sign-In") != "a,b":
            self.send_response(401)
            self.send_header("Content-Length", "0")
            return self.end_headers()
        data = (CLIPS / self.path.strip("/")).read_bytes()
        start, end, wanted = 0, len(data) - 1, self.headers.get("Range")
        if wanted:
            a, b = wanted.split("=")[1].split("-")
            start, end = int(a), min(int(b), end) if b else end
        self.send_response(206 if wanted else 200)
        if wanted:
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(data)}")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Type", "application/vnd.apple.mpegurl" if self.path.endswith("m3u8") else "application/octet-stream")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        try:
            self.wfile.write(data[start:end + 1])
        except OSError:
            pass


server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Server)
threading.Thread(target=server.serve_forever, daemon=True).start()
web = f"http://127.0.0.1:{server.server_port}"

if os.name == "nt":
    ctypes.WinDLL(str(DLL.with_name("vulkan-1.dll")), winmode=0)
mpv = ctypes.WinDLL(str(DLL), winmode=0) if os.name == "nt" else ctypes.CDLL(str(DLL))
mpv.mpv_create.restype = ctypes.c_void_p
mpv.mpv_get_property_string.restype = ctypes.c_void_p
for f in ("mpv_initialize", "mpv_terminate_destroy", "mpv_command", "mpv_set_option_string", "mpv_get_property_string"):
    getattr(mpv, f).argtypes = [ctypes.c_void_p] + {"mpv_command": [ctypes.POINTER(ctypes.c_char_p)], "mpv_set_option_string": [ctypes.c_char_p] * 2, "mpv_get_property_string": [ctypes.c_char_p]}.get(f, [])

# What the app sets, see startMpv in player_bridge.cpp; without a window and a loudspeaker.
OPTIONS = {
    "config": "no", "osc": "no", "input-default-bindings": "yes", "input-vo-keyboard": "no", "keep-open": "yes", "volume-max": "200",
    "vo": "null", "ao": "null", "gpu-api": "auto", "hwdec": "auto", "hwdec-codecs": "all", "target-colorspace-hint": "yes",
    "vd-lavc-software-fallback": "yes", "vd-lavc-threads": "0", "tone-mapping": "bt.2390", "dither-depth": "auto", "deband": "yes",
    "scale": "spline36", "cscale": "spline36", "demuxer-max-bytes": "150MiB", "demuxer-max-back-bytes": "50MiB", "demuxer-seekable-cache": "yes",
    "stream-lavf-o": "reconnect=1,reconnect_on_network_error=1,reconnect_on_http_error=%23%408,429,500,502,503,504,reconnect_delay_max=15",
    "http-header-fields": "X-Sign-In: a\\,b,User-Agent: Check/1",
}


def play(name, address, start=0.0, more=None):
    player = mpv.mpv_create()
    for key, value in {**OPTIONS, **(more or {})}.items():
        code = mpv.mpv_set_option_string(player, key.encode(), value.encode())
        assert code >= 0, f"option {key}: {code}"
    assert mpv.mpv_initialize(player) >= 0

    def get(key):
        found = mpv.mpv_get_property_string(player, key.encode())
        return ctypes.string_at(found).decode() if found else ""

    words = ["loadfile", address] + (["replace", "-1", f"start={start:.3f}"] if start else [])
    command = (ctypes.c_char_p * (len(words) + 1))(*[w.encode() for w in words], None)
    assert mpv.mpv_command(player, command) >= 0
    begin, at = time.time(), -1.0
    while time.time() - begin < 30:
        at = float(get("time-pos") or -1)
        if at > start + 1.5 and get("video-params/w") and get("audio-params/samplerate"):
            break
        time.sleep(0.1)
    print(f"{name}: {get('mpv-version')}, {get('ffmpeg-version')}, {get('video-codec')}, {get('video-params/w')}x{get('video-params/h')}, {get('audio-codec')}, at {at:.1f} s after {time.time() - begin:.1f} s", flush=True)
    ok = at > start + 1.5
    mpv.mpv_terminate_destroy(player)
    return ok


bad = [name for name, ok in {
    "disk": play("disk", str(CLIPS / "h264.mp4")),
    "web": play("web", f"{web}/h264.mp4"),
    "moved": play("moved", f"{web}/moved/hevc.mkv"),
    "start in the middle": play("start in the middle", f"{web}/hevc.mkv", 12.0),
    "live list": play("live list", f"{web}/list.m3u8"),
    "channel": play("channel", f"{web}/live.ts"),
}.items() if not ok]
print("User agents:", {a[2] for a in asked}, "- ranges asked for:", sum(1 for a in asked if a[3]))
if any(a[2] != "Check/1" for a in asked):
    bad.append("user agent")
sys.exit("Does not play: " + ", ".join(bad) if bad else None)
