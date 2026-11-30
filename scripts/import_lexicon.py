#!/usr/bin/env python3
"""Rebuild the two offline exam books. Run from any directory with Python 3.9+."""
import argparse
import csv
import hashlib
import io
import json
import re
import shutil
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LEXICON = ROOT / "app/src/main/lexicon"
CREDITS = ROOT / "app/src/main/assets/licenses/sentence-credits.tsv"
BOOKS = ("ielts", "toefl")
DATASETS = {
    "ecdict.csv": (
        "https://raw.githubusercontent.com/skywind3000/ECDICT/39cfb9672c0906b63569e0453c2e6abfb9ab182a/ecdict.csv",
        "d1ecbdf9ee2b920afb6f430ca6b6bb9f559588cf0dff86e04bd255f9390843cc",
    ),
    "en_US.txt": (
        "https://raw.githubusercontent.com/open-dict-data/ipa-dict/972cd67dd5f96bc5660e28070cde26e3928abcd7/data/en_US.txt",
        "2af6f154a5c363275f052d1f85acedef38ed185ca9745aa4314be77f6b70de67",
    ),
}
PARTS = {
    "n.": "名词", "a.": "形容词", "adj.": "形容词", "vt.": "动词", "vi.": "动词", "v.": "动词",
    "adv.": "副词", "pl.": "名词复数", "prep.": "介词", "conj.": "连词", "pron.": "代词",
    "abbr.": "缩写", "num.": "数词", "interj.": "感叹词", "ad.": "副词",
}
# Supply ordinary exam senses where the dictionary only lists specialist meanings.
EXAM_SENSES = {
    "cola": ("名词", "可乐"), "crops": ("名词复数", "庄稼；作物"),
    "flowers": ("名词复数", "花；花朵"), "higher": ("形容词", "更高的；更高级的"),
    "drop-out": ("名词", "辍学者；退出者"), "ohp": ("缩写", "高架投影仪"),
    "accelerating": ("形容词", "加速的；不断加快的"), "online": ("形容词、副词", "在线的；在线地"),
    "approaches": ("名词、动词", "方法；途径；接近"), "accountants": ("名词复数", "会计师"),
    "compaction": ("名词", "压实；紧压"), "hands-on": ("形容词", "需要动手实践的"),
    "immodesty": ("名词", "不谦虚；自负"), "emerging": ("形容词", "正在形成的；新兴的"),
    "fortuitously": ("副词", "偶然地；碰巧"), "facilitation": ("名词", "促进；使更容易"),
    "recycling": ("名词", "回收利用"), "stronger": ("形容词", "更强的；更坚固的"),
    "recurring": ("形容词", "反复发生的"), "shifting": ("形容词", "不断变化的；移动的"),
    "funding": ("名词", "资金；经费"), "remaining": ("形容词", "剩余的"),
    "reheating": ("名词", "再加热"), "reschedule": ("动词", "重新安排时间"),
    "stimuli": ("名词复数", "刺激；刺激物"), "subduct": ("动词", "俯冲到另一板块下方"),
    "internet": ("名词", "互联网"), "in spite of": ("短语", "尽管；不顾"),
    "bring about": ("短语", "导致；引起"), "per capita": ("短语", "人均；按人头计算"),
    "tv": ("名词", "电视；电视机"), "processing": ("名词", "处理；加工"),
    "expanding": ("形容词", "扩大的；扩张的"), "hiring": ("名词", "招聘；雇用；租用"),
    "competitiveness": ("名词", "竞争力"), "overlapping": ("形容词", "重叠的；交叉的"),
    "uniqueness": ("名词", "独特性；唯一性"), "crippling": ("形容词", "造成严重损害的；使人丧失活动能力的"),
    "revitalization": ("名词", "振兴；复苏"), "layering": ("名词", "分层；层叠"),
    "retool": ("动词", "改装设备；重新装备"), "dissenting": ("形容词", "持异议的"),
    "unsubstantiated": ("形容词", "未经证实的"), "prototypical": ("形容词", "典型的；原型的"),
    "millennia": ("名词复数", "若干个千年"), "reinterpretation": ("名词", "重新解释"),
    "paddler": ("名词", "划桨者"), "desalination": ("名词", "脱盐；海水淡化"),
    "patroller": ("名词", "巡逻者"), "survivability": ("名词", "生存能力；存活的可能性"),
    "bipedal": ("形容词", "两足的；双足行走的"), "smelting": ("名词", "熔炼；冶炼"),
    "handedness": ("名词", "惯用左手或右手的倾向"), "potash": ("名词", "钾碱；钾肥"),
    "interconnecting": ("形容词", "相互连接的"), "booklist": ("名词", "书单；书目"),
    "brawling": ("名词", "斗殴；闹事"), "avocational": ("形容词", "业余爱好的"),
    "despoiler": ("名词", "掠夺者；破坏者"), "mathematic": ("形容词", "数学的"),
    "embryological": ("形容词", "胚胎学的"), "conciseness": ("名词", "简洁；简明"),
    "broad-brimmed": ("形容词", "宽檐的"), "countries": ("名词复数", "国家"),
    "flagella": ("名词复数", "鞭毛"), "fund-raising": ("名词", "募款；筹资"),
    "grants": ("名词、动词", "补助金；拨款；授予"), "hard-working": ("形容词", "勤奋的；努力工作的"),
    "larvae": ("名词复数", "幼虫；幼体"), "low-risk": ("形容词", "低风险的"),
    "oversecretion": ("名词", "分泌过多"), "oxen": ("名词复数", "牛；役牛"),
    "platelike": ("形容词", "板状的；盘状的"), "seamen": ("名词复数", "海员；水手"),
    "semimolten": ("形容词", "半熔融的"), "spectra": ("名词复数", "光谱；谱；范围"),
    "stereophotograph": ("名词", "立体照片"), "telecommuter": ("名词", "远程办公者"),
    "water-proof": ("形容词", "防水的；不透水的"), "wollongong": ("专有名词", "卧龙岗（澳大利亚城市）"),
    "hats": ("名词复数", "帽子"), "ideas": ("名词复数", "想法；主意；观念"),
    "topics": ("名词复数", "话题；主题"),
    "caves": ("名词、动词", "洞穴；屈服"), "types": ("名词、动词", "类型；种类；打字"),
    "objectives": ("名词复数", "目标；目的"), "prizes": ("名词、动词", "奖品；高度重视"),
    "graduates": ("名词、动词", "毕业生；毕业"), "volunteers": ("名词、动词", "志愿者；自愿做"),
    "threats": ("名词复数", "威胁；恐吓"), "priorities": ("名词复数", "优先事项；优先权"),
    "sentences": ("名词、动词", "句子；判决；判刑"), "respondents": ("名词复数", "回答者；受访者；被告"),
    "aids": ("缩写", "艾滋病；获得性免疫缺陷综合征"), "cd-rom": ("名词", "只读光盘"),
    "sac": ("名词", "囊；液囊"), "jupiter": ("专有名词", "木星；朱庇特（罗马神话中的主神）"),
    "titanic": ("形容词、专有名词", "巨大的；力量强大的；泰坦尼克号"),
    "polish": ("形容词、名词", "波兰的；波兰语"), "pets": ("名词复数", "宠物"),
}
DISPLAY_SPELLING = {"PETS": "pets", "CORE": "core", "SAC": "sac", "Perks": "perks",
                    "Maxim": "maxim", "wollongong": "Wollongong", "phd": "PhD", "ohp": "OHP"}
