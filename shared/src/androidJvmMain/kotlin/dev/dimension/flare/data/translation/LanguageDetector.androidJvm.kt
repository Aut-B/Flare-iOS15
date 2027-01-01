package dev.dimension.flare.data.translation

import kotlin.math.sqrt

internal actual fun detectPlatformLanguage(
    cleanedText: String,
    script: TextScript,
): String? =
    when (script) {
        TextScript.Latin -> detectLatinLanguage(cleanedText)
        TextScript.Cyrillic -> detectCyrillicPlatformLanguage(cleanedText)
        TextScript.Arabic -> detectArabicPlatformLanguage(cleanedText)
        TextScript.Devanagari -> detectDevanagariPlatformLanguage(cleanedText)
        TextScript.Hebrew -> detectHebrewScriptLanguage(cleanedText)
        else -> detectByScript(cleanedText, script)
    }

private const val MIN_PROFILE_SCORE = 3.0
private const val MIN_PROFILE_MARGIN = 1.2

private data class LanguageProfile(
    val code: String,
    val stopwords: Set<String>,
    val trigrams: Set<String>,
)

private val LATIN_PROFILES: List<LanguageProfile> =
    listOf(
        LanguageProfile(
            code = "en",
            stopwords =
                setOf(
                    "the", "and", "that", "have", "for", "not", "with", "you", "this", "but",
                    "his", "from", "they", "will", "would", "there", "their", "what", "about",
                    "which", "when", "make", "like", "just", "into", "your", "some", "could",
                    "them", "other", "than", "then", "now", "only", "also", "more", "very",
                    "here", "been", "were", "are", "was", "is", "it", "of", "to", "in", "on",
                    "at", "by", "as", "an", "or", "if", "my", "our", "we", "he", "she", "be",
                    "has", "had", "do", "did", "can", "all", "new", "out", "up", "so", "who",
                ),
            trigrams =
                setOf(
                    " th", "the", "he ", "ing", "ng ", " an", "and", "nd ", " to", "to ",
                    " of", "of ", " in", "is ", " is", "ed ", "er ", "ion", "tio", "on ",
                    "hat", "tha", "his", "thi", "for", "or ", "re ", "ate", "ent", "ati",
                ),
        ),
        LanguageProfile(
            code = "es",
            stopwords =
                setOf(
                    "el", "la", "los", "las", "un", "una", "unos", "unas", "del", "al", "y",
                    "o", "que", "en", "es", "son", "fue", "por", "para", "con", "sin", "como",
                    "más", "pero", "sus", "les", "me", "te", "se", "nos", "yo", "tú", "él",
                    "ella", "hola", "esta", "este", "estos", "estas", "muy", "también", "hay",
                    "todo", "todos", "porque", "cuando", "donde", "entre", "sobre", "hasta",
                    "desde", "está", "están", "tiene", "tienen", "hacer", "puede", "pueden",
                    "nuevo", "nueva", "amigos", "gracias",
                ),
            trigrams =
                setOf(
                    " de", "de ", " la", "la ", " el", "el ", " qu", "que", "ue ", " en",
                    "es ", "os ", "as ", "ión", "ció", "aci", "ent", "par", "ara", "ra ",
                    "con", "est", "sta", "las", "los", "del", "una", "un ", "por", "or ",
                ),
        ),
        LanguageProfile(
            code = "fr",
            stopwords =
                setOf(
                    "le", "la", "les", "un", "une", "des", "du", "au", "aux", "et", "ou",
                    "mais", "donc", "car", "ni", "que", "qui", "quoi", "dont", "où", "ce",
                    "cet", "cette", "ces", "mon", "ton", "son", "notre", "votre", "leur",
                    "je", "tu", "il", "elle", "nous", "vous", "ils", "elles", "on", "ne",
                    "pas", "plus", "pour", "par", "sur", "sous", "dans", "avec", "sans",
                    "chez", "vers", "est", "sont", "été", "être", "avoir", "tout", "tous",
                    "toute", "toutes", "bonjour", "merci", "voici", "mise", "jour", "très",
                    "bien", "aussi", "c'est", "d'un", "l'on", "nouveau", "nouvelle", "monde",
                ),
            trigrams =
                setOf(
                    " le", "le ", " de", "de ", "es ", "ent", "nt ", " la", "la ", "les",
                    " et", "et ", "ion", "tio", "on ", " un", "une", "ne ", "que", "ue ",
                    "our", "pou", "est", "st ", "re ", "ait", "des", "par", "dan", "ans",
                ),
        ),
        LanguageProfile(
            code = "de",
            stopwords =
                setOf(
                    "der", "die", "das", "den", "dem", "des", "ein", "eine", "einer", "einem",
                    "einen", "eines", "und", "oder", "aber", "doch", "denn", "weil", "dass",
                    "wenn", "als", "wie", "auch", "nicht", "noch", "nur", "schon", "sehr",
                    "ist", "sind", "war", "waren", "wird", "werden", "hat", "haben", "kann",
                    "können", "mit", "von", "zu", "zum", "zur", "auf", "aus", "bei", "nach",
                    "über", "unter", "für", "durch", "ich", "du", "er", "sie", "es", "wir",
                    "ihr", "mich", "mir", "dich", "dir", "sich", "hier", "dort", "hallo",
                    "danke", "neues", "neue", "zusammen", "heute", "immer",
                ),
            trigrams =
                setOf(
                    "der", "er ", "die", "ie ", "en ", "ch ", "und", "nd ", "ein", "ich",
                    "sch", "che", "eit", "ung", "ng ", "den", "das", "as ", "ist", "st ",
                    "ver", "ber", "ge ", " di", " de", " da", " ei", "gen", "cht", "für",
                ),
        ),
        LanguageProfile(
            code = "pt",
            stopwords =
                setOf(
                    "o", "a", "os", "as", "um", "uma", "uns", "umas", "do", "da", "dos", "das",
                    "ao", "aos", "na", "no", "nas", "nos", "em", "de", "por", "para", "com",
                    "sem", "que", "e", "ou", "mas", "se", "não", "sim", "como", "mais", "muito",
                    "bem", "já", "também", "este", "esta", "isso", "isto", "esse", "essa",
                    "ele", "ela", "eles", "elas", "nós", "você", "vocês", "meu", "minha",
                    "seu", "sua", "são", "está", "estão", "foi", "ser", "tem", "têm", "pode",
                    "olá", "obrigado", "obrigada", "novo", "nova", "tudo", "todos", "sobre",
                ),
            trigrams =
                setOf(
                    " de", "de ", "que", "ão ", "os ", "as ", "ent", "com", "par", "ara",
                    "est", "ção", "açã", "do ", "da ", " do", " da", " um", "uma", " na",
                    " no", "não", " nã", "es ", "em ", "por", "or ", "to ", "ra ", "nte",
                ),
        ),
        LanguageProfile(
            code = "it",
            stopwords =
                setOf(
                    "il", "lo", "la", "i", "gli", "le", "un", "uno", "una", "di", "del", "dello",
                    "della", "dei", "degli", "delle", "a", "al", "allo", "alla", "da", "dal",
                    "in", "nel", "nella", "con", "su", "sul", "sulla", "per", "tra", "fra",
                    "e", "o", "ma", "che", "chi", "cui", "non", "più", "come", "sono", "sei",
                    "siamo", "è", "era", "essere", "avere", "ho", "ha", "hanno", "anche",
                    "questo", "questa", "questi", "queste", "quello", "quella", "tutto",
                    "tutti", "molto", "bene", "ciao", "grazie", "nuovo", "nuova", "perché",
                ),
            trigrams =
                setOf(
                    " di", "di ", " la", "la ", " il", "il ", "che", "he ", "to ", "re ",
                    "le ", "no ", "ell", "lla", "del", "per", "er ", "con", "ent", "ion",
                    "zio", "one", "ne ", "tti", "sto", "sta", "est", " ch", " un", "una",
                ),
        ),
        LanguageProfile(
            code = "nl",
            stopwords =
                setOf(
                    "de", "het", "een", "en", "van", "in", "is", "dat", "op", "te", "zijn",
                    "voor", "met", "als", "aan", "er", "maar", "om", "ook", "naar", "dan",
                    "uit", "bij", "nog", "wel", "niet", "geen", "ik", "je", "jij", "hij",
                    "zij", "we", "wij", "ze", "jullie", "dit", "die", "deze", "wat", "wie",
                    "waar", "hoe", "zo", "kan", "zal", "zou", "heb", "hebt", "heeft", "hebben",
                    "wordt", "worden", "was", "waren", "meer", "veel", "goed", "hallo",
                    "bedankt", "nieuw", "nieuwe", "over", "onder", "door", "tussen",
                ),
            trigrams =
                setOf(
                    " de", "de ", "en ", "et ", "het", "van", "an ", "een", "ee ", "ing",
                    "ij ", "ijk", "lij", "oor", "voo", "ver", "er ", "ge ", "dt ", "dat",
                    "at ", " op", "op ", " he", " va", " ee", "sch", "aan", "nie", "met",
                ),
        ),
        LanguageProfile(
            code = "vi",
            stopwords =
                setOf(
                    "và", "của", "là", "có", "trong", "cho", "với", "này", "đã", "không",
                    "được", "các", "một", "những", "người", "cũng", "khi", "như", "từ",
                    "về", "nhưng", "để", "rất", "bạn", "tôi", "mình", "chúng", "anh", "em",
                    "chị", "làm", "nếu", "thì", "vào", "ra", "trên", "dưới", "nên", "vì",
                    "đang", "sẽ", "vẫn", "nhiều", "đó", "đây", "nào", "sao", "gì", "ai",
                    "xin", "chào", "cảm", "ơn", "mới", "hôm", "nay",
                ),
            trigrams =
                setOf(
                    "ng ", "nh ", "ch ", "của", " củ", "ủa ", "khô", "hôn", "ông", "ngư",
                    "ười", "nhữ", "hữn", "ữn ", "đượ", "ược", "tro", "ron", "ong", "một",
                    "này", "cho", " ch", "với", "và ", "là ", "có ", "đã ", "các", "trê",
                ),
        ),
        LanguageProfile(
            code = "id",
            stopwords =
                setOf(
                    "yang", "dan", "di", "ke", "dari", "ini", "itu", "untuk", "dengan", "pada",
                    "adalah", "tidak", "akan", "juga", "bisa", "ada", "dalam", "saya", "aku",
                    "kamu", "kita", "kami", "mereka", "dia", "sudah", "belum", "karena",
                    "atau", "tapi", "tetapi", "namun", "oleh", "sebagai", "lebih", "sangat",
                    "seperti", "hanya", "masih", "dapat", "harus", "lagi", "apa", "siapa",
                    "bagaimana", "dimana", "halo", "terima", "kasih", "baru", "semua", "jadi",
                    "buat", "banyak", "baik",
                ),
            trigrams =
                setOf(
                    "ng ", "yan", "ang", "dan", "an ", " di", "di ", "kan", "men", "ber",
                    "ter", "per", "den", "eng", "nga", "gan", "ada", "dal", "ala", "lah",
                    "ini", "itu", "unt", "ntu", "tuk", "dar", "ari", "tid", "ida", "dak",
                ),
        ),
        LanguageProfile(
            code = "tr",
            stopwords =
                setOf(
                    "ve", "bir", "bu", "da", "de", "için", "ile", "olarak", "gibi", "daha",
                    "çok", "en", "ne", "ama", "fakat", "ancak", "veya", "ya", "hem", "ise",
                    "olan", "oldu", "var", "yok", "ben", "sen", "biz", "siz", "onlar",
                    "şu", "bunu", "bunun", "kadar", "sonra", "önce", "şimdi", "her", "hiç",
                    "değil", "mı", "mi", "mu", "mü", "nasıl", "neden", "merhaba", "teşekkür",
                    "yeni", "güzel", "bugün", "iyi",
                ),
            trigrams =
                setOf(
                    "lar", "ler", "ar ", "er ", "bir", "ir ", "içi", "çin", "in ", "ile",
                    "le ", "ve ", " ve", " bu", "bu ", "da ", "de ", "yor", "iyo", "or ",
                    "ığı", "iği", "ını", "ini", "ara", "ere", "ola", "ol ", "çok", "dah",
                ),
        ),
        LanguageProfile(
            code = "pl",
            stopwords =
                setOf(
                    "i", "w", "na", "z", "do", "nie", "się", "że", "to", "jest", "są", "był",
                    "być", "oraz", "ale", "lub", "czy", "jak", "jako", "tak", "też", "tylko",
                    "bardzo", "już", "jeszcze", "dla", "od", "po", "przez", "przy", "przed",
                    "za", "ze", "bez", "ten", "ta", "te", "tego", "tej", "tym", "który",
                    "która", "które", "wszystko", "wszyscy", "można", "będzie", "cześć",
                    "dziękuję", "nowy", "nowa", "nowe", "dzisiaj", "mam", "mamy",
                ),
            trigrams =
                setOf(
                    "ie ", "ni ", "nie", "się", "ię ", "prz", "rze", "cze", "sze", "jes",
                    "est", "st ", " na", "na ", " do", "do ", "owa", "wie", "owi", "dzi",
                    "ści", "cie", "ego", "go ", "ych", "ch ", "ami", "mi ", "ków", " z ",
                ),
        ),
        LanguageProfile(
            code = "sv",
            stopwords =
                setOf(
                    "och", "i", "att", "det", "som", "en", "ett", "på", "är", "av", "för",
                    "med", "till", "den", "har", "de", "inte", "om", "men", "så", "kan",
                    "var", "vid", "från", "eller", "här", "där", "jag", "du", "han", "hon",
                    "vi", "ni", "dem", "sig", "sin", "sitt", "mina", "vara", "blir", "blev",
                    "skulle", "mycket", "mer", "alla", "allt", "bara", "när", "hur", "vad",
                    "hej", "tack", "ny", "nytt", "nya", "idag", "projekt",
                ),
            trigrams =
                setOf(
                    "och", "ch ", "att", "tt ", "det", "et ", "för", "ör ", "som", "om ",
                    "ing", "ng ", "nde", "de ", "en ", "er ", "ar ", "an ", "ill", "til",
                    "med", "ed ", "int", "nte", "har", " på", "på ", "är ", " är", " av",
                ),
        ),
        LanguageProfile(
            code = "no",
            stopwords =
                setOf(
                    "og", "i", "det", "som", "en", "et", "ei", "på", "er", "av", "for",
                    "med", "til", "den", "har", "de", "ikke", "om", "men", "så", "kan",
                    "var", "ved", "fra", "eller", "her", "der", "jeg", "du", "han", "hun",
                    "vi", "dere", "dem", "seg", "sin", "sitt", "mitt", "være", "blir", "ble",
                    "skulle", "mye", "mer", "alle", "alt", "bare", "når", "hvordan", "hva",
                    "hei", "takk", "ny", "nytt", "nye", "dag", "veldig",
                ),
            trigrams =
                setOf(
                    " og", "og ", "det", "et ", "for", "or ", "som", "om ", "ikk", "kke",
                    "ke ", "til", "il ", "med", "ed ", "er ", "en ", "ing", "ng ", "het",
                    "nde", "de ", "hva", "hvo", "vor", " på", "på ", " er", " av", "fra",
                ),
        ),
        LanguageProfile(
            code = "da",
            stopwords =
                setOf(
                    "og", "i", "det", "som", "en", "et", "på", "er", "af", "for", "med",
                    "til", "den", "har", "de", "ikke", "om", "men", "så", "kan", "var",
                    "ved", "fra", "eller", "her", "der", "jeg", "du", "han", "hun", "vi",
                    "jer", "dem", "sig", "sin", "sit", "være", "bliver", "blev", "skulle",
                    "meget", "mere", "alle", "alt", "bare", "når", "hvordan", "hvad",
                    "hej", "tak", "ny", "nyt", "nye", "dag", "også", "noget",
                ),
            trigrams =
                setOf(
                    " og", "og ", "det", "et ", "for", "or ", "som", "om ", "ikk", "kke",
                    "ke ", "til", "il ", "med", "ed ", "er ", "en ", "ing", "ng ", " af",
                    "af ", "hva", "vad", "ogs", "gså", "så ", " på", "på ", "ede", "de ",
                ),
        ),
        LanguageProfile(
            code = "fi",
            stopwords =
                setOf(
                    "ja", "on", "ei", "se", "että", "hän", "mutta", "niin", "oli", "ovat",
                    "kun", "vain", "myös", "tai", "sen", "tämä", "nämä", "tuo", "minä",
                    "sinä", "me", "te", "he", "en", "et", "emme", "ette", "eivät", "nyt",
                    "siis", "kanssa", "mukaan", "koska", "vaan", "vielä", "aina", "hyvin",
                    "paljon", "kaikki", "mitä", "kuka", "missä", "moi", "hei", "kiitos",
                    "uusi", "uuden", "tänään",
                ),
            trigrams =
                setOf(
                    " ja", "ja ", " on", "on ", "ett", "ttä", "tä ", "een", "en ", "aan",
                    "an ", "ssä", "sä ", "lla", "llä", "sta", "stä", "ise", "sen", "nen",
                    "iin", "in ", "ist", "sti", "isi", "ksi", "si ", "hei", "kii", "ito",
                ),
        ),
        LanguageProfile(
            code = "cs",
            stopwords =
                setOf(
                    "a", "v", "se", "na", "je", "to", "s", "z", "do", "o", "k", "i", "že",
                    "ale", "jak", "jako", "nebo", "jsou", "byl", "byla", "bylo", "být",
                    "jsme", "jste", "pro", "od", "po", "při", "před", "za", "bez", "není",
                    "tak", "také", "už", "ještě", "jen", "velmi", "tento", "tato", "toto",
                    "který", "která", "které", "vše", "všichni", "když", "kde", "co",
                    "kdo", "ahoj", "děkuji", "nový", "nová", "nové", "dnes",
                ),
            trigrams =
                setOf(
                    " je", "je ", " na", "na ", " se", "se ", " že", "že ", "pro", " př",
                    "pře", "ení", "ní ", "ová", "ání", "stí", "ých", "ch ", "ého", "ho ",
                    "jsm", "sme", "jso", "sou", "ou ", "by ", "byl", "dne", "nes", "kdy",
                ),
        ),
        LanguageProfile(
            code = "ro",
            stopwords =
                setOf(
                    "și", "în", "de", "la", "o", "un", "cu", "pe", "nu", "din", "ca", "că",
                    "care", "este", "sunt", "fost", "fi", "pentru", "dar", "sau", "mai",
                    "foarte", "tot", "toate", "acest", "această", "aceste", "el", "ea",
                    "ei", "ele", "eu", "tu", "noi", "voi", "mi", "ți", "se", "ne", "le",
                    "îl", "îi", "am", "ai", "are", "avem", "aveți", "au", "aici", "acum",
                    "când", "unde", "cum", "ce", "cine", "salut", "mulțumesc", "nou", "nouă",
                ),
            trigrams =
                setOf(
                    " și", "și ", " în", "în ", " de", "de ", "est", "ste", "te ", "ent",
                    "ntr", "tru", "pen", "are", "re ", "ea ", "ul ", "lor", "or ", "iun",
                    "une", "căr", "ări", "ții", "ați", "că ", " că", " cu", "cu ", "din",
                ),
        ),
        LanguageProfile(
            code = "ca",
            stopwords =
                setOf(
                    "el", "la", "els", "les", "un", "una", "uns", "unes", "del", "dels",
                    "al", "als", "i", "o", "que", "en", "amb", "per", "de", "a", "no",
                    "es", "és", "són", "va", "van", "ser", "estar", "està", "han", "ha",
                    "com", "més", "molt", "però", "també", "tot", "tots", "tota", "totes",
                    "aquest", "aquesta", "aquests", "aquestes", "quan", "on", "qui", "què",
                    "hola", "gràcies", "nou", "nova", "avui", "aquí", "entre", "sobre",
                ),
            trigrams =
                setOf(
                    " de", "de ", " la", "la ", " el", "el ", "que", "ue ", "amb", "mb ",
                    "per", "er ", "est", "sta", "aci", "ció", "ió ", "ent", "nt ", "ts ",
                    "les", "els", "del", "una", " un", " en", " no", "és ", "són", "aig",
                ),
        ),
        LanguageProfile(
            code = "hu",
            stopwords =
                setOf(
                    "a", "az", "és", "hogy", "egy", "nem", "is", "de", "vagy", "van", "volt",
                    "lesz", "mint", "már", "még", "csak", "nagyon", "ez", "ezt", "azt",
                    "itt", "ott", "ki", "mi", "ami", "aki", "akik", "amely", "mert", "ha",
                    "akkor", "szerint", "között", "után", "előtt", "alatt", "felett", "ellen",
                    "én", "te", "ő", "mi", "ti", "ők", "nekem", "neked", "neki", "minden",
                    "sem", "szia", "köszönöm", "új", "ma", "igen", "kell", "lehet",
                ),
            trigrams =
                setOf(
                    " az", "az ", " és", "és ", "hog", "ogy", "gy ", "egy", "nem", "em ",
                    "van", "vol", "olt", "sz ", "szt", "meg", "már", "ség", "ság", "nak",
                    "nek", "ben", "ban", "val", "vel", "tte", "tta", "ett", "att", " kö",
                ),
        ),
    )

private fun buildWeightedIndex(
    profiles: List<LanguageProfile>,
    baseWeight: Double,
    extract: (LanguageProfile) -> Set<String>,
): Map<String, Double> =
    buildMap {
        val docFreq = mutableMapOf<String, Int>()
        for (profile in profiles) {
            for (item in extract(profile)) {
                docFreq[item] = (docFreq[item] ?: 0) + 1
            }
        }
        for ((item, df) in docFreq) {
            put(item, baseWeight / sqrt(df.toDouble()))
        }
    }

private val LATIN_STOPWORD_WEIGHTS: Map<String, Double> =
    buildWeightedIndex(LATIN_PROFILES, baseWeight = 2.5) { it.stopwords }

private val LATIN_TRIGRAM_WEIGHTS: Map<String, Double> =
    buildWeightedIndex(LATIN_PROFILES, baseWeight = 0.45) { it.trigrams }

private val CYRILLIC_PROFILES: List<LanguageProfile> =
    listOf(
        LanguageProfile(
            code = "ru",
            stopwords =
                setOf(
                    "и", "в", "не", "на", "я", "что", "с", "он", "как", "это", "по", "но", "из", "у",
                    "к", "за", "от", "для", "о", "же", "все", "всё", "так", "его", "она", "они", "мы",
                    "вы", "был", "была", "было", "были", "есть", "будет", "будут", "очень", "просто",
                    "только", "еще", "ещё", "уже", "если", "когда", "здесь", "там", "чтобы", "потому",
                    "через", "после", "перед", "между", "который", "которая", "которые", "новый",
                    "новая", "новое", "новые", "привет", "твои", "дела", "сегодня", "спасибо",
                    "пожалуйста", "можно", "нужно", "этого", "этом", "этой", "эту", "эти", "наш",
                ),
            trigrams =
                setOf(
                    " не", "не ", " на", "на ", " по", "по ", "то ", "что", "это", "ого", "ени", "ние",
                    "ост", "ств", "про", "при", "как", "оль", "его", "она", "они", "ать", "ять", "еть",
                    "ова", "ный", "ная", "ное", "ные", "ся ", "ть ", "ий ", "ый ", "ой ", "ей ", "ом ",
                ),
        ),
        LanguageProfile(
            code = "bg",
            stopwords =
                setOf(
                    "и", "в", "на", "да", "не", "се", "за", "е", "са", "от", "с", "по", "че", "това",
                    "като", "ще", "съм", "си", "сме", "сте", "беше", "бъде", "или", "но", "ако",
                    "когато", "където", "който", "която", "което", "които", "също", "много", "само",
                    "вече", "още", "тук", "там", "този", "тази", "тези", "нова", "нов", "ново", "нови",
                    "през", "след", "пред", "между", "със", "без", "при", "здравей", "благодаря",
                    "моля", "днес", "какво", "защо", "искам", "може", "има", "няма", "те", "ние", "вие",
                    "той", "тя", "то", "него", "нея", "тях", "моя", "твоя", "нашия", "публикация",
                ),
            trigrams =
                setOf(
                    " на", "на ", " за", "за ", " от", "от ", " да", "да ", " се", "се ", " е ", " са",
                    "са ", "тов", "ова", "ата", "ите", "ото", "ете", "ция", "ия ", "ще ", " ще", "като",
                    "съм", "същ", "бъл", "много", "пре", "сле", "кой", "коя", "кое", "кои", "таз", "тоз",
                ),
        ),
        LanguageProfile(
            code = "uk",
            stopwords =
                setOf(
                    "і", "в", "у", "на", "не", "що", "з", "до", "та", "як", "це", "за", "від", "про",
                    "але", "для", "він", "вона", "вони", "ми", "ви", "був", "була", "було", "були",
                    "буде", "дуже", "просто", "тільки", "ще", "вже", "якщо", "коли", "тут", "там",
                    "щоб", "тому", "через", "після", "перед", "між", "який", "яка", "яке", "які",
                    "новий", "нова", "нове", "нові", "привіт", "твої", "справи", "сьогодні", "дякую",
                    "будь", "ласка", "можна", "потрібно", "цього", "цьому", "цій", "цю", "ці", "також",
                ),
            trigrams =
                setOf(
                    " на", "на ", " не", "не ", " що", "що ", " це", "це ", " та", "та ", " до", "до ",
                    " від", "від", " про", "про", " для", "для", " ого", "ого", " ння", "ння", "енн",
                    "ськ", "кий", "ати", "ити", "тися", "ся ", "ти ", "ний", "на ", "не ", "ні ", "ій ",
                ),
        ),
        LanguageProfile(
            code = "sr",
            stopwords =
                setOf(
                    "и", "у", "је", "да", "на", "се", "не", "за", "са", "од", "су", "као", "што", "али",
                    "или", "ако", "када", "где", "који", "која", "које", "ово", "ова", "ове", "тај",
                    "та", "то", "био", "била", "било", "били", "ће", "сам", "си", "смо", "сте", "веома",
                    "само", "већ", "још", "овде", "тамо", "јер", "кроз", "после", "пре", "између",
                    "нови", "нова", "ново", "нове", "здраво", "хвала", "молим", "данас", "како",
                    "зашто", "може", "има", "нема", "они", "ми", "ви", "он", "она", "оно", "такође",
                ),
            trigrams =
                setOf(
                    " је", "је ", " да", "да ", " на", "на ", " се", "се ", " за", "за ", " од", "од ",
                    " су", "су ", "ово", "ова", "кој", "што", "али", "или", "ако", "кад", "ија", "ије",
                    "ост", "ств", "про", "при", "как", "дан", "ана", "нас", "ити", "ати", "них", "ним",
                ),
        ),
        LanguageProfile(
            code = "be",
            stopwords =
                setOf(
                    "і", "ў", "у", "на", "не", "што", "з", "да", "як", "гэта", "за", "ад", "пра", "але",
                    "для", "ён", "яна", "яны", "мы", "вы", "быў", "была", "было", "былі", "будзе",
                    "вельмі", "проста", "толькі", "яшчэ", "ужо", "калі", "тут", "там", "каб", "таму",
                    "праз", "пасля", "перад", "паміж", "які", "якая", "якое", "якія", "новы", "новая",
                    "новае", "новыя", "прывітанне", "дзякуй", "калі", "ласка", "можна", "трэба", "таксама",
                ),
            trigrams =
                setOf(
                    " на", "на ", " не", "не ", " што", "што", " да", "да ", " ад", "ад ", " пра", "пра",
                    " для", "для", "гэт", "эта", "ага", "енн", "нне", "скi", "скі", "аць", "іць", "ыць",
                    "цца", "ць ", "ны ", "ная", "нае", "ныя", "вель", "толь", "яшч", "памі", "такса",
                ),
        ),
    )

