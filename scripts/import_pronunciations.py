#!/usr/bin/env python3
"""Refresh the catalog and small offline starter set from Wikimedia. Python 3.9+, no API key.

Example: python3 scripts/import_pronunciations.py --cache /tmp/wordfolio-pronunciations
The UTF-8 index records language, word, original Commons filename, author, license and
license URL. Bundled clips are unmodified originals checked against the Commons file revision.
"""
import argparse
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
import hashlib
import html
import json
from pathlib import Path
import re
import time
import unicodedata
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urlsplit
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]
LEXICON = ROOT / "app/src/main/lexicon"
OUTPUT = ROOT / "app/src/main/assets/pronunciation"
USER_AGENT = "Wordfolio-Pronunciation-Indexer/1.0 (https://github.com/ForXd/word-mem)"
# Dialect-specific Commons categories (including the corresponding Lingua Libre language items).
CATEGORIES = {
    "us": ("en-US", "U.S. English pronunciation"),
    "uk": ("en-GB", "British English pronunciation"),
    "usll": ("en-US", "Lingua Libre pronunciation-other (Q7976)"),
    "ukll": ("en-GB", "Lingua Libre pronunciation-other (Q7979)"),
    "fr": ("fr-FR", "Paris French pronunciation"),
    "jall": ("ja-JP", "Lingua Libre pronunciation-jpn"),
    "esll": ("es", "Lingua Libre pronunciation-spa"),
}
PREFIX = {"en-US": "En-us-", "en-GB": "En-uk-", "fr-FR": "Fr-"}
# A word-only button cannot disambiguate stress or a different reading of these heteronyms.
HETERONYMS = set("""abstract advocate alternate appropriate attribute august bass bow buffet close combat compact compound compress conduct conflict console construct contest contract contrast converse convert convict coordinate decrease deliberate desert digest discard discount discourse dispute duplicate elaborate entrance escort estimate excuse export extract frequent graduate house impact import incense incline increase insert insult intimate invalid lead live minute moderate object perfect permit polish present produce progress project protest read rebel recall record recount recount recover refuse reject relay remake research reserve resign resume retail row separate sewer sow subject suspect survey tear transfer transport upset use wind wound""".split())
FORMATS = {".ogg", ".oga", ".wav", ".mp3"}
# Prioritize the first exam cards, representative matched pairs, and early words per book.
ENGLISH_STARTERS = ("retain", "adapt", "convey", "brief", "obtain", "assess", "promote", "acquire",
                    "evidence", "target", "reliable", "tenant", "district", "in", "on", "say",
                    "go", "can", "water", "schedule", "rural", "rounds", "discharge", "prognosis")
BUNDLED_WORDS = {
    "en-US": ENGLISH_STARTERS,
    "en-GB": ENGLISH_STARTERS,
    "fr-FR": ("itinéraire", "correspondance", "aller-retour", "retard", "accès"),
    "es-ES": ("itinerario", "transbordo", "andén", "alojamiento", "acceso"),
    "es": ("itinerario", "transbordo", "andén", "alojamiento", "acceso"),
    "ja-JP": ("経路", "乗り換え", "往復", "引っ越し"),
}


def fetch(url):
    req = Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(4):
        try:
            with urlopen(req, timeout=35) as result:
                return result.read()
        except HTTPError as e:
            if e.code not in (429, 502, 503, 504) or attempt == 3:
                raise
            time.sleep(int(e.headers.get("Retry-After", 3 + 3 * attempt)))
        except (URLError, TimeoutError):
            if attempt == 3:
                raise
            time.sleep(2 + 2 * attempt)


def query(cache, key, **params):
    path = cache / (key + ".json")
    if path.is_file():
        return json.loads(path.read_text(encoding="utf-8"))
    url = "https://commons.wikimedia.org/w/api.php?" + urlencode(dict(
        action="query", format="json", formatversion=2, **params))
    result = json.loads(fetch(url))
    if "error" in result:
        raise ValueError(result["error"])
    path.write_text(json.dumps(result, ensure_ascii=False), encoding="utf-8")
    return result


