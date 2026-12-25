"""Generate three local IPTV sources and optionally serve them on a test network."""
import argparse
from datetime import datetime, timedelta, timezone
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import shutil
from urllib.parse import urlsplit
from xml.sax.saxutils import escape, quoteattr


def generate(output, base_url, counts, groups, visible_groups, listings, start, media):
    output.mkdir(parents=True, exist_ok=True)
    if media:
        shutil.copyfile(media, output / "sample.ts")
    stamp = lambda value: value.strftime("%Y%m%d%H%M%S +0000")
    slots = [
        (stamp(start + timedelta(hours=index)), stamp(start + timedelta(hours=index + 1)))
        for index in range(listings)
    ]
    for source, count in enumerate(counts, 1):
        playlist = output / f"provider-{source}.m3u"
        guide = output / f"provider-{source}.xml"
        with playlist.open("w", encoding="utf-8", newline="\n") as m3u, guide.open(
            "w", encoding="utf-8", newline="\n"
        ) as xml:
            m3u.write(f'#EXTM3U x-tvg-url="{base_url}/{guide.name}"\n')
            xml.write('<?xml version="1.0" encoding="UTF-8"?>\n<tv>\n')
            for number in range(count):
                channel_id = f"fixture-{source}-{number + 1:06d}"
                index = number % groups
                group = f"Fixture {source} {'Keep' if index < visible_groups else 'Hide'} {index + 1:02d}"
                playable = number < 2 and bool(media)
                name = f"Fixture {source} {'Playable' if playable else 'Channel'} {number + 1:06d}"
                path = f"sample.ts?channel={channel_id}" if playable else f"unused/{channel_id}/place-holder-stream.ts"
                m3u.write(f'#EXTINF:-1 tvg-id="{channel_id}" tvg-name="{name}" group-title="{group}",{name}\n')
                m3u.write(f"{base_url}/{path}\n")
                xml.write(f"<channel id={quoteattr(channel_id)}><display-name>{escape(name)}</display-name></channel>\n")
            for number in range(count):
                channel_id = f"fixture-{source}-{number + 1:06d}"
                for index, (begin, end) in enumerate(slots, 1):
                    xml.write(
                        f'<programme start="{begin}" stop="{end}" channel="{channel_id}">'
                        f"<title>Fixture programme {index}</title></programme>\n"
                    )
            xml.write("</tv>\n")
        print(f"{base_url}/{playlist.name} — {count:,} channels | {base_url}/{guide.name}", flush=True)
    print(f"Total: {sum(counts):,} channels and {sum(counts) * listings:,} listings.", flush=True)
    print(f"Guide starts at {start.isoformat()} and spans {listings} hours.", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--base-url", default="http://127.0.0.1:18765",
                        help="HTTP address the TV uses to reach these files")
    parser.add_argument("--counts", nargs=3, type=int, default=(65761, 65760, 65760))
    parser.add_argument("--groups", type=int, default=40)
    parser.add_argument("--visible-groups", type=int, default=8)
    parser.add_argument("--listings", type=int, default=4)
    parser.add_argument("--start", help="UTC ISO timestamp. Default is one hour before the current UTC hour.")
    parser.add_argument("--media", type=Path, help="Local MPEG-TS clip to serve for the first two channels in each source")
    parser.add_argument("--serve", action="store_true")
    parser.add_argument("--bind", default="127.0.0.1", help="Bind address. Pass the PC's LAN IP for a physical TV.")
    parser.add_argument("--port", type=int, default=18765)
    args = parser.parse_args()
    url = urlsplit(args.base_url)
    if url.scheme != "http" or not url.hostname or url.username or url.path.rstrip("/") or url.query or url.fragment:
        parser.error("--base-url must be an HTTP origin such as http://192.168.1.10:18765")
    if min(args.counts) < 1 or args.groups < 1 or not 1 <= args.visible_groups <= args.groups or args.listings < 1:
        parser.error("Counts and listings must be positive, with one or more visible groups.")
    if args.media and not args.media.is_file():
        parser.error("--media must point to a local file")
    start = (
        datetime.fromisoformat(args.start.replace("Z", "+00:00"))
        if args.start
        else datetime.now(timezone.utc).replace(minute=0, second=0, microsecond=0) - timedelta(hours=1)
    )
    if start.tzinfo is None:
        parser.error("--start must include a time zone")
    generate(args.output, args.base_url.rstrip("/"), args.counts, args.groups,
             args.visible_groups, args.listings, start.astimezone(timezone.utc), args.media)
    if args.serve:
        handler = partial(SimpleHTTPRequestHandler, directory=str(args.output.resolve()))
        with ThreadingHTTPServer((args.bind, args.port), handler) as server:
            print(f"Serving fixture files on {args.bind}:{args.port}. Ctrl+C stops the server.", flush=True)
            try:
                server.serve_forever()
            except KeyboardInterrupt:
                pass


if __name__ == "__main__":
    main()