# Explicit readings for gaps and visibly corrupted source transcriptions.
READINGS = {
    "account for":"əˈkaʊnt fɔːr", "avocational":"ˌævəˈkeɪʃənəl", "barrenness":"ˈbærənnəs",
    "bring about":"brɪŋ əˈbaʊt", "co-operation":"koʊˌɑːpəˈreɪʃən", "conciseness":"kənˈsaɪsnəs",
    "courteously":"ˈkɜːrtiəsli", "despoiler":"dɪˈspɔɪlər", "eclat":"eɪˈklɑː",
    "eye-catching":"ˈaɪˌkætʃɪŋ", "far-reaching":"ˌfɑːrˈriːtʃɪŋ", "fruitfulness":"ˈfruːtfəlnəs",
    "fund-raising":"ˈfʌndˌreɪzɪŋ", "high-rise":"ˈhaɪˌraɪz", "in spite of":"ɪn ˈspaɪt əv",
    "interconnecting":"ˌɪntərkəˈnektɪŋ", "ohp":"ˌoʊ eɪtʃ ˈpiː", "open-book":"ˌoʊpən ˈbʊk",
    "patroller":"pəˈtroʊlər", "phone-in":"ˈfoʊnˌɪn", "saltiness":"ˈsɔːltinəs",
    "space shuttle":"ˈspeɪs ˌʃʌtəl", "subduct":"səbˈdʌkt", "thousand-fold":"ˈθaʊzəndˌfoʊld",
    "ultrasonics":"ˌʌltrəˈsɑːnɪks", "waggon":"ˈwæɡən", "water-proof":"ˈwɔːtərpruːf",
    "water-skiing":"ˈwɔːtərˌskiːɪŋ", "first-aid":"ˌfɜːrst ˈeɪd", "per capita":"pər ˈkæpɪtə",
    "postgraduate":"ˌpoʊstˈɡrædʒuət", "wollongong":"ˈwʊlənɡɒŋ", "meagre":"ˈmiːɡər",
    "psycholinguistics":"ˌsaɪkoʊlɪŋˈɡwɪstɪks", "prorogue":"prəˈroʊɡ", "topographical":"ˌtɑːpəˈɡræfɪkəl",
    "colloquialism":"kəˈloʊkwiəˌlɪzəm", "flyover":"ˈflaɪˌoʊvər", "broad-brimmed":"ˌbrɔːdˈbrɪmd",
    "polish":"ˈpoʊlɪʃ", "tv":"ˌtiːˈviː",
    "bipedal":"baɪˈpedəl", "mimetic":"mɪˈmetɪk", "rhythmical":"ˈrɪðmɪkəl",
}


