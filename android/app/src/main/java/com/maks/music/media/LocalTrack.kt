package com.maks.music.media

import android.net.Uri
import com.maks.music.core.Phonetic

data class LocalTrack(
    val id: String,
    val contentUri: Uri,
    val artist: String,
    val title: String,
    val album: String,
    val genre: String,
    val durationMs: Long,
    val albumId: Long = 0L,
    val displayName: String = "",
    val folderPath: String = "",
    val phonArtist: String = Phonetic.phon(artist),
    val phonTitle: String = Phonetic.phon(title),
    val isRussian: Boolean = detectRussian(artist, title, genre, displayName),
) {
    val label: String
        get() = if (artist.isNotBlank()) "$artist — $title" else title

    val folderName: String
        get() = folderDisplayName(folderPath)

    companion object {
        fun folderDisplayName(folderPath: String): String {
            val trimmed = folderPath.trimEnd('/')
            if (trimmed.isBlank()) return "Без папки"
            return trimmed.substringAfterLast('/').ifBlank { trimmed }
        }

        private val CYRILLIC_REGEX = Regex("""[а-яёА-ЯЁ]""")
        private val RUS_GENRE_HINTS = listOf("rus", "russian", "shanson", "bard", "рус", "шансон", "бард")
        private val RUS_ARTIST_LATIN_HINTS = setOf(
            "kino", "viktor tsoi", "tsoi", "korol i shut", "kish", "aria", "ariya",
            "kipelov", "radio tapok", "epidemia", "melnitsa", "knyazz", "severny flot",
            "splin", "splean", "bi-2", "bi 2", "zemfira", "ddt", "alisa", "nautilus pompilius",
            "agata kristi", "lumen", "louna", "slot", "animal jazz", "tantsy minus",
            "mumiy troll", "leningrad", "noize mc", "oxxxymiron", "basta", "noggano",
            "miyagi", "andy panda", "endshpil", "scriptonite", "skriptonit", "kasta",
            "guf", "ak-47", "centr", "macan", "morgenshtern", "instasamka", "mot",
            "egor creed", "egor krid", "jony", "hammali", "navai", "artik & asti",
            "zivert", "polina gagarina", "dima bilan", "sergey lazarev", "nyusha",
            "maks korzh", "max korzh", "nervy", "poshlaya molly", "molchat doma",
            "ic3peak", "little big", "ruki vverh", "ivanushki", "diskoteka avariya",
            "lyube", "lube", "grigoriy leps", "leps", "stas mikhailov", "mikhail krug",
            "krug", "vladimir vysotsky", "vysotsky", "okudzhava", "sektor gaza",
            "grazhdanskaya oborona", "egor letov", "piknik", "krematoriy", "chaif",
            "chizh", "mashina vremeni", "voskresenie", "akvarium", "grebenshchikov",
            "serebro", "t.a.t.u.", "tatu", "pharaoh", "kizaru", "eldzhey", "feduk",
            "niletto", "klava koka", "jah khalib", "planka", "dora", "monetochka",
            "gspd", "dead blonde", "pyrokinesis", "tri dnya dozhdya", "tarakany",
            "naiv", "pilot", "kukryniksy", "bravo", "krovostok", "25/17", "anacondaz",
            "pornofilmy", "wildways", "amatory", "stigmata"
        )

        private val RUS_ARTIST_LATIN_REGEX = Regex(
            "(?:^|[^a-z0-9])(" + RUS_ARTIST_LATIN_HINTS.joinToString("|") { Regex.escape(it) } + ")(?:$|[^a-z0-9])"
        )

        fun detectRussian(artist: String, title: String, genre: String, fileName: String): Boolean {
            if (CYRILLIC_REGEX.containsMatchIn(artist) ||
                CYRILLIC_REGEX.containsMatchIn(title) ||
                CYRILLIC_REGEX.containsMatchIn(fileName)
            ) {
                return true
            }
            val g = genre.lowercase()
            if (RUS_GENRE_HINTS.any { it in g }) return true

            val aLow = artist.lowercase().trim()
            if (aLow.isNotEmpty() && RUS_ARTIST_LATIN_REGEX.containsMatchIn(aLow)) {
                return true
            }
            val fLow = fileName.lowercase().trim()
            if (fLow.isNotEmpty()) {
                val sepIdx = listOf(" - ", " — ", " – ").map { fLow.indexOf(it) }.filter { it > 0 }.minOrNull()
                if (sepIdx != null) {
                    val fileArtist = fLow.substring(0, sepIdx).trim()
                    if (fileArtist.isNotEmpty() && RUS_ARTIST_LATIN_REGEX.containsMatchIn(fileArtist)) {
                        return true
                    }
                }
            }
            return false
        }

        private val BRACKET_NUMERIC_ID_REGEX = Regex(
            """\s*\[(?:\s*(?:id|ya|vk|ym|sc|tg|track)[_\-:\s]*)?\d{5,}\s*\]""",
            RegexOption.IGNORE_CASE,
        )
        private val PAREN_NUMERIC_ID_REGEX = Regex(
            """\s*\(\s*(?:(?:id|ya|vk|ym|sc|tg|track)[_\-:\s]*)?\d{6,}\s*\)""",
            RegexOption.IGNORE_CASE,
        )
        private val PREFIXED_BRACKET_ID_SUFFIX_REGEX = Regex(
            """\s*\[(?:id|ya|vk|ym|sc)[_\-:\s]+[0-9a-zA-Z_-]{3,}\]\s*$""",
            RegexOption.IGNORE_CASE,
        )
        private val TRAILING_NUMERIC_ID_SUFFIX_REGEX = Regex("""(?:\s*[-–—_]\s*|\s+)\d{6,}\s*$""")
        private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

        /**
         * Удаляет технические ID треков из названий и имён файлов (например, `[136297276]`, `(136297276)`,
         * `[ya_136297276]`, `_136297276`), сохраняя обычные 4-значные годы вроде `(1999)` и теги `[Remix]`.
         */
        fun cleanTrackTitle(raw: String): String {
            val original = raw.trim()
            if (original.isEmpty()) return ""

            var cleaned = original
            var prev: String
            do {
                prev = cleaned
                cleaned = cleaned
                    .replace(BRACKET_NUMERIC_ID_REGEX, "")
                    .replace(PAREN_NUMERIC_ID_REGEX, "")
                    .replace(PREFIXED_BRACKET_ID_SUFFIX_REGEX, "")
                    .replace(TRAILING_NUMERIC_ID_SUFFIX_REGEX, "")
                    .replace(MULTI_SPACE_REGEX, " ")
                    .trim()
                    .trimEnd('-', '–', '—', '_')
                    .trim()
            } while (cleaned != prev && cleaned.isNotEmpty())

            return cleaned.ifBlank { original }
        }
    }
}