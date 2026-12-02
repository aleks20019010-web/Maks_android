package com.maks.music.media

/**
 * Точная классификация жанров и подбор станций Яндекс Музыки.
 * Сравнение выполняется ТОЛЬКО по нормализованному тегу жанра трека (без случайных
 * подстрок из названия альбома) и с проверкой границ токенов, чтобы электроника/рэп/рок
 * не подмешивались в поп и наоборот.
 */
object GenreSimilarity {

    data class GenreBucket(
        val canonical: String,
        val aliases: List<String>,
        val neighbors: List<String>,
        val yandexSlugs: List<String>,
        val yandexRussianSlugs: List<String> = yandexSlugs,
        val yandexForeignSlugs: List<String> = yandexSlugs,
    )

    private val TOKEN_SPLIT_REGEX = Regex("""[,;/|&+\n\r]+""")
    private val WORD_SPLIT_REGEX = Regex("""[\s\-_]+""")

    private val buckets: List<GenreBucket> = listOf(
        GenreBucket(
            canonical = "pop",
            aliases = listOf(
                "pop", "ruspop", "russian pop", "europop", "dance-pop", "dance pop",
                "synthpop", "synth-pop", "electropop", "indie pop", "art pop", "dream pop",
                "teen pop", "latin pop", "k-pop", "kpop", "j-pop", "jpop", "top 40",
                "estrada", "rusestrada", "поп", "попса", "поп-музыка", "поп музыка",
                "русский поп", "русская поп", "эстрада", "русская эстрада", "синти-поп",
            ),
            neighbors = emptyList(),
            yandexSlugs = listOf("pop", "ruspop"),
            yandexRussianSlugs = listOf("ruspop", "rusestrada"),
            yandexForeignSlugs = listOf("pop"),
        ),
        GenreBucket(
            canonical = "electronic",
            aliases = listOf(
                "electronic", "electronics", "electro", "electronica", "edm", "edmgenre",
                "dnb", "drum and bass", "drum & bass", "jungle", "breakbeat",
                "house", "deep house", "tech house", "euro-house", "progressive house", "electro house",
                "techno", "minimal", "trance", "psytrance", "dubstep", "future bass", "idm", "rave",
                "big beat", "downtempo", "trip-hop", "synthwave", "retrowave", "darkwave",
                "hardstyle", "phonk", "drift phonk", "dance", "disco", "eurodance", "club", "club-house",
                "электроника", "электро", "электронная", "хаус", "техно", "транс", "дабстеп",
                "драм-н-бейс", "днб", "драм", "синтвейв", "ретровейв", "фонк", "танцевальная", "диско",
            ),
            neighbors = emptyList(),
            yandexSlugs = listOf("electronics", "electronic", "dance"),
            yandexRussianSlugs = listOf("electronics", "electronic", "dance"),
            yandexForeignSlugs = listOf("electronics", "electronic", "dance"),
        ),
        GenreBucket(
            canonical = "rap",
            aliases = listOf(
                "rap", "rusrap", "foreignrap", "hip-hop", "hip hop", "hiphop",
                "trap", "drill", "grime", "gangsta", "boom bap", "g-funk",
                "рэп", "реп", "рэпчик", "хип-хоп", "хип хоп", "трэп",
            ),
            neighbors = emptyList(),
            yandexSlugs = listOf("rap", "rusrap"),
            yandexRussianSlugs = listOf("rusrap"),
            yandexForeignSlugs = listOf("foreignrap", "rap"),
        ),
        GenreBucket(
            canonical = "rock",
            aliases = listOf(
                "rock", "rusrock", "classic rock", "hard rock", "hardrock", "soft rock",
                "alternative", "alternative rock", "alt rock", "alt-rock",
                "punk", "punk rock", "post-punk", "postpunk", "post-rock", "postrock",
                "grunge", "folkrock", "folk-rock", "folk rock", "garage rock", "art rock",
                "progressive rock", "psychedelic rock", "rock & roll", "ska", "britpop",
                "рок", "русский рок", "русрок", "панк", "пост-панк", "пост-рок",
                "гранж", "альтернатива", "фолк-рок", "ска",
            ),
            neighbors = listOf("indie"),
            yandexSlugs = listOf("rock", "rusrock", "alternative"),
            yandexRussianSlugs = listOf("rusrock"),
            yandexForeignSlugs = listOf("rock", "alternative"),
        ),
        GenreBucket(
            canonical = "metal",
            aliases = listOf(
                "metal", "heavy metal", "classicmetal", "epicmetal", "alternativemetal",
                "numetal", "nu-metal", "nu metal", "folkmetal", "thrash metal", "death metal",
                "black metal", "doom metal", "power metal", "metalcore", "hardcore",
                "posthardcore", "industrial", "метал", "металл", "тяжмет", "хардкор", "индастриал",
            ),
            neighbors = listOf("rock"),
            yandexSlugs = listOf("metal", "classicmetal", "alternativemetal"),
            yandexRussianSlugs = listOf("metal", "alternativemetal"),
            yandexForeignSlugs = listOf("metal", "classicmetal"),
        ),
        GenreBucket(
            canonical = "indie",
            aliases = listOf(
                "indie", "local-indie", "indie rock", "folk", "folkgenre", "latinfolk",
                "acoustic", "shoegaze", "инди", "инди рок", "фолк",
            ),
            neighbors = listOf("rock"),
            yandexSlugs = listOf("indie", "local-indie"),
            yandexRussianSlugs = listOf("local-indie", "indie"),
            yandexForeignSlugs = listOf("indie"),
        ),
        GenreBucket(
            canonical = "rnb",
            aliases = listOf(
                "r&b", "rnb", "soul", "neo-soul", "funk", "рнб", "ар-н-би", "соул", "фанк",
            ),
            neighbors = emptyList(),
            yandexSlugs = listOf("rnb", "soul"),
            yandexRussianSlugs = listOf("rnb", "soul"),
            yandexForeignSlugs = listOf("rnb", "soul"),
        ),
        GenreBucket(
            canonical = "jazz",
            aliases = listOf(
                "jazz", "smooth jazz", "acid jazz", "blues", "lofi", "lo-fi", "swing", "bebop",
                "джаз", "блюз",
            ),
            neighbors = emptyList(),
            yandexSlugs = listOf("jazz", "blues"),
            yandexRussianSlugs = listOf("jazz", "blues"),
            yandexForeignSlugs = listOf("jazz", "blues"),
        ),
        GenreBucket(
            canonical = "ambient",
            aliases = listOf(
                "classical", "ambient", "neoclassical", "newage", "new age",
                "soundtrack", "ost", "score", "film score", "chill", "chillout", "lounge",
                "instrumental", "easy listening", "piano", "orchestra", "orchestral",
                "symphony", "opera", "baroque", "chamber",
                "классика", "классическая", "эмбиент", "нью-эйдж", "саундтрек", "инструментальная", "пианино",
            ),
            neighbors = emptyList(),
            yandexSlugs = listOf("classical", "ambient", "lofi"),
            yandexRussianSlugs = listOf("classical", "ambient"),
            yandexForeignSlugs = listOf("classical", "ambient", "lofi"),
        ),
        GenreBucket(
            canonical = "shanson",
            aliases = listOf(
                "shanson", "chanson", "шансон", "блатняк", "барды", "авторская песня",
            ),
            neighbors = emptyList(),
            yandexSlugs = listOf("shanson"),
            yandexRussianSlugs = listOf("shanson"),
            yandexForeignSlugs = listOf("shanson"),
        ),
    )

    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val resolvedBucketsCache = java.util.concurrent.ConcurrentHashMap<String, List<GenreBucket>>()
    private val singleBucketCache = java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<GenreBucket>>()