private val CYRILLIC_STOPWORD_WEIGHTS: Map<String, Double> =
    buildWeightedIndex(CYRILLIC_PROFILES, baseWeight = 2.5) { it.stopwords }

private val CYRILLIC_TRIGRAM_WEIGHTS: Map<String, Double> =
    buildWeightedIndex(CYRILLIC_PROFILES, baseWeight = 0.45) { it.trigrams }

private val CYRILLIC_CHAR_WEIGHTS: Map<Char, Map<String, Double>> =
    mapOf(
        'ы' to mapOf("ru" to 0.9, "be" to 0.9),
        'э' to mapOf("ru" to 0.9, "be" to 0.9),
        'ё' to mapOf("ru" to 0.9, "be" to 0.9),
        'і' to mapOf("uk" to 0.9, "be" to 0.9),
        'ј' to mapOf("sr" to 1.4),
        'љ' to mapOf("sr" to 1.4),
        'њ' to mapOf("sr" to 1.4),
        'џ' to mapOf("sr" to 1.4),
        'ъ' to mapOf("bg" to 0.4),
    )

private val ARABIC_PROFILES: List<LanguageProfile> =
    listOf(
        LanguageProfile(
            code = "ar",
            stopwords =
                setOf(
                    "في", "من", "على", "إلى", "عن", "مع", "هذا", "هذه", "ذلك", "تلك", "التي", "الذي",
                    "الذين", "ما", "لا", "نعم", "هو", "هي", "هم", "نحن", "أنت", "أنا", "كان", "كانت",
                    "يكون", "ليس", "كل", "بعد", "قبل", "بين", "حتى", "إذا", "لكن", "أو", "ثم", "قد",
                    "كيف", "مرحبا", "حالك", "اليوم", "شكرا", "جديد", "جديدة", "المشروع", "تحديث", "جدا",
                ),
            trigrams =
                setOf(
                    " ال", "ال", " في", "في ", " من", "من ", " عل", "على", " إلى", "هذا", "هذه", "الت",
                    "لتي", "لذي", "ية ", "ات ", "ون ", "ين ", "كم ", "هم ", "ها ", "كيف", "مرح", "الي",
                ),
        ),
        LanguageProfile(
            code = "fa",
            stopwords =
                setOf(
                    "در", "به", "از", "که", "را", "با", "این", "آن", "است", "هست", "بود", "شد", "می",
                    "شود", "برای", "تا", "بر", "یا", "اما", "اگر", "هم", "نیز", "ما", "شما", "من", "او",
                    "آنها", "خود", "یک", "دو", "همه", "بسیار", "خیلی", "فقط", "دیگر", "چطور", "امروز",
                    "حال", "ممنون", "سپاس", "جدید", "پروژه", "نیست", "باید", "دارد", "دارم",
                ),
            trigrams =
                setOf(
                    " در", "در ", " به", "به ", " از", "از ", " که", "که ", " را", "را ", " با", "با ",
                    " این", "این", " است", "است", " می", "شود", "برای", "شما", "چطو", "طور", "امرو", "روز",
                ),
        ),
        LanguageProfile(
            code = "ur",
            stopwords =
                setOf(
                    "کا", "کی", "کے", "میں", "سے", "کو", "پر", "نے", "ہے", "ہیں", "تھا", "تھی", "تھے",
                    "ہو", "ہوا", "ہوئی", "اور", "یا", "لیکن", "اگر", "تو", "بھی", "یہ", "وہ", "جو", "اس",
                    "ان", "ہم", "آپ", "تم", "میں", "مجھے", "آج", "کل", "کیسا", "کیسے", "رہا", "رہی",
                    "رہے", "نہیں", "جی", "شکریہ", "نیا", "نئی", "دن", "بہت", "صرف", "اب", "پھر", "گزر",
                ),
            trigrams =
                setOf(
                    " کا", "کا ", " کی", "کی ", " کے", "کے ", " می", "میں", " سے", "سے ", " کو", "کو ",
                    " پر", "پر ", " ہے", "ہے ", " ہی", "ہیں", " اور", "اور", " رہ", "رہا", " نہیں", "آپ ",
                ),
        ),
    )