def vocabulary():
    words = json.loads((LEXICON / "words.json").read_text(encoding="utf-8"))
    english = {row[0] for row in words}
    english.update(row["word"] for row in json.loads((LEXICON / "specialist.json").read_text(encoding="utf-8")))
    result = {"en-US": english - HETERONYMS, "en-GB": english - HETERONYMS}
    for row in json.loads((LEXICON / "languages.json").read_text(encoding="utf-8")):
        result.setdefault(row["lang"], set()).add(row["word"])
    result["es"] = result["es-ES"]
    return result


def collect(cache, category, words):
    tag, name = CATEGORIES[category]
    cont = {}
    found = []
    for page in range(1000):
        result = query(cache, f"members-{category}-{page}", list="categorymembers",
                       cmtitle="Category:" + name, cmlimit=500, cmnamespace=6, cmtype="file",
                       cmprop="title", **cont)
        for member in result["query"]["categorymembers"]:
            file = member["title"].removeprefix("File:")
            stem, extension = file.rsplit(".", 1) if "." in file else (file, "")
            if "." + extension.lower() not in FORMATS or any(c in file for c in "/#?\t\r\n"):
                continue
            prefix = PREFIX.get(tag)
            if prefix and stem.startswith(prefix):
                term = stem[len(prefix):]
            else:
                # Lingua Libre filenames carry the language, speaker and exact recorded text.
                match = re.fullmatch(r"LL-Q\d+(?: \([a-z]+\))?-[^-]+-(.+)", stem)
                if not match:
                    continue
                term = match[1]
            term = unicodedata.normalize("NFC", term)
            if term in words[tag]:
                found.append((tag, term, file))
        if "continue" not in result:
            return found
        cont = result["continue"]
    raise ValueError("Unexpected category size: " + name)


def exact_dictionary_file(tag, word, file):
    stem = file.rsplit(".", 1)[0]
    if stem.startswith("LL-"):
        match = re.fullmatch(r"LL-Q\d+(?: \([a-z]+\))?-[^-]+-(.+)", stem)
        term = match[1] if match else ""
    else:
        prefixes = {"en-US": ("En-us-",), "en-GB": ("En-uk-", "En-gb-"),
                    "fr-FR": ("Fr-Paris--", "Fr-"), "fr": ("Fr-",), "es-ES": ("Es-es-", "Es-"), "ja-JP": ("Ja-",)}
        term = next((stem[len(p):] for p in prefixes[tag] if stem.startswith(p)), "")
    # Here the exact Wiktionary headword supplies the context for a capitalized filename.
    return term == word or (word.islower() and term == word.capitalize())