    private val aliasToBucket: Map<String, GenreBucket> = buildMap {
        for (b in buckets) {
            put(normalizeToken(b.canonical), b)
            for (alias in b.aliases) {
                put(normalizeToken(alias), b)
            }
        }
    }

    private fun normalizeToken(raw: String): String =
        raw.trim()
            .lowercase()
            .replace('ё', 'е')
            .removePrefix("genre:")
            .replace(MULTI_SPACE_REGEX, " ")

    private fun splitGenreTokens(rawGenre: String): List<String> {
        val normalized = EmbeddedCoverParser.normalizeGenreTag(rawGenre)
        if (normalized.isBlank()) return emptyList()
        return TOKEN_SPLIT_REGEX.split(normalized)
            .map { normalizeToken(it) }
            .filter { it.isNotEmpty() }
    }

    private fun matchSingleTokenToBucket(token: String): GenreBucket? {
        if (token.isBlank()) return null
        // 1. Точное совпадение токена или его варианта с пробелами вместо дефиса
        aliasToBucket[token]?.let { return it }
        val spaced = token.replace('-', ' ').replace('_', ' ').replace(MULTI_SPACE_REGEX, " ").trim()
        aliasToBucket[spaced]?.let { return it }

        // 2. Совпадение по границам целых слов для составных тегов (например "russian pop music", "deep house 2024")
        val words = WORD_SPLIT_REGEX.split(spaced).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null

        // Проверяем двухсловные фразы сначала (чтобы "indie rock" или "hip hop" не перехватывались одиночными словами)
        for (i in 0 until words.size - 1) {
            val pair = "${words[i]} ${words[i + 1]}"
            aliasToBucket[pair]?.let { return it }
        }
        // Затем одиночные слова (длина >= 3, кроме "rnb"/"pop"/"rap"/"ska"/"edm"/"dnb"/"idm")
        for (w in words) {
            if (w.length >= 3) {
                aliasToBucket[w]?.let { return it }
            }
        }
        return null
    }