private val ARABIC_STOPWORD_WEIGHTS: Map<String, Double> =
    buildWeightedIndex(ARABIC_PROFILES, baseWeight = 2.5) { it.stopwords }

private val ARABIC_TRIGRAM_WEIGHTS: Map<String, Double> =
    buildWeightedIndex(ARABIC_PROFILES, baseWeight = 0.45) { it.trigrams }

private val ARABIC_CHAR_WEIGHTS: Map<Char, Map<String, Double>> =
    mapOf(
        'ة' to mapOf("ar" to 1.4),
        '\u064A' to mapOf("ar" to 1.0),
        '\u0643' to mapOf("ar" to 1.0),
        'پ' to mapOf("fa" to 0.9, "ur" to 0.9),
        'چ' to mapOf("fa" to 0.9, "ur" to 0.9),
        'ژ' to mapOf("fa" to 1.2, "ur" to 0.6),
        'گ' to mapOf("fa" to 0.9, "ur" to 0.9),
        '\u06CC' to mapOf("fa" to 0.8, "ur" to 0.8),
        '\u06A9' to mapOf("fa" to 0.8, "ur" to 0.8),
    )

private val DEVANAGARI_PROFILES: List<LanguageProfile> =
    listOf(
        LanguageProfile(
            code = "hi",
            stopwords =
                setOf(
                    "है", "हैं", "था", "थी", "थे", "हो", "हुआ", "हुई", "और", "या", "लेकिन", "पर",
                    "में", "से", "को", "का", "की", "के", "ने", "यह", "वह", "जो", "इस", "उस", "हम",
                    "आप", "तुम", "मैं", "मेरा", "मेरी", "उनका", "नहीं", "भी", "ही", "तो", "अगर",
                    "जब", "कैसे", "क्या", "क्यों", "कहाँ", "आज", "कल", "बहुत", "नया", "नई", "करना",
                    "करते", "सकता", "सकते", "लिए", "साथ", "बाद", "पहले", "धन्यवाद", "कृपया",
                ),
            trigrams =
                setOf(
                    " है", "है ", " हैं", "हैं", " में", "में", " के", "के ", " की", "की ", " का", "का ",
                    " से", "से ", " को", "को ", " और", "और ", " यह", "यह ", " आप", "आप ", "नही", "हीं",
                    "कैसे", "बहुत", "लिए", "साथ", "करत", "सकत", "प्र", "नमस",
                ),
        ),
        LanguageProfile(
            code = "mr",
            stopwords =
                setOf(
                    "आहे", "आहेत", "होते", "होता", "होती", "आणि", "किंवा", "पण", "परंतु", "मध्ये",
                    "पासून", "साठी", "कडे", "वर", "खाली", "हे", "हा", "ही", "ते", "तो", "ती", "या",
                    "त्या", "आम्ही", "तुम्ही", "मी", "तुझा", "माझा", "त्यांचा", "नाही", "नाहीत",
                    "सुद्धा", "देखील", "जर", "जेव्हा", "कसे", "कसा", "कशी", "काय", "का", "कुठे",
                    "आहात", "नमस्कार", "मराठी", "खूप", "नवीन", "करणे", "करून", "झाले", "आले", "सुंदर",
                ),
            trigrams =
                setOf(
                    " आह", "आहे", "हे ", "हेत", " आणी", "आणि", " पण", "पण ", " हे", "हे ", " या", "या ",
                    " त्य", "त्या", "तुम", "म्ही", "नाह", "ाही", "साठ", "ाठी", "मध्", "ध्ये", "कसे",
                    "आहा", "हात", "नमस", "स्का", "मरा", "राठ", "ाठी", "करू",
                ),
        ),
        LanguageProfile(
            code = "ne",
            stopwords =
                setOf(
                    "छ", "छन्", "छु", "छौ", "थियो", "थिए", "थिएन", "र", "वा", "तर", "पनि", "मा",
                    "बाट", "को", "का", "की", "ले", "लाई", "यो", "त्यो", "यी", "ती", "हामी", "तपाईं",
                    "तिमी", "म", "मेरो", "हाम्रो", "उनी", "उनको", "हो", "होइन", "छैन", "यदि", "जब",
                    "कस्तो", "के", "किन", "कहाँ", "हुनुहुन्छ", "हुन्छ", "गर्न", "गरेको", "लागि",
                    "नेपाली", "राम्रो", "धेरै", "नयाँ", "भने", "अनि", "संग", "पछि", "पहिले", "गर्नु",
                ),
            trigrams =
                setOf(
                    " छ ", "छन्", "थिय", "ियो", " तर", "तर ", " पनि", "पनि", " बा", "बाट", " लाई",
                    "लाई", " यो", "यो ", " त्यो", "त्यो", "तपा", "पाई", "कस्", "स्तो", "हुन", "नुह",
                    "न्छ", "छैन", "होइ", "नेप", "पाली", "राम", "म्रो", "लाग", "ागि", "नया",
                ),
        ),
    )

