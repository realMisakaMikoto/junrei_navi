"""Pack names once for mobile search. Keep normalization aligned with SearchText.kt and placeKey."""
import gzip
from pathlib import Path
import re
import struct
import unicodedata as ud

FORMS = Path(__file__).resolve().parents[1] / "app/src/main/java/cn/anitabi/navigator/ui/discovery/SearchCharacters.kt"
GROUPS = FORMS.read_text(encoding="utf-8").split('"""')[1].split()
SHARED = {c: group[0] for group in GROUPS for c in group}
SHARED.update(dict.fromkeys("駅驛驿", "站"))
LINKS = dict(zip("のノ之がガケヶヵつツっッ", "のののががけけかつつつつ"))


def han(c):
    return "一" <= c <= "\u9fff" or "\u3400" <= c <= "\u4dbf" or "\uf900" <= c <= "\ufaff" or ord(c) >= 0x20000


def folded(value):
    text = ud.normalize("NFKC", re.sub("[\u0300-\u036f]", "", ud.normalize("NFKD", value))).replace("﨑", "崎")
    out, link = [], ""
    for c in text:
        if c in LINKS:
            if link:
                out.append(link)
            link = LINKS[c]
            if out and not han(out[-1]):
                out.append(link)
                link = ""
        elif c == "々":
            if link:
                out.append(link)
                link = ""
            if out and han(out[-1]):
                out.append(out[-1])
        elif c.isalpha() or c.isdecimal() or ud.category(c) == "Nl":
            if link and not han(c):
                out.append(link)
            link = ""
            out.append(SHARED.get(c, chr(ord(c) - 0x60) if "ァ" <= c <= "ヶ" else c.lower()[0]))
    return "".join(out) or link


def pack(rows, output):
    """Fixed-size coordinates followed by source ID, name, and searchable names (aliases included)."""
    body = bytearray()
    for lat, lon, key, kind, name, operator, *other in sorted(rows, key=lambda r: (int(r[0]), int(r[1]), r[2])):
        names = [name, *other]
        terms = dict.fromkeys(filter(None, (folded(value) for value in names)))
        source, label = key.encode("ascii"), (name + ("\n" + operator if operator else "")).encode("utf-8")
        search = "\n".join(terms).encode("utf-8")
        body += struct.pack(">iiBBHH", int(lat), int(lon), kind == "S", len(source), len(label), len(search))
        body += source + label + search
    header = struct.pack(">4sII", b"JPD1", len(rows), len(body))
    output.joinpath("destinations.bin").write_bytes(gzip.compress(header + body, mtime=0))