    fun resolveBucket(rawGenre: String): GenreBucket? {
        if (rawGenre.isBlank()) return null
        singleBucketCache[rawGenre]?.let { return it.orElse(null) }
        val clean = normalizeToken(rawGenre)
        if (clean.isBlank()) {
            singleBucketCache[rawGenre] = java.util.Optional.empty()
            return null
        }
        val resolved = matchSingleTokenToBucket(clean)
            ?: splitGenreTokens(rawGenre).firstNotNullOfOrNull { matchSingleTokenToBucket(it) }
        if (singleBucketCache.size > 2048) singleBucketCache.clear()
        singleBucketCache[rawGenre] = java.util.Optional.ofNullable(resolved)
        return resolved
    }

    /**
     * Возвращает упорядоченный список всех жанровых корзин трека (первая — основной жанр).
     */
    fun resolveAllBuckets(rawGenre: String): List<GenreBucket> {
        if (rawGenre.isBlank()) return emptyList()
        resolvedBucketsCache[rawGenre]?.let { return it }
        val tokens = splitGenreTokens(rawGenre)
        if (tokens.isEmpty()) {
            resolvedBucketsCache[rawGenre] = emptyList()
            return emptyList()
        }
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<GenreBucket>()
        for (token in tokens) {
            val b = matchSingleTokenToBucket(token)
            if (b != null && seen.add(b.canonical)) {
                result += b
            }
        }
        if (resolvedBucketsCache.size > 2048) resolvedBucketsCache.clear()
        resolvedBucketsCache[rawGenre] = result
        return result
    }