private val DEVANAGARI_STOPWORD_WEIGHTS: Map<String, Double> =
    buildWeightedIndex(DEVANAGARI_PROFILES, baseWeight = 2.5) { it.stopwords }

private val DEVANAGARI_TRIGRAM_WEIGHTS: Map<String, Double> =
    buildWeightedIndex(DEVANAGARI_PROFILES, baseWeight = 0.45) { it.trigrams }

private val DEVANAGARI_CHAR_WEIGHTS: Map<Char, Map<String, Double>> =
    mapOf(
        '\u0933' to mapOf("mr" to 2.2),
    )

private val DIACRITIC_WEIGHTS: Map<Char, Map<String, Double>> =
    mapOf(
        'ß' to mapOf("de" to 2.2),
        'ñ' to mapOf("es" to 2.0),
        '¿' to mapOf("es" to 2.0),
        '¡' to mapOf("es" to 2.0),
        'ã' to mapOf("pt" to 1.8),
        'õ' to mapOf("pt" to 1.8),
        'ğ' to mapOf("tr" to 2.2),
        'ı' to mapOf("tr" to 2.2),
        'ş' to mapOf("tr" to 2.2),
        'ł' to mapOf("pl" to 2.2),
        'ą' to mapOf("pl" to 2.0),
        'ć' to mapOf("pl" to 1.8),
        'ę' to mapOf("pl" to 2.0),
        'ń' to mapOf("pl" to 2.0),
        'ś' to mapOf("pl" to 2.0),
        'ź' to mapOf("pl" to 2.0),
        'ż' to mapOf("pl" to 2.2),
        'ř' to mapOf("cs" to 2.2),
        'ě' to mapOf("cs" to 2.2),
        'ů' to mapOf("cs" to 2.2),
        'ď' to mapOf("cs" to 1.8),
        'ť' to mapOf("cs" to 1.8),
        'ň' to mapOf("cs" to 1.8),
        'č' to mapOf("cs" to 1.5),
        'š' to mapOf("cs" to 1.5),
        'ž' to mapOf("cs" to 1.5),
        'ő' to mapOf("hu" to 2.2),
        'ű' to mapOf("hu" to 2.2),
        'ș' to mapOf("ro" to 2.2),
        'ț' to mapOf("ro" to 2.2),
        'ă' to mapOf("ro" to 1.3, "vi" to 1.3),
        'đ' to mapOf("vi" to 2.2),
        'ơ' to mapOf("vi" to 2.2),
        'ư' to mapOf("vi" to 2.2),
        'å' to mapOf("sv" to 1.0, "no" to 1.0, "da" to 1.0),
        'æ' to mapOf("no" to 1.4, "da" to 1.4),
        'ø' to mapOf("no" to 1.4, "da" to 1.4),
        'ä' to mapOf("de" to 0.9, "fi" to 0.9, "sv" to 0.9),
        'ö' to mapOf("de" to 0.8, "fi" to 0.8, "sv" to 0.8, "tr" to 0.8, "hu" to 0.8),
        'ü' to mapOf("de" to 0.9, "tr" to 0.9, "hu" to 0.9),
        'ç' to mapOf("fr" to 0.9, "pt" to 0.9, "ca" to 0.9, "tr" to 0.9),
        'à' to mapOf("fr" to 0.7, "it" to 0.7, "ca" to 0.7, "vi" to 0.4),
        'è' to mapOf("fr" to 0.8, "it" to 0.8, "ca" to 0.8, "vi" to 0.4),
        'é' to mapOf("fr" to 0.5, "es" to 0.5, "pt" to 0.5, "hu" to 0.5, "cs" to 0.5, "ca" to 0.5, "vi" to 0.4),
        'ê' to mapOf("fr" to 0.9, "pt" to 0.9, "vi" to 0.6),
        'î' to mapOf("fr" to 0.9, "ro" to 1.2),
        'ô' to mapOf("fr" to 0.9, "pt" to 0.9, "vi" to 0.6),
        'û' to mapOf("fr" to 1.0),
        'ó' to mapOf("es" to 0.6, "pl" to 0.6, "hu" to 0.6, "pt" to 0.4, "cs" to 0.4),
        'í' to mapOf("es" to 0.6, "pt" to 0.5, "hu" to 0.6, "cs" to 0.6, "ca" to 0.5),
        'ú' to mapOf("es" to 0.6, "pt" to 0.5, "hu" to 0.6, "cs" to 0.6, "ca" to 0.5),
        'á' to mapOf("es" to 0.6, "pt" to 0.5, "hu" to 0.6, "cs" to 0.6, "vi" to 0.4),
        'ỳ' to mapOf("vi" to 2.0),
        'ỷ' to mapOf("vi" to 2.0),
        'ỹ' to mapOf("vi" to 2.0),
        'ỵ' to mapOf("vi" to 2.0),
        'ả' to mapOf("vi" to 2.0),
        'ạ' to mapOf("vi" to 2.0),
        'ấ' to mapOf("vi" to 2.2),
        'ầ' to mapOf("vi" to 2.2),
        'ẩ' to mapOf("vi" to 2.2),
        'ẫ' to mapOf("vi" to 2.2),
        'ậ' to mapOf("vi" to 2.2),
        'ắ' to mapOf("vi" to 2.2),
        'ằ' to mapOf("vi" to 2.2),
        'ẳ' to mapOf("vi" to 2.2),
        'ẵ' to mapOf("vi" to 2.2),
        'ặ' to mapOf("vi" to 2.2),
        'ế' to mapOf("vi" to 2.2),
        'ề' to mapOf("vi" to 2.2),
        'ể' to mapOf("vi" to 2.2),
        'ễ' to mapOf("vi" to 2.2),
        'ệ' to mapOf("vi" to 2.2),
        'ố' to mapOf("vi" to 2.2),
        'ồ' to mapOf("vi" to 2.2),
        'ổ' to mapOf("vi" to 2.2),
        'ỗ' to mapOf("vi" to 2.2),
        'ộ' to mapOf("vi" to 2.2),
        'ớ' to mapOf("vi" to 2.2),
        'ờ' to mapOf("vi" to 2.2),
        'ở' to mapOf("vi" to 2.2),
        'ỡ' to mapOf("vi" to 2.2),
        'ợ' to mapOf("vi" to 2.2),
        'ứ' to mapOf("vi" to 2.2),
        'ừ' to mapOf("vi" to 2.2),
        'ử' to mapOf("vi" to 2.2),
        'ữ' to mapOf("vi" to 2.2),
        'ự' to mapOf("vi" to 2.2),
    )