def dictionary_candidates(cache, target, words):
    """Read pronunciation templates only from the matching language section and headword."""
    section = {"en": "English", "es": "Spanish", "fr": "French", "ja": "Japanese"}[target]
    tags = {"en": {"UK": "en-GB", "RP": "en-GB", "SSB": "en-GB", "US": "en-US", "GA": "en-US"},
            "fr": {"France": "fr-FR", "Paris": "fr-FR"}, "es": {"Spain": "es-ES"},
            "ja": {"Japan": "ja-JP"}}[target]
    key = hashlib.sha256("|".join(words).encode()).hexdigest()
    schema = "fr-regional" if target == "fr" else target
    index = cache / f"dictionary-{schema}-{key}.json"
    if index.exists():
        return [tuple(item) for item in json.loads(index.read_text(encoding="utf-8")) if exact_dictionary_file(*item)]
    url = "https://en.wiktionary.org/w/api.php?" + urlencode(dict(
        action="query", format="json", formatversion=2, prop="revisions", rvslots="main",
        rvprop="content", titles="|".join(words)))
    response = json.loads(fetch(url))
    result = []
    for page in response["query"]["pages"]:
        word = page["title"]
        if word not in words or not page.get("revisions"):
            continue
        text = page["revisions"][0]["slots"]["main"].get("content", "")
        parts = re.split(r"^==([^=\n]+)==\s*$", text, flags=re.M)
        if section not in parts[1::2]:
            continue
        text = parts[parts.index(section) + 1]
        clips = []
        for template in re.findall(r"\{\{audio\|" + target + r"\|([^{}]+)\}\}", text, re.I):
            fields = template.split("|")
            accents = [field[2:] for field in fields[1:] if field.startswith("a=")]
            for accent in accents:
                if accent in tags:
                    clips.append((tags[accent], fields[0]))
                elif target == "fr" and re.fullmatch(r"<<France>> \(<<[^<>]+>>\)", accent):
                    clips.append(("fr-FR", fields[0]))
            if target == "fr" and not accents:
                clips.append(("fr", fields[0]))
        if target == "es":
            clips.extend(("es-ES", name) for name in re.findall(r"<audio:([^<>|]+)<a:Spain>>", text))
        for tag, file in clips:
            file = file.strip().replace("_", " ")
            file = file[:1].upper() + file[1:]  # MediaWiki File titles use first-letter capitalization.
            stem, ext = file.rsplit(".", 1) if "." in file else (file, "")
            if "." + ext.lower() not in FORMATS or any(ch in file for ch in "/#?\t\r\n"):
                continue
            # Avoid files which add an article, a second reading, or another word to the clip.
            if not exact_dictionary_file(tag, word, file):
                continue
            result.append((tag, word, file))
    index.write_text(json.dumps(result, ensure_ascii=False), encoding="utf-8")
    return result


def plain_text(value):
    return " ".join(html.unescape(re.sub("<[^>]+>", " ", value)).split())


def file_metadata(cache, files):
    fingerprint = hashlib.sha256("\n".join(files).encode()).hexdigest()
    data = query(cache, "info-" + fingerprint, prop="imageinfo", titles="|".join("File:" + f for f in files),
                 iiprop="size|mime|extmetadata", iiextmetadatalanguage="en",
                 iiextmetadatafilter="Artist|Attribution|LicenseShortName|LicenseUrl|ImageDescription|Restrictions")
    return data["query"]["pages"]


def licensed_files(pages):
    result = {}
    for page in pages:
        if not page.get("imageinfo"):
            continue
        info = page["imageinfo"][0]
        if info["size"] > 1024 * 1024 or info["mime"] not in ("application/ogg", "audio/ogg", "audio/x-wav", "audio/wav", "audio/mpeg"):
            continue
        meta = {k: plain_text(v["value"]) for k, v in info["extmetadata"].items()}
        artist = meta.get("Attribution") or meta.get("Artist", "")
        license_name = meta.get("LicenseShortName", "")
        url = meta.get("LicenseUrl", "").replace("http://", "https://")
        if not url and license_name == "CC0":
            url = "https://creativecommons.org/publicdomain/zero/1.0/"
        if (not artist or artist.lower() in ("unknown", "anonymous", "see file history")
                or re.search(r"no machine-readable author|assumed \(based on copyright claims\)|unknown author", artist, re.I)
                or meta.get("Restrictions") or not re.fullmatch(r"CC (?:BY|BY-SA) [\d.]+(?: [\w-]+)?|CC0", license_name, re.I)
                or urlsplit(url).hostname != "creativecommons.org"
                or not re.match(r"https://creativecommons\.org/(?:licenses/(?:by|by-sa)/|publicdomain/zero/)", url)):
            continue
        # Exclude generated readings, even when present under a regional pronunciation category.
        description = meta.get("ImageDescription", "") + " " + artist
        if re.search(r"synthe[st]|text[- ]to[- ]speech|artificial intelligence|computer.generated|espeak|marytts|unknown author", description, re.I):
            continue
        result[page["title"].removeprefix("File:")] = (artist, license_name, url)
    return result


