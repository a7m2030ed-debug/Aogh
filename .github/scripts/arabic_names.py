"""الأسماء العربية لكل اللاعبين والفرق، كما يكتبها 365: العرب والأجانب بالعربية.

الاسم الحقيقي أولاً (ويكيداتا وويكيبيديا العربية، في player_photos.py وteam_data.py).
ولمن ليس له اسم عربي هناك، يُركَّب اسمه كلمةً كلمة من قاموس يُتعلَّم من أسماء لاعبي
ويكيداتا التي لها صيغتان، لاتينية وعربية («Gustavo» ← «غوستافو» كما كُتبت في آلاف
الأسماء)، وما لم يرد في القاموس يُنقل حرفاً حرفاً بقواعد لغة جنسيته (j في الإسبانية
خاء، وch في الفرنسية شين، وsc في الإيطالية شين…).
"""

import collections
import re
import unicodedata

FOLD = str.maketrans({"ø": "o", "ł": "l", "đ": "d", "ß": "ss", "æ": "ae", "œ": "oe",
                      "ı": "i", "ð": "d", "þ": "th"})


def fold(text):
    """كلمات الاسم بلا علامات: «Gustavo Sá» ← ("gustavo", "sa")."""
    text = unicodedata.normalize("NFKD", (text or "").lower().translate(FOLD))
    text = "".join(c for c in text if not unicodedata.combining(c))
    return tuple(re.findall(r"[a-z0-9]+", text))


ARABIC_WORD = re.compile(r"^[\u0621-\u064A\u0671-\u06D3]+$")


def arabic_words(text):
    """كلمات الاسم العربي بلا أقواس ولا تشكيل، أو None إن خالطته حروف أخرى."""
    text = re.sub(r"\s*\(.*?\)\s*", " ", text or "")
    text = re.sub(r"[\u064B-\u0652\u0640]", "", text)  # التشكيل والتطويل
    words = text.replace("-", " ").split()
    if not words or not all(ARABIC_WORD.match(w) for w in words):
        return None
    return words


ABD = ("abdul", "abdel", "abdal", "abdol", "abd")

# أشيع الأسماء العربية بتهجئاتها اللاتينية: تُقدَّم على القاموس المتعلَّم
COMMON = {
    "abdullah": "عبد الله", "abdallah": "عبد الله", "abdulla": "عبد الله",
    "mohammed": "محمد", "mohamed": "محمد", "muhammad": "محمد", "mohammad": "محمد", "mohamad": "محمد",
    "ahmed": "أحمد", "ahmad": "أحمد", "ali": "علي", "omar": "عمر", "umar": "عمر", "khalid": "خالد",
    "khaled": "خالد", "fahad": "فهد", "fahd": "فهد", "saud": "سعود", "salem": "سالم", "salim": "سالم",
    "abdulaziz": "عبد العزيز", "abdelaziz": "عبد العزيز", "abdulelah": "عبد الإله", "abdulmajeed": "عبد المجيد",
    "nawaf": "نواف", "faisal": "فيصل", "turki": "تركي", "sultan": "سلطان", "saleh": "صالح", "salih": "صالح",
    "yasser": "ياسر", "yasir": "ياسر", "hassan": "حسن", "hasan": "حسن", "hussein": "حسين", "hussain": "حسين",
    "ibrahim": "إبراهيم", "youssef": "يوسف", "yousef": "يوسف", "yusuf": "يوسف", "mustafa": "مصطفى",
    "mostafa": "مصطفى", "mahmoud": "محمود", "hamad": "حمد", "majed": "ماجد", "nasser": "ناصر", "saad": "سعد",
    "abdulrahman": "عبد الرحمن", "abdelrahman": "عبد الرحمن", "abdulkarim": "عبد الكريم", "abdelkarim": "عبد الكريم",
    "abdulhadi": "عبد الهادي", "abdulmalik": "عبد الملك", "waleed": "وليد", "walid": "وليد", "ayman": "أيمن",
    "osama": "أسامة", "usama": "أسامة", "hamza": "حمزة", "talal": "طلال", "bader": "بدر", "badr": "بدر",
    "mansour": "منصور", "sami": "سامي", "fawaz": "فواز", "mishari": "مشاري", "meshari": "مشاري",
    "abdulrahim": "عبد الرحيم", "abdo": "عبده", "abu": "أبو", "bin": "بن", "ben": "بن", "ibn": "بن",
    "alotaibi": "العتيبي", "alqahtani": "القحطاني", "alshahrani": "الشهراني", "aldawsari": "الدوسري",
    "alghamdi": "الغامدي", "alzahrani": "الزهراني", "alharbi": "الحربي", "almalki": "المالكي",
    "alshehri": "الشهري", "alamri": "العمري", "alanazi": "العنزي", "alenezi": "العنزي", "alsahafi": "الصحفي",
    "almutairi": "المطيري", "alhamdan": "الحمدان", "albuleahi": "البليهي", "alfaraj": "الفرج",
}


def units(tokens):
    """كلمات الاسم اللاتيني كما تقابل الكلمات العربية: «Al-Najjar» كلمة واحدة
    («النجار»)، و«Abdul Rahman» و«Abdulrahman» كلمة واحدة («عبد الرحمن»)."""
    out, i = [], 0
    tokens = list(tokens)
    while i < len(tokens):
        token = tokens[i]
        if token in ("al", "el") + ABD and i + 1 < len(tokens):
            out.append(token + tokens[i + 1])
            i += 2
            continue
        out.append(token)
        i += 1
    return tuple(out)


def arabic_units(words):
    """«عبد» وما بعدها كلمة واحدة، كما في units."""
    out, i = [], 0
    while i < len(words):
        if words[i] == "عبد" and i + 1 < len(words):
            out.append(words[i] + " " + words[i + 1])
            i += 2
            continue
        out.append(words[i])
        i += 1
    return out


class Dictionary:
    """قاموس كلمة لاتينية ← كلمة عربية، بأكثر ما كُتبت به."""

    def __init__(self):
        self.votes = collections.defaultdict(collections.Counter)

    def learn(self, latin_names, arabic):
        """من اسم له صيغتان: تُطابَق الكلمات بالترتيب إن تساوى عددها."""
        words = arabic_words(arabic)
        if not words:
            return
        words = arabic_units(words)
        for name in latin_names:
            name = units(name)
            if len(name) == len(words):
                for token, word in zip(name, words):
                    self.votes[token][word] += 1
                return

    def __len__(self):
        return len(self.votes)

    def get(self, token):
        votes = self.votes.get(token)
        return votes.most_common(1)[0][0] if votes else None


# ————— نقل الحروف —————

SPANISH = {"spain", "argentina", "mexico", "colombia", "uruguay", "chile", "peru", "ecuador",
           "paraguay", "venezuela", "bolivia", "costa rica", "honduras", "guatemala", "el salvador",
           "panama", "cuba", "dominican republic", "nicaragua", "puerto rico", "equatorial guinea"}
PORTUGUESE = {"portugal", "brazil", "angola", "cape verde", "cape verde islands", "mozambique",
              "guinea-bissau", "sao tome and principe"}
FRENCH = {"france", "belgium", "senegal", "ivory coast", "cameroon", "mali", "guinea", "dr congo",
          "congo", "gabon", "burkina faso", "benin", "togo", "haiti", "madagascar", "niger", "chad",
          "central african republic", "comoros", "luxembourg", "morocco", "algeria", "tunisia",
          "mauritania", "martinique", "guadeloupe", "french guiana", "new caledonia", "reunion"}
ITALIAN = {"italy", "san marino"}
GERMAN = {"germany", "austria", "switzerland", "liechtenstein"}
DUTCH = {"netherlands", "suriname", "curacao"}
SLAVIC = {"poland", "czech republic", "czechia", "slovakia", "croatia", "serbia", "slovenia",
          "bosnia-herzegovina", "bosnia and herzegovina", "montenegro", "north macedonia"}
NORDIC = {"denmark", "sweden", "norway", "finland", "iceland"}
ARAB = {"saudi arabia", "egypt", "jordan", "iraq", "kuwait", "qatar", "united arab emirates", "bahrain",
        "oman", "yemen", "syria", "lebanon", "palestine", "libya", "sudan"}


def language(nationality):
    nat = (nationality or "").strip().lower()
    for name, group in (("es", SPANISH), ("pt", PORTUGUESE), ("fr", FRENCH), ("it", ITALIAN),
                        ("de", GERMAN), ("nl", DUTCH), ("sl", SLAVIC), ("no", NORDIC), ("ar", ARAB)):
        if nat in group:
            return name
    return "en"


