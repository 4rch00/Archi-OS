"""Writes CHANGELOG.md from notes.md: the newest version open, all others folded."""
import re
from pathlib import Path

here = Path(__file__).parent
parts = re.split(r"(?m)^## ", (here / "notes.md").read_text(encoding="utf-8"))[1:]
out = ["# Changelog", "", "What came with every version. Click a version to unfold it.", ""]
for number, part in enumerate(parts):
    title, _, body = part.partition("\n")
    out += [f"<details{' open' if number == 0 else ''}>", f"<summary><b>{title.strip()}</b></summary>", "", body.strip(), "", "</details>", ""]
(here.parent.parent / "CHANGELOG.md").write_text("\n".join(out), encoding="utf-8")