def download_bundled(rows, cache):
    folder = OUTPUT / "audio"
    folder.mkdir(parents=True, exist_ok=True)
    starters = {(tag, word) for tag, words in BUNDLED_WORDS.items() for word in words}
    selected = sorted({file for tag, word, file, *_ in rows if (tag, word) in starters})
    checksums = {}
    for i in range(0, len(selected), 50):
        batch = selected[i:i+50]
        key = hashlib.sha256("|".join(batch).encode()).hexdigest()
        data = query(cache, "bundled-" + key, prop="imageinfo",
                     titles="|".join("File:" + f for f in batch), iiprop="sha1|size")
        checksums.update({p["title"][5:]: p["imageinfo"][0] for p in data["query"]["pages"]})
    def download(title):
        file = title.replace(" ", "_")
        path = folder / file
        expected = checksums[title]
        if path.is_file() and hashlib.sha1(path.read_bytes()).hexdigest() == expected["sha1"]:
            return
        md5 = hashlib.md5(file.encode("utf-8")).hexdigest()
        url = f"https://upload.wikimedia.org/wikipedia/commons/{md5[0]}/{md5[:2]}/{quote(file, safe='')}"
        raw = fetch(url)
        if len(raw) != expected["size"] or hashlib.sha1(raw).hexdigest() != expected["sha1"]:
            raise ValueError("Audio differs from Commons file revision: " + title)
        if not (raw.startswith((b"OggS", b"RIFF", b"ID3")) or raw[:2] == b"\xff\xfb"):
            raise ValueError("Unexpected audio data: " + file)
        path.write_bytes(raw)
    with ThreadPoolExecutor(max_workers=3) as pool:
        list(pool.map(download, selected))
    filenames = {title.replace(" ", "_") for title in selected}
    for path in folder.iterdir():
        if path.is_file() and path.name not in filenames:
            path.unlink()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, required=True, help="Use an empty directory for a fresh snapshot")
    args = parser.parse_args()
    args.cache.mkdir(parents=True, exist_ok=True)
    words = vocabulary()
    with ThreadPoolExecutor(max_workers=3) as pool:
        candidates = sorted(set(item for group in pool.map(lambda c: collect(args.cache, c, words), CATEGORIES) for item in group))
        # The dictionary may label a recording's accent even when the Commons file is
        # absent from a regional category. Keep the exact language section and word.
        dictionary_words = {"en": words["en-US"], "es": words["es-ES"],
                            "fr": words["fr-FR"], "ja": words["ja-JP"]}
        batches = [(lang, sorted(items)[i:i+40]) for lang, items in dictionary_words.items()
                   for i in range(0, len(items), 40)]
        for group in pool.map(lambda batch: dictionary_candidates(args.cache, *batch), batches):
            candidates.extend(group)
        files = sorted({file for _, _, file in candidates})
        print("Matched candidate filenames:", len(files), flush=True)
        # Reuse per-file metadata even if updated vocabulary moves a title into a different batch.
        seen = set()
        metadata = {}
        for path in args.cache.glob("info-*.json"):
            pages = json.loads(path.read_text(encoding="utf-8"))["query"]["pages"]
            seen.update(page["title"].removeprefix("File:") for page in pages)
            metadata.update(licensed_files(pages))
        needed = [f for f in files if f not in seen]
        for group in pool.map(lambda batch: file_metadata(args.cache, batch), (needed[i:i+50] for i in range(0, len(needed), 50))):
            metadata.update(licensed_files(group))
    # Prefer the short, exact-match regional dictionary recording before a Lingua Libre alternative.
    choices = defaultdict(list)
    for tag, term, file in candidates:
        if file in metadata:
            choices[tag, term].append(file)
    rows = []
    for (tag, term), files in sorted(choices.items()):
        if tag == "fr" and ("fr-FR", term) in choices:
            continue
        file = min(files, key=lambda f: (f.startswith("LL-"), len(f), f))
        rows.append((tag, term, file, *metadata[file]))
    OUTPUT.mkdir(parents=True, exist_ok=True)
    download_bundled(rows, args.cache)
    (OUTPUT / "recordings.tsv").write_text("".join("\t".join(row) + "\n" for row in rows), encoding="utf-8")
    print("Indexed recordings:", dict(Counter(row[0] for row in rows)))


if __name__ == "__main__":
    main()