VOWELS = "aeiouy"
# الحرف الصائت في أول الكلمة ووسطها
FIRST = {"a": "أ", "e": "إ", "i": "إي", "o": "أو", "u": "أو", "y": "ي"}
MIDDLE = {"a": "ا", "e": "ي", "i": "ي", "o": "و", "u": "و", "y": "ي"}
CONSONANTS = {"b": "ب", "c": "ك", "d": "د", "f": "ف", "g": "غ", "h": "ه", "j": "ج", "k": "ك",
              "l": "ل", "m": "م", "n": "ن", "p": "ب", "q": "ك", "r": "ر", "s": "س", "t": "ت",
              "v": "ف", "w": "و", "x": "كس", "z": "ز"}


def rules(lang):
    """(نمط، بديل) بالترتيب: الأطول والأخصّ أولاً. البديل None: صوت بلا حرف."""
    common = [
        ("[čć]", "تش"), ("š", "ش"), ("ž", "ج"), ("ñ", "ني"), ("ç", "س"), ("(?<=[ov])ic$", "يتش"),
        ("sch", "ش"), ("sh", "ش"), ("ph", "ف"), ("kh", "خ"), ("gh", "غ"), ("dh", "ذ"),
        ("dj", "ج"), ("zh", "ج"), ("tz", "تز"), ("ts", "تس"), ("ck", "ك"),
        ("qu(?=[ei])", "ك"), ("qu", "كو"),
    ]
    special = {
        "es": [("ch", "تش"), ("ll", "ي"), ("gu(?=[ei])", "غ"), ("g(?=[ei])", "خ"), ("j", "خ"),
               ("c(?=[ei])", "س"), ("h", None), ("x", "كس"), ("z", "ز")],
        "pt": [("ch", "ش"), ("nh", "ني"), ("lh", "لي"), ("gu(?=[ei])", "غ"), ("g(?=[ei])", "ج"),
               ("c(?=[ei])", "س"), ("ç", "س"), ("h", None), ("x", "ش"), ("j", "ج")],
        "fr": [("eaux?$", "و"), ("eau", "و"), ("aux?$", "و"), ("ou", "و"), ("oi", "وا"), ("ai", "ي"),
               ("ch", "ش"), ("gn", "ني"), ("gu(?=[ei])", "غ"), ("g(?=[ei])", "ج"), ("c(?=[ei])", "س"),
               ("h", None), ("j", "ج"), ("e$", None), ("[sxtd]$", None)],
        "it": [("sc(?=[ei])", "ش"), ("ch", "ك"), ("gh", "غ"), ("gli", "لي"), ("gn", "ني"),
               ("cci(?=[aou])", "تش"), ("ci(?=[aou])", "تش"), ("c(?=[ei])", "تش"),
               ("ggi(?=[aou])", "ج"), ("gi(?=[aou])", "ج"), ("g(?=[ei])", "ج"), ("h", None), ("z", "تز")],
        "de": [("(?<=[ie])ch", "ش"), ("ch", "خ"), ("ei", "اي"), ("ie", "ي"), ("eu", "وي"), ("j", "ي"), ("w", "ف"),
               ("z", "تس"), ("v", "ف")],
        "nl": [("ij", "اي"), ("oe", "و"), ("ee", "ي"), ("oo", "و"), ("ui", "اوي"), ("ch", "خ"),
               ("g", "خ"), ("j", "ي"), ("w", "ف")],
        "sl": [("i[cć]h?$", "يتش"), ("cz", "تش"), ("sz", "ش"), ("rz", "ج"), ("ch", "خ"), ("c", "تس"), ("j", "ي"),
               ("w", "ف")],
        "ar": [("q", "ق"), ("ee", "ي"), ("oo", "و"), ("ou", "و"), ("aa", "ا"), ("th", "ث"), ("ch", "ش")],
        "no": [("sj", "ش"), ("kj", "ش"), ("j", "ي"), ("aa", "ا")],
        "en": [("ch", "تش"), ("th", "ث"), ("ee", "ي"), ("oo", "و"), ("c(?=[eiy])", "س"),
               ("g(?=[ei])", "ج"), ("(?<=[^aeiou])e$", None)],
    }
    return [(re.compile(p), r) for p, r in special.get(lang, []) + common]