private fun detectLatinLanguage(cleanedText: String): String? =
    scoreLanguageProfiles(
        cleanedText = cleanedText,
        minLetters = MIN_LATIN_LETTERS,
        profiles = LATIN_PROFILES,
        stopwordWeights = LATIN_STOPWORD_WEIGHTS,
        trigramWeights = LATIN_TRIGRAM_WEIGHTS,
        charWeights = DIACRITIC_WEIGHTS,
    )

private fun detectCyrillicPlatformLanguage(cleanedText: String): String? {
    detectByScript(cleanedText, TextScript.Cyrillic)?.let { return it }
    return scoreLanguageProfiles(
        cleanedText = cleanedText,
        minLetters = MIN_MULTI_LANGUAGE_LETTERS,
        profiles = CYRILLIC_PROFILES,
        stopwordWeights = CYRILLIC_STOPWORD_WEIGHTS,
        trigramWeights = CYRILLIC_TRIGRAM_WEIGHTS,
        charWeights = CYRILLIC_CHAR_WEIGHTS,
        isEligible = { lower, code -> !hasIncompatibleCyrillicChars(lower, code) },
    )
}

private fun detectArabicPlatformLanguage(cleanedText: String): String? {
    detectByScript(cleanedText, TextScript.Arabic)?.let { return it }
    return scoreLanguageProfiles(
        cleanedText = cleanedText,
        minLetters = MIN_MULTI_LANGUAGE_LETTERS,
        profiles = ARABIC_PROFILES,
        stopwordWeights = ARABIC_STOPWORD_WEIGHTS,
        trigramWeights = ARABIC_TRIGRAM_WEIGHTS,
        charWeights = ARABIC_CHAR_WEIGHTS,
        isEligible = { lower, code -> !hasIncompatibleArabicChars(lower, code) },
    )
}

