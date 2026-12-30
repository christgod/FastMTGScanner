#!/usr/bin/env python3
"""Builds the offline recognition index shipped with the app.

Usage: python3 tools/build_index.py            (downloads Scryfall "all cards", ~220 MB)
       python3 tools/build_index.py FILE.jsonl.gz

Output: app/src/main/assets/cards.bin, a gzipped UTF-8 text file with sections:
  N <english export name>              line order defines the card id
  P <card id> <lang,lang> <name as printed on the card> [w]
     w: also occurs as a line of its own in rules or flavour text ("Lifelink", "Nissa Revane")
  T <lang,lang> <first word of a type line>
  R <set> <collector number> <card id> Russian prints (Cyrillic can't be read by ML Kit)
Fields are tab separated.
"""
import collections, gzip, json, os, re, sys, tempfile, urllib.request

LANGS = ["en", "de", "fr", "it", "es", "pt", "ja", "zhs", "zht", "ko", "ru"]
SKIP_LAYOUTS = {"token", "double_faced_token", "art_series", "emblem", "front_card",
                "vanguard", "planar", "scheme"}
BASICS = {"Plains", "Island", "Swamp", "Mountain", "Forest", "Wastes"}
SKIP_SETS = {"token", "minigame"}
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/src/main/assets/cards.bin")
UA = {"User-Agent": "CardScannerIndexBuilder/1.0", "Accept": "application/json"}


def download():
    req = urllib.request.Request("https://api.scryfall.com/bulk-data", headers=UA)
    items = json.load(urllib.request.urlopen(req))["data"]
    url = next(i["jsonl_download_uri"] for i in items if i["type"] == "all_cards")
    path = os.path.join(tempfile.mkdtemp(), "all.jsonl.gz")
    print("downloading", url)
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA)) as r, open(path, "wb") as f:
        while chunk := r.read(1 << 20):
            f.write(chunk)
    return path


def fold(s):
    return "".join(ch for ch in s.lower() if ch.isalnum())


def clean(s, join=True):
    # Drop furigana / reminder parentheses and whitespace noise.
    s = re.sub(r"[（(][^）)]*[）)]", "", s)
    return re.sub(r"[^\S\n]+" if not join else r"\s+", " ", s).strip()


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else download()
    ids, printed = {}, collections.defaultdict(collections.Counter)
    types = collections.defaultdict(collections.Counter)
    russian, phrases = {}, collections.defaultdict(set)
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            line = line.strip().rstrip(",")
            if len(line) < 5:
                continue
            c = json.loads(line)
            lang = c["lang"]
            if (c["layout"] in SKIP_LAYOUTS or c.get("set_type") in SKIP_SETS
                    or c.get("digital") or lang not in LANGS):
                continue
            faces = c.get("card_faces") or [c]
            name = c["name"] if c["layout"] == "split" else faces[0]["name"]
            cid = ids.setdefault(name, len(ids))
            for face in faces:
                shown = {face["name"]} if lang == "en" else set()
                for key in ("printed_name", "flavor_name"):
                    if face.get(key):
                        # Split cards sometimes list both halves on each face.
                        shown.update(face[key].split(" // "))
                for s in shown:
                    s = clean(s)
                    if s:
                        printed[(cid, s)][lang] += 1
                rules = face.get("oracle_text") if lang == "en" else face.get("printed_text")
                for part in re.split(r"[\n,;，、。]+", clean(rules or "", False)):
                    phrases[fold(part)].add(cid)
                if flavor := face.get("flavor_text"):
                    phrases[fold(re.split(r"[—―–~～\n-]+", clean(flavor, False))[-1].split(",")[0])].add(cid)
                    phrases[fold(re.split(r"[—―–~～\n-]+", clean(flavor, False))[-1])].add(cid)
                tl = face.get("type_line") if lang == "en" else face.get("printed_type_line")
                if tl:
                    word = re.split(r"[\s,:;～~—–\-／/・（(]+", tl.strip())[0]
                    if word:
                        types[word][lang] += 1
            if lang == "ru":
                russian[(c["set"], c["collector_number"])] = cid

    # The same printed word may name several cards: most frequent first.
    rows = sorted(printed.items(), key=lambda kv: -sum(kv[1].values()))
    def in_text(cid, s):
        # Seen on several other cards. Basic lands are too common in piles to be strict about.
        key = fold(s)
        return names[cid] not in BASICS and key in phrases and len(phrases[key] - {cid}) >= 3

    names = list(ids)
    with gzip.GzipFile(OUT, "wb", 9, mtime=0) as g:
        def w(*a):
            g.write(("\t".join(map(str, a)) + "\n").encode())
        for name in ids:
            w("N", name)
        for (cid, s), langs in rows:
            w("P", cid, ",".join(l for l, _ in langs.most_common()), s, *(["w"] if in_text(cid, s) else []))
        for word, langs in types.items():
            keep = [l for l, n in langs.most_common() if n >= 40]
            if keep:
                w("T", ",".join(keep), word)
        # Type lines of the 1990s; Scryfall lists the modern wording for English cards.
        for word in ("Summon", "Interrupt", "Enchant"):
            w("T", "en", word)
        for (st, num), cid in russian.items():
            w("R", st, num, cid)
    print(f"{len(ids)} cards, {len(rows)} printed names, {len(russian)} russian prints, "
          f"{os.path.getsize(OUT) / 1e6:.1f} MB")


if __name__ == "__main__":
    main()