def checksum(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def dataset(cache_dir, name):
    url, expected = DATASETS[name]
    path = cache_dir / name
    if not path.exists():
        cache_dir.mkdir(exist_ok=True, parents=True)
        part = path.with_suffix(".download")
        with urllib.request.urlopen(url, timeout=120) as response, part.open("wb") as output:
            shutil.copyfileobj(response, output)
        if checksum(part) != expected:
            raise ValueError(f"Unexpected upstream checksum for {name}")
        part.replace(path)
    elif checksum(path) != expected:
        raise ValueError(f"Unexpected cached checksum for {name}")
    return path


def chinese(row):
    if row["word"].casefold() in EXAM_SENSES:
        return EXAM_SENSES[row["word"].casefold()]
    meanings = []
    labels = []
    for line in row["translation"].split(r"\n"):
        line = line.strip()
        match = re.match(r"^([a-z]+\.)\s*(.+)", line)
        if not match or match[1] not in PARTS:
            continue
        label = PARTS[match[1]]
        gloss = re.sub(r"[（(]\s*[a-zA-Z-]+\s*的(?:名词复数|第三人称单数|现在分词|过去分词)(?:形式)?\s*[)）]", "", match[2])
        definitions = [fragment.strip() for fragment in re.split("[,，；;]", gloss) if fragment.strip()]
        if label in labels or not definitions:
            continue
        labels.append(label)
        meanings.append("，".join(definitions[:3]))
    if meanings:
        return "、".join(labels), "；".join(meanings)
    text = row["translation"].split(r"\n")[0].strip()
    text = re.sub(r"^\[[^\]]+\]\s*", "", text)
    return "短语" if " " in row["word"] else "", text


def forms(exchange, word, pos):
    fields = dict(pair.split(":", 1) for pair in exchange.split("/") if ":" in pair)
    if word.isupper() or word == "Polish":
        return ""
    names = []
    if fields.get("0") != word:
        names.append(("0", "原形"))
    if "名词" in pos:
        names.append(("s", "复数"))
    if "动词" in pos:
        names.extend((("p", "过去式"), ("d", "过去分词"), ("i", "现在分词"), ("3", "第三人称单数")))
    if "形容词" in pos or "副词" in pos:
        names.extend((("r", "比较级"), ("t", "最高级")))
    found = [(label, fields[key]) for key, label in names if fields.get(key)]
    if fields.get("p") and fields.get("p") == fields.get("d"):
        found = [("过去式／过去分词" if label == "过去式" else label, value)
                 for label, value in found if label != "过去分词"]
    return "　".join(f"{label} {value}" for label, value in found)


def english_pronunciation(row, american):
    key = row["word"].casefold()
    if key in READINGS:
        return "/" + READINGS[key] + "/"
    if key in american:
        return "、".join(american[key].split(", ")[:2])
    original = row["phonetic"].strip().translate(str.maketrans({"'":"ˈ", ":":"ː", "ә":"ə", "є":"ɛ", ",":"ˌ"}))
    return "/" + original + "/" if original else ""


def load_books(cache_dir):
    curated = json.loads((LEXICON / "curated.json").read_text(encoding="utf-8"))
    cards = {item[0].casefold(): item for item in curated}
    with dataset(cache_dir, "en_US.txt").open(encoding="utf-8") as text:
        american = dict(line.rstrip().split("\t", 1) for line in text if "\t" in line)
    additions = []
    with dataset(cache_dir, "ecdict.csv").open(encoding="utf-8", newline="") as text:
        for row in csv.DictReader(text):
            books = [book for book in BOOKS if book in row["tag"].split()]
            if not books:
                continue
            word = row["word"]
            key = word.casefold()
            if key in cards:
                item = cards[key]
                item[6] = [book for book in BOOKS if book in books or book in item[6]]
                continue
            pos, meaning = chinese(row)
            word = DISPLAY_SPELLING.get(word, word)
            item = [word, english_pronunciation(row, american), pos, meaning, "", "", books, forms(row["exchange"], word, pos)]
            if not pos or not item[1] or not re.search(r"[\u3400-\u9fff]", meaning):
                raise ValueError(f"Missing pronunciation or Chinese gloss for {word}")
            frequency = int(row["frq"] or 0) or int(row["bnc"] or 0) or 10**9
            additions.append((frequency, key, item))
    for _, key, item in sorted(additions):
        if key in cards:
            raise ValueError(f"Duplicate source headword: {key}")
        cards[key] = item
    return cards


def select_examples(cards, export):
    # The public export changes over time. The attributed selection is committed so
    # ordinary rebuilds do not depend on the continued availability of this snapshot.
    if checksum(export) != "d606361aa7312dcdfb15ef4fc51cb1e7ed8bc2dc608a7b192626cd36e8403106":
        raise ValueError("Expected the 2026-02-13 ManyThings Mandarin zip")
    cues = {}
    for word, item in cards.items():
        if item[4]:
            continue
        cues[word] = {m for m in re.split("[，、；;,]", item[3]) if re.fullmatch(r"[\u3400-\u9fff]{2,8}", m)}
    best = {}
    with zipfile.ZipFile(export) as archive, archive.open("cmn.txt") as raw:
        for english, translation, credit in csv.reader(io.TextIOWrapper(raw, encoding="utf-8"), delimiter="\t", quoting=csv.QUOTE_NONE):
            tokens = re.findall(r"[a-z]+(?:[-'][a-z]+)*", english.casefold())
            if not 4 <= len(tokens) <= 18 or not 5 <= len(translation) <= 50:
                continue
            for word in cues.keys() & set(tokens):
                if not any(clue in translation for clue in cues[word]):
                    continue
                score = (abs(len(tokens) - 9), len(translation), english, translation)
                if word not in best or score < best[word][0]:
                    best[word] = (score, english, translation, credit)
    CREDITS.parent.mkdir(exist_ok=True, parents=True)
    with CREDITS.open("w", encoding="utf-8", newline="") as dest:
        writer = csv.writer(dest, delimiter="\t", lineterminator="\n", quoting=csv.QUOTE_NONE, quotechar=None)
        writer.writerow(("word", "english", "chinese", "attribution"))
        for word, (_, en, zh, source) in sorted(best.items()):
            writer.writerow((word, en, zh, source))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=Path.home() / ".cache/wordfolio/lexicon")
    parser.add_argument("--select-examples", type=Path, metavar="CMN-ENG.ZIP",
                        help="Regenerate the licensed sentence selection from the pinned ManyThings export")
    args = parser.parse_args()
    cards = load_books(args.cache)
    if args.select_examples:
        select_examples(cards, args.select_examples)
    with CREDITS.open(encoding="utf-8", newline="") as text:
        for row in csv.DictReader(text, delimiter="\t", quoting=csv.QUOTE_NONE):
            item = cards[row["word"]]
            if item[4] or not row["attribution"].startswith("CC-BY 2.0 (France) Attribution:"):
                raise ValueError(f"Unexpected example for {item[0]}")
            item[4:6] = row["english"], row["chinese"]
    lines = [json.dumps(item, ensure_ascii=False, separators=(",", ":")).replace("<", r"\u003c")
             for item in cards.values()]
    (LEXICON / "words.json").write_text("[\n" + ",\n".join(lines) + "\n]\n", encoding="utf-8")
    print(f"{len(cards)} words; " + ", ".join(f"{book} {sum(book in row[6] for row in cards.values())}" for book in BOOKS))
    print(f"{sum(bool(row[4]) for row in cards.values())} bilingual examples")


if __name__ == "__main__":
    main()