RULES = {lang: rules(lang) for lang in ("es", "pt", "fr", "it", "de", "nl", "sl", "no", "ar", "en")}


KEEP = set("čćšžñç")


def prepare(word):
    """الكلمة بحروف صغيرة: ما له قاعدة خاصة (č ñ ç…) يبقى، وغيره بلا علامات،
    و«é» في آخرها تُنطق فلا تسقط كالـ e الصامتة («Mbappé» ← «مبابي»)."""
    word = (word or "").lower().translate(FOLD)
    if word.endswith(("é", "è")):
        word = word[:-1] + "ey"
    out = []
    for c in word:
        if c in KEEP or c.isascii():
            out.append(c)
        else:
            out.append("".join(x for x in unicodedata.normalize("NFKD", c) if not unicodedata.combining(x)))
    return "".join(out)


def transliterate(token, lang="en"):
    """كلمة لاتينية ← كتابتها بالعربية."""
    token = prepare(token)
    if not token:
        return ""
    if token.isdigit():
        return token
    out = []
    i = 0
    previous = ""
    table = RULES.get(lang, RULES["en"])
    while i < len(token):
        for pattern, value in table:
            hit = pattern.match(token, i)
            if hit and hit.end() > i:
                if value and value != previous:
                    out.append(value)
                previous = value or previous
                i = hit.end()
                break
        else:
            c = token[i]
            if c in VOWELS:
                if not out:
                    value = FIRST[c]
                elif c == "y" and i + 1 < len(token) and token[i + 1] in "aeiou":
                    value = "ي"
                else:
                    value = MIDDLE[c]
                    # الصائتان المتتاليان من جنس واحد حرف واحد
                    if out and out[-1].endswith(value) and token[i - 1] in VOWELS:
                        value = ""
            elif c == token[i - 1:i]:
                value = ""  # الحرف المضعّف يُكتب مرة
            else:
                value = CONSONANTS.get(c, "")
            if value:
                out.append(value)
            previous = value
            i += 1
    return "".join(out)


def arabize(name, nationality, words, extra=None):
    """اسم لاتيني كامل ← عربي: كل كلمة من القاموس، وإلا نقلاً بحروف لغة جنسيته."""
    lang = language(nationality)
    raws = re.findall(r"[^\W\d_]+|\d+", (name or "").lower())
    parts, i = [], 0

    def lookup(token, raw):
        word = (extra or {}).get(token) or COMMON.get(token)
        if word is None and words:
            word = words.get(token)
        return word if word is not None else transliterate(raw, lang)

    while i < len(raws):
        raw = raws[i]
        token = "".join(fold(raw))
        joined = token in ("al", "el") + ABD and i + 1 < len(raws)
        key = token + "".join(fold(raws[i + 1])) if joined else token
        word = (extra or {}).get(key) or COMMON.get(key)
        if word is None and words:
            word = words.get(key)
        if word is None:
            # «عبد» ملتصقة بما بعدها («Abdulhadi») أو منفصلة، و«ال» قبل الاسم
            prefix = next((p for p in ABD if key.startswith(p) and len(key) > len(p) + 2), None)
            if prefix and not joined:
                rest = key[len(prefix):]
                rest = rest[2:] if rest.startswith(("al", "el")) and len(rest) > 4 else rest
                word = "عبد ال" + lookup(rest, rest).removeprefix("ال")
            elif joined and token in ABD:
                word = "عبد ال" + lookup(key[len(token):], raws[i + 1]).removeprefix("ال")
            elif joined:
                rest = lookup(key[len(token):], raws[i + 1]).removeprefix("ال")
                # الاسم العربي بعد «ال» إن بدأ بصائت فغالباً بالعين («Al Otaibi» ← «العتيبي»)
                rest = re.sub(r"^(أو|إي|أ|إ)", "ع", rest) if rest[:1] in ("أ", "إ") and not COMMON.get(
                    key[len(token):]) else rest
                word = "ال" + rest
            else:
                word = lookup(token, raw)
        if word:
            parts.append(word)
        i += 2 if joined else 1
    return " ".join(parts)


# ————— الفرق —————