private fun detectDevanagariPlatformLanguage(cleanedText: String): String? =
    scoreLanguageProfiles(
        cleanedText = cleanedText,
        minLetters = MIN_MULTI_LANGUAGE_LETTERS,
        profiles = DEVANAGARI_PROFILES,
        stopwordWeights = DEVANAGARI_STOPWORD_WEIGHTS,
        trigramWeights = DEVANAGARI_TRIGRAM_WEIGHTS,
        charWeights = DEVANAGARI_CHAR_WEIGHTS,
        isEligible = { lower, code -> !hasIncompatibleDevanagariChars(lower, code) },
    )

private fun scoreLanguageProfiles(
    cleanedText: String,
    minLetters: Int,
    profiles: List<LanguageProfile>,
    stopwordWeights: Map<String, Double>,
    trigramWeights: Map<String, Double>,
    charWeights: Map<Char, Map<String, Double>>,
    isEligible: (lower: String, code: String) -> Boolean = { _, _ -> true },
): String? {
    val letterCount = cleanedText.count(Char::isLetter)
    if (letterCount < minLetters) {
        return null
    }
    val lower = cleanedText.lowercase()
    val eligible = BooleanArray(profiles.size) { index -> isEligible(lower, profiles[index].code) }
    val scores = DoubleArray(profiles.size)
    val indexByCode = profiles.withIndex().associate { (index, profile) -> profile.code to index }

    val wordCounts = mutableMapOf<String, Int>()
    for (token in lower.split(' ')) {
        if (token.isNotEmpty()) {
            wordCounts[token] = (wordCounts[token] ?: 0) + 1
        }
    }
    for ((word, rawCount) in wordCounts) {
        val weight = stopwordWeights[word] ?: continue
        val effectiveCount = rawCount.coerceAtMost(2)
        for (i in profiles.indices) {
            if (eligible[i] && word in profiles[i].stopwords) {
                scores[i] += weight * effectiveCount
            }
        }
    }

    for (ch in lower) {
        val boosts = charWeights[ch] ?: continue
        for ((code, boost) in boosts) {
            val idx = indexByCode[code] ?: continue
            if (eligible[idx]) {
                scores[idx] += boost
            }
        }
    }

    val padded = " $lower "
    val seenTrigrams = mutableMapOf<String, Int>()
    for (i in 0..padded.length - 3) {
        val trigram = padded.substring(i, i + 3)
        if (trigram in trigramWeights) {
            seenTrigrams[trigram] = (seenTrigrams[trigram] ?: 0) + 1
        }
    }
    for ((trigram, rawCount) in seenTrigrams) {
        val weight = trigramWeights[trigram] ?: continue
        val effectiveCount = rawCount.coerceAtMost(2)
        for (i in profiles.indices) {
            if (eligible[i] && trigram in profiles[i].trigrams) {
                scores[i] += weight * effectiveCount
            }
        }
    }

    var bestIndex = -1
    var bestScore = 0.0
    var secondScore = 0.0
    for (i in scores.indices) {
        if (!eligible[i]) continue
        val score = scores[i]
        if (score > bestScore) {
            secondScore = bestScore
            bestScore = score
            bestIndex = i
        } else if (score > secondScore) {
            secondScore = score
        }
    }

    if (bestIndex < 0 || bestScore < MIN_PROFILE_SCORE || bestScore - secondScore < MIN_PROFILE_MARGIN) {
        return null
    }
    return profiles[bestIndex].code
}
