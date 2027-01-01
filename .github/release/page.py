"""The text of a release page: only what is new in that version, the downloads, and older versions folded.

page.py VERSION [LABEL]      prints the page
page.py --readme VERSION LABEL   points the download buttons of the README at that version
"""
import re
import sys
from pathlib import Path

here = Path(__file__).parent
root = here.parent.parent
REPO = "https://github.com/4rch00/Archi-OS"
RAW = "https://raw.githubusercontent.com/4rch00/Archi-OS/my-nuvio/docs/brand"
# The apps show only what stands above this line.
CUT = "<!-- page -->"


def files(label):
    part = f"{label}-" if label else ""
    return {
        "windows": f"Archi-OS-Windows-{part}x64.msi",
        "tv": f"Archi-OS-TV-{part}universal.apk",
        "phone": f"Archi-OS-Mobile-{part}arm64-v8a.apk",
    }


def sections(name="notes.md"):
    parts = re.split(r"(?m)^## ", (here / name).read_text(encoding="utf-8"))[1:]
    return [(p.partition("\n")[0].strip(), p.partition("\n")[2].strip()) for p in parts]


def page(version, label=""):
    all_ = sections()
    index = next(i for i, (title, _) in enumerate(all_) if title.split()[0] == version)
    link = lambda name: f"{REPO}/releases/download/{version}/{name}"
    f = files(label)
    out = [all_[index][1], "", CUT, "", "---", "", '<div align="center">', ""]
    for key, picture, text in (
        ("windows", "get-windows", "Windows"), ("tv", "get-tv", "Android TV, Google TV, Fire TV"), ("phone", "get-phone", "Android phone"),
    ):
        out.append(f'<a href="{link(f[key])}"><img src="{RAW}/{picture}.svg" width="250" alt="Download for {text}"></a>')
    out += ["", "The apps find new versions by themselves.", "", "</div>", ""]
    older = all_[index + 1:index + 6]
    if older:
        out += ["<details>", "<summary><b>Earlier versions</b></summary>", "<br>", ""]
        out += [f"- [{title}]({REPO}/releases/tag/{title.split()[0]})" for title, _ in older]
        out += [f"- [All versions]({REPO}/blob/my-nuvio/CHANGELOG.md)", "", "</details>", ""]
    # The same in German, for the apps only: on the web nobody sees it.
    german = next((text for title, text in sections("notes.de.md") if title.split()[0] == version), "")
    if not german:
        raise SystemExit(f"notes.de.md says nothing about {version}")
    out += ["<!-- de", german, "-->", ""]
    return "\n".join(out)


if __name__ == "__main__":
    if sys.argv[1] == "--readme":
        readme = root / "README.md"
        text = readme.read_text(encoding="utf-8")
        for name in files(sys.argv[3]).values():
            start = re.match(r"Archi-OS-\w+-", name)[0]
            text = re.sub(r"\.\./\.\./releases/(?:latest/download|download/[^/\"]+)/" + start + r"[^\"]+", f"../../releases/download/{sys.argv[2]}/{name}", text)
        readme.write_text(text, encoding="utf-8")
    else:
        print(page(*sys.argv[1:3]))