# كلمات أسماء الأندية كما تُكتب بالعربية، و"" لما يُحذف («AC Milan» ← «ميلان»)
TEAM_WORDS = {
    "fc": "", "cf": "", "sc": "", "afc": "", "sfc": "", "club": "", "ac": "", "as": "", "ss": "",
    "fk": "", "sk": "", "nk": "", "bk": "", "if": "", "sv": "", "vfb": "", "vfl": "", "tsg": "",
    "cd": "", "ca": "", "cs": "", "ud": "", "sd": "", "rcd": "", "rc": "", "ec": "", "se": "",
    "united": "يونايتد", "city": "سيتي", "real": "ريال", "athletic": "أتلتيك", "atletico": "أتلتيكو",
    "sporting": "سبورتينغ", "deportivo": "ديبورتيفو", "olympique": "أولمبيك", "racing": "راسينغ",
    "inter": "إنتر", "town": "تاون", "rovers": "روفرز", "wanderers": "وندررز", "county": "كاونتي",
    "albion": "ألبيون", "hotspur": "هوتسبير", "rangers": "رينجرز", "celtic": "سلتيك", "saint": "سانت",
    "st": "سانت", "de": "دي", "del": "ديل", "la": "لا", "le": "لو", "les": "لي", "and": "آند",
    "women": "للسيدات", "u23": "تحت 23", "u21": "تحت 21", "u20": "تحت 20", "u19": "تحت 19",
    "u17": "تحت 17", "ii": "الثاني", "b": "الرديف",
}

TEAM_NOISE = {"fc", "cf", "sc", "afc", "sfc", "club", "f", "c", "football", "futbol", "calcio", "the"}


def team_key(name):
    """مفتاح مطابقة اسم النادي بين ESPN وويكيداتا: الكلمات بلا FC وأخواتها."""
    return " ".join(t for t in fold(name) if t not in TEAM_NOISE)


def clean_club(arabic):
    """«نادي أيك أثينا لكرة القدم» ← «أيك أثينا»."""
    text = re.sub(r"\s*\(.*?\)\s*", " ", arabic or "").strip()
    text = re.sub(r"^(نادي|فريق|منتخب)\s+", "", text)
    text = re.sub(r"\s+(لكرة القدم|لكرة القدم للرجال|إف\.? ?سي\.?|إف سي)$", "", text)
    text = re.sub(r"\s+الوطني$", "", text)
    return " ".join(text.split())


def app_key(name):
    """مفتاح القاموس في التطبيقين (ArabicNames.normalize)، لنعرف ما يعرفانه."""
    text = (name or "").lower()
    for piece in (" fc", "fc ", " f.c.", " sc", " cf ", " cf", " afc", " sfc", " club"):
        text = text.replace(piece, " ")
    return " ".join(t for t in text.replace("-", " ").replace(".", " ").split(" ") if t)


def club_name(name, clubs):
    """الاسم العربي للنادي من ويكيداتا: بالمفتاح كاملاً، ولأسماء «Al-…» بأوله
    أيضاً («Al-Najma Unaizah» ← «Al-Najma» ← «النجمة»: المدينة تُلحق بالاسم)."""
    key = team_key(name)
    if key in clubs:
        return clubs[key]
    parts = key.split()
    if len(parts) > 2 and parts[0] in ("al", "el"):
        for end in range(len(parts) - 1, 1, -1):
            hit = clubs.get(" ".join(parts[:end]))
            if hit:
                return hit
    return None


def team_arabic(name, clubs, club_words, words):
    """اسم فريق من ESPN ← عربي: من ويكيداتا بالمفتاح، وإلا كلمة كلمة."""
    hit = club_name(name, clubs)
    if hit:
        return hit
    parts = []
    tokens = fold(name)
    for index, token in enumerate(tokens):
        if token in ("al", "el") and index + 1 < len(tokens):
            continue  # «Al Ain» ← «العين»: الكلمة التالية تأخذ «ال»
        word = TEAM_WORDS.get(token)
        if word is None:
            word = club_words.get(token) or words.get(token) or transliterate(token)
        if index > 0 and tokens[index - 1] in ("al", "el") and word and not word.startswith("ال"):
            word = "ال" + word
        if word:
            parts.append(word)
    return " ".join(parts)