    /**
     * Строгая проверка точного совпадения сырого жанра с целевым жанром.
     */
    fun isExactGenreMatch(rawGenre: String, targetGenreRaw: String): Boolean {
        val targetClean = normalizeToken(targetGenreRaw)
        if (targetClean.isBlank()) return true
        if (rawGenre.isBlank()) return false

        val targetBucket = resolveBucket(targetClean)
        if (targetBucket == null) {
            val trackTokens = splitGenreTokens(rawGenre)
            return trackTokens.any { it == targetClean }
        }

        val trackBuckets = resolveAllBuckets(rawGenre)
        if (trackBuckets.isEmpty()) return false

        val primary = trackBuckets.first()
        if (primary.canonical == targetBucket.canonical) return true

        // Если в теге несколько жанров (например "pop, dance"), допускаем совпадение,
        // только если основной жанр НЕ является контрастным (рэп, рок, метал, электроника для попа).
        if (trackBuckets.any { it.canonical == targetBucket.canonical }) {
            val conflictingForPop = setOf("rap", "electronic", "rock", "metal", "jazz", "ambient", "shanson")
            if (targetBucket.canonical == "pop" && primary.canonical in conflictingForPop) {
                return false
            }
            return true
        }
        return false
    }

    /**
     * Множитель совместимости жанра трека с целевым жанром:
     * - 1.0  : точное попадание в жанр (строго по тегу genre)
     * - 0.65 : близкий соседний жанр (только явно разрешённые соседи, например dance для electronic)
     * - 0.0  : другой/неизвестный жанр (не подмешивается)
     */
    fun matchWeight(track: LocalTrack, targetGenreRaw: String): Double {
        val targetClean = normalizeToken(targetGenreRaw)
        if (targetClean.isBlank()) return 1.0

        val rawGenre = track.genre
        if (rawGenre.isBlank()) return 0.0

        if (isExactGenreMatch(rawGenre, targetClean)) {
            return 1.0
        }

        val targetBucket = resolveBucket(targetClean) ?: return 0.0
        if (targetBucket.neighbors.isEmpty()) return 0.0

        val trackBuckets = resolveAllBuckets(rawGenre)
        val primary = trackBuckets.firstOrNull() ?: return 0.0
        if (primary.canonical in targetBucket.neighbors) {
            return 0.65
        }
        return 0.0
    }

    /**
     * Подсказка жанра по имени папки, ТОЛЬКО если имя папки целиком совпадает с названием жанра
     * (например папка "Поп", "Русский поп", "Рок", "Электроника", "Рэп", "Шансон").
     */
    fun inferGenreFromFolderName(folderName: String): String {
        val clean = normalizeToken(folderName)
        if (clean.isBlank()) return ""
        val exact = aliasToBucket[clean]
            ?: aliasToBucket[clean.replace('-', ' ').replace('_', ' ').replace(MULTI_SPACE_REGEX, " ").trim()]
        return exact?.canonical.orEmpty()
    }

    fun yandexStationChain(
        targetGenreRaw: String?,
        languageFilter: String? = null,
        mood: WaveMood = WaveMood.ANY,
    ): List<String> {
        val clean = normalizeToken(targetGenreRaw.orEmpty())
        if (clean.isBlank()) {
            return when (mood) {
                WaveMood.ENERGETIC -> listOf("mood:energetic", "user:onyourwave")
                WaveMood.CALM -> listOf("mood:calm", "user:onyourwave")
                WaveMood.HEAVY -> if (languageFilter == "russian") {
                    listOf("genre:rusrock", "genre:metal", "user:onyourwave")
                } else {
                    listOf("genre:metal", "genre:rock", "user:onyourwave")
                }
                WaveMood.ANY -> listOf("user:onyourwave")
            }
        }
        val bucket = resolveBucket(clean)
        val slugs = when {
            bucket == null -> listOf(clean)
            languageFilter == "russian" -> bucket.yandexRussianSlugs
            languageFilter == "not-russian" -> bucket.yandexForeignSlugs
            else -> bucket.yandexSlugs
        }
        return slugs.distinct().map { "genre:$it" }
    }
}