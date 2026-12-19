package com.maks.music

import com.maks.music.core.FileSystemAssetProvider
import com.maks.music.core.Phonetic
import com.maks.music.core.SpeechTextCleaner
import com.maks.music.core.memory.AppraisalPolicy
import com.maks.music.core.nlu.DecisionAction
import com.maks.music.core.nlu.EntityState
import com.maks.music.core.nlu.LocalCatalogLookup
import com.maks.music.core.nlu.MusicDecisionEngine
import com.maks.music.core.nlu.MusicEntityExtractor
import com.maks.music.core.nlu.MusicIntent
import com.maks.music.core.nlu.MusicIntentResolver
import com.maks.music.core.nlu.NluPipeline
import com.maks.music.core.nlu.TextNormalizer
import com.maks.music.core.nlu.VolumeParser
import com.maks.music.core.personality.PersonalityEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class MusicCoreTest {

    private lateinit var pipeline: NluPipeline
    private lateinit var volumeParser: VolumeParser
    private lateinit var personality: PersonalityEngine

    private val fakeCatalog = object : LocalCatalogLookup {
        override fun artistIndex(): Map<String, String> = mapOf(
            "ария" to "Ария",
            Phonetic.phon("ария") to "Ария",
            "король и шут" to "Король и Шут",
            "киш" to "Король и Шут",
            "цой" to "Виктор Цой",
        )

        override fun trackIndex(): Map<String, String> = mapOf(
            "рок" to "НАИВ — Рок",
            "шторм" to "Ария — Шторм",
        )
    }

    @Before
    fun setUp() {
        val assetsRoot = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
        ).first { it.exists() }

        val assets = FileSystemAssetProvider(assetsRoot)
        volumeParser = VolumeParser(assets)
        pipeline = NluPipeline(
            normalizer = TextNormalizer(assets),
            intentResolver = MusicIntentResolver(assets, volumeParser),
            entityExtractor = MusicEntityExtractor(assets) { fakeCatalog },
            decisionEngine = MusicDecisionEngine(assets),
        )
        personality = PersonalityEngine(assets)
    }

    @Test
    fun `normalizer strips wake prefixes and fillers`() {
        assertEquals("включи арию", pipeline.normalizer.normalize("Макс, пожалуйста, включи Арию!"))
        assertEquals("включи рок", pipeline.normalizer.normalize("  Слушаю вас, давай включи рок  "))
    }

    @Test
    fun `speech text cleaner strips yandex markup`() {
        val raw = "sil<[150]> Ария уж+е тр+етий раз подряд. sil<[200]> М+ожет sil<[50]> убр+ать из волн+ы?"
        val display = SpeechTextCleaner.toDisplayText(raw)
        assertFalse(display.contains("+"))
        assertFalse(display.contains("sil<"))
        assertTrue(display.contains("Ария уже третий раз подряд"))

        val chunks = SpeechTextCleaner.toSpeechChunks(raw)
        assertTrue(chunks.size >= 2)
    }

    @Test
    fun `music play resolves wave, russian wave, artist with russian case, genre over track, mood, and search`() {
        val wave = pipeline.process("Макс, включи музыку")
        assertEquals(DecisionAction.EXECUTE, wave.action)
        assertEquals("play_wave", wave.command.action)

        val rusWave = pipeline.process("включи русскую музыку")
        assertEquals("play_wave", rusWave.command.action)
        assertEquals("russian", rusWave.command.entity?.language)

        val artist = pipeline.process("включи Арию")
        assertEquals("play_artist", artist.command.action)
        assertEquals("Ария", artist.command.entity?.value)

        val genre = pipeline.process("включи рок")
        assertEquals("play_genre", genre.command.action)
        assertEquals("genre:rusrock", genre.command.entity?.value)

        val mood = pipeline.process("включи что-нибудь бодрое")
        assertEquals("play_mood", mood.command.action)
        assertEquals("Энергичное", mood.command.entity?.value)

        val search = pipeline.process("включи группу Неизвестный Горизонт")
        assertEquals("play_search", search.command.action)
        assertEquals(EntityState.FOUND, search.command.entity?.state)
        assertEquals("неизвестный горизонт", search.command.entity?.value)
    }

    @Test
    fun `bundled artist aliases resolve nicknames and foreign names offline`() {
        val gorshok = pipeline.process("включи Горшка")
        assertEquals("play_artist", gorshok.command.action)
        assertEquals("Король и Шут", gorshok.command.entity?.value)

        val tapok = pipeline.process("включи радио тапок")
        assertEquals("play_artist", tapok.command.action)
        assertEquals("RADIO TAPOK", tapok.command.entity?.value)

        val metla = pipeline.process("включи метлу")
        assertEquals("play_artist", metla.command.action)
        assertEquals("Metallica", metla.command.entity?.value)

        val metallicaAcc = pipeline.process("включи металлику")
        assertEquals("play_artist", metallicaAcc.command.action)
        assertEquals("Metallica", metallicaAcc.command.entity?.value)

        val planka = pipeline.process("включи группу Планка")
        assertEquals("play_artist", planka.command.action)
        assertEquals("Планка", planka.command.entity?.value)
    }

    @Test
    fun `controls and volume parsing work offline`() {
        assertEquals("next", pipeline.process("дальше").command.action)
        assertEquals("prev", pipeline.process("назад").command.action)
        assertEquals("pause", pipeline.process("поставь на паузу").command.action)
        assertEquals("like_current", pipeline.process("мне нравится").command.action)
        assertEquals("like_current", pipeline.process("лайк").command.action)
        assertEquals("dislike_current", pipeline.process("не нравится").command.action)
        assertEquals("play_local_liked", pipeline.process("включи мои лайки").command.action)
        assertEquals("play_local_liked", pipeline.process("включи мою музыку").command.action)
        assertEquals("now_playing", pipeline.process("что сейчас играет").command.action)

        val vol = pipeline.process("громкость пятьдесят")
        assertEquals(MusicIntent.VOLUME_SET, vol.command.intent)
        assertEquals(50, volumeParser.parseVolume(vol.command.originalText))
    }

    @Test
    fun `appraisal triggers on 3 skips and resets after 8 min window`() {
        val policy = AppraisalPolicy(skipThreshold = 3, cooldownMs = 600_000L)
        assertFalse(policy.onTrackSkipped("Ария", nowMs = 1_000L).shouldReact)
        assertFalse(policy.onTrackSkipped("Ария", nowMs = 2_000L).shouldReact)

        // Через 12 минут (например, утром и днём) счётчик должен сброситься
        assertFalse(policy.onTrackSkipped("Ария", nowMs = 750_000L).shouldReact)
        assertFalse(policy.onTrackSkipped("Ария", nowMs = 751_000L).shouldReact)

        val thirdQuick = policy.onTrackSkipped("Ария", nowMs = 752_000L)
        assertTrue(thirdQuick.shouldReact)
        assertEquals("APPRAISAL_SKIP_3X", thirdQuick.phraseSet)

        assertFalse(policy.onTrackSkipped("Ария", nowMs = 753_000L).shouldReact)
        assertFalse(policy.onTrackSkipped("Ария", nowMs = 754_000L).shouldReact)
        assertFalse(policy.onTrackSkipped("Ария", nowMs = 755_000L).shouldReact)
    }

    @Test
    fun `personality engine loads real response assets and cleans output`() {
        val reply = personality.respond("PLAY_ARTIST", mapOf("artist" to "Ария"), hour = 14)
        assertTrue(reply.displayText.isNotBlank())
        assertFalse(reply.displayText.contains("+"))
        assertFalse(reply.displayText.contains("sil<"))

        val volReply = personality.respond("VOLUME_SET", mapOf("value" to "50", "level" to "50"), hour = 14)
        assertTrue(volReply.displayText.contains("50"))
        assertFalse(volReply.displayText.contains("{value}"))
    }

    @Test
    fun `russian and foreign language genre commands resolve with correct language filter`() {
        val rusRock = pipeline.process("включи рок")
        assertEquals("play_genre", rusRock.command.action)
        assertEquals("genre:rusrock", rusRock.command.entity?.value)
        assertEquals("russian", rusRock.command.entity?.language)

        val rusMetal = pipeline.process("включи русский метал")
        assertEquals("play_genre", rusMetal.command.action)
        assertEquals("genre:metal", rusMetal.command.entity?.value)
        assertEquals("russian", rusMetal.command.entity?.language)

        val rusPop = pipeline.process("включи русскую попсу")
        assertEquals("play_genre", rusPop.command.action)
        assertEquals("genre:pop", rusPop.command.entity?.value)
        assertEquals("russian", rusPop.command.entity?.language)

        val foreignRock = pipeline.process("включи зарубежный рок")
        assertEquals("play_genre", foreignRock.command.action)
        assertEquals("genre:rock", foreignRock.command.entity?.value)
        assertEquals("not-russian", foreignRock.command.entity?.language)

        val foreignWave = pipeline.process("включи зарубежную музыку")
        assertEquals("play_wave", foreignWave.command.action)
        assertEquals("not-russian", foreignWave.command.entity?.language)
    }

    @Test
    fun `wake responses match time of day, avoid bare punctuation, and handle quick repeats`() {
        assertEquals("", SpeechTextCleaner.toDisplayText("?"))
        assertTrue(SpeechTextCleaner.toSpeechChunks("?").isEmpty())

        val morning = personality.respondWake(hour = 8, nowMs = 1_000L)
        assertTrue(morning.displayText.isNotBlank())
        assertFalse(morning.displayText.lowercase().contains("вечер"))
        assertFalse(morning.displayText.lowercase().contains("ноч"))

        val repeat = personality.respondWake(hour = 8, nowMs = 5_000L)
        assertTrue(repeat.displayText.isNotBlank())

        val evening = personality.respondWake(hour = 20, nowMs = 60_000L)
        assertTrue(evening.displayText.isNotBlank())
        assertFalse(evening.displayText.lowercase().contains("утро"))

        val night = personality.respondWake(hour = 2, nowMs = 120_000L)
        assertTrue(night.displayText.isNotBlank())
        assertFalse(night.displayText.lowercase().contains("утро"))

        assertFalse(com.maks.music.core.TimeBucket.isNight(6))
        assertFalse(com.maks.music.core.TimeBucket.isNight(7))
        assertTrue(com.maks.music.core.TimeBucket.isNight(23))
        assertTrue(com.maks.music.core.TimeBucket.isNight(5))
    }

    @Test
    fun `russian track detection avoids false positives on foreign artist substrings`() {
        assertTrue(com.maks.music.media.LocalTrack.detectRussian("Ария", "Штиль", "metal", "aria.mp3"))
        assertTrue(com.maks.music.media.LocalTrack.detectRussian("Aria", "Shtil", "metal", "Aria - Shtil.mp3"))
        assertTrue(com.maks.music.media.LocalTrack.detectRussian("Mot", "Kapkan", "pop", "Mot - Kapkan.mp3"))
        assertFalse(com.maks.music.media.LocalTrack.detectRussian("Ariana Grande", "7 rings", "pop", "Ariana Grande - 7 rings.mp3"))
        assertFalse(com.maks.music.media.LocalTrack.detectRussian("Motorhead", "Ace of Spades", "metal", "Motorhead - Ace of Spades.mp3"))
        assertFalse(com.maks.music.media.LocalTrack.detectRussian("Metallica", "Nothing Else Matters", "rock metal", "Metallica - Nothing Else Matters.mp3"))
    }

    @Test
    fun `bare queries without play trigger resolve known entities and direct text search`() {
        val kish = pipeline.process("Король и Шут")
        assertEquals(DecisionAction.EXECUTE, kish.action)
        assertEquals("play_artist", kish.command.action)
        assertEquals("Король и Шут", kish.command.entity?.value)

        val gorshok = pipeline.process("Горшка")
        assertEquals(DecisionAction.EXECUTE, gorshok.action)
        assertEquals("play_artist", gorshok.command.action)
        assertEquals("Король и Шут", gorshok.command.entity?.value)

        val genre = pipeline.process("рок")
        assertEquals(DecisionAction.EXECUTE, genre.action)
        assertEquals("play_genre", genre.command.action)

        val voiceUnknown = pipeline.process("Неизвестный Горизонт", allowBareSearch = false)
        assertEquals(DecisionAction.FALLBACK, voiceUnknown.action)

        val textUnknown = pipeline.process("Неизвестный Горизонт", allowBareSearch = true)
        assertEquals(DecisionAction.EXECUTE, textUnknown.action)
        assertEquals("play_search", textUnknown.command.action)
        assertEquals("неизвестный горизонт", textUnknown.command.entity?.value)
    }

    @Test
    fun `cleanTrackTitle strips numeric and service ids while keeping years and tags`() {
        assertEquals(
            "Tat - Brothers_ husikk - Basketball",
            com.maks.music.media.LocalTrack.cleanTrackTitle("Tat - Brothers_ husikk - Basketball [136297276]"),
        )
        assertEquals(
            "Кукла колдуна",
            com.maks.music.media.LocalTrack.cleanTrackTitle("Кукла колдуна (136297276)"),
        )
        assertEquals(
            "Лесник",
            com.maks.music.media.LocalTrack.cleanTrackTitle("Лесник [ya_98765432]"),
        )
        assertEquals(
            "Ночь",
            com.maks.music.media.LocalTrack.cleanTrackTitle("Ночь_12345678"),
        )
        assertEquals(
            "Штиль (1999) [Remix]",
            com.maks.music.media.LocalTrack.cleanTrackTitle("Штиль (1999) [Remix] [136297276]"),
        )
    }

    @Test
    fun `folderDisplayName extracts leaf directory and trackKey normalizes playlist matching`() {
        assertEquals("Король и Шут", com.maks.music.media.LocalTrack.folderDisplayName("Music/Rock/Король и Шут/"))
        assertEquals("Внутренняя память", com.maks.music.media.LocalTrack.folderDisplayName("Внутренняя память"))
        assertEquals("Без папки", com.maks.music.media.LocalTrack.folderDisplayName(""))

        assertEquals(
            com.maks.music.core.memory.MusicMemoryDb.trackKey("Ария", "Штиль"),
            com.maks.music.core.memory.MusicMemoryDb.trackKey("  ария ", "ШТИЛЬ"),
        )
    }

    @Test
    fun `m3u parser and lrc lyrics parser work deterministically`() {
        val rawM3u = """
            #EXTM3U
            #EXTINF:215,Король и Шут - Лесник
            /storage/emulated/0/Music/Kish/lesnik.mp3
            #EXTINF:190,Кино - Группа крови
            Music\Kino\gruppa_krovi.flac
        """.trimIndent()
        val entries = com.maks.music.media.M3uPlaylistCodec.parseM3u(rawM3u)
        assertEquals(2, entries.size)
        assertEquals(215, entries[0].durationSec)
        assertEquals("Король и Шут - Лесник", entries[0].titleHint)
        assertEquals("Мой микс", com.maks.music.media.M3uPlaylistCodec.derivePlaylistName("Мой микс.m3u8"))

        val rawLrc = """
            [ti:Штиль]
            [00:45.20] Ветер за спиной
            [00:12.5] Первый куплет
        """.trimIndent()
        val parsed = com.maks.music.media.LyricsExtractor.parseLyrics(rawLrc)
        assertEquals(2, parsed.size)
        assertEquals(12_500L, parsed[0].timeMs)
        assertEquals("Первый куплет", parsed[0].text)
        assertEquals(45_200L, parsed[1].timeMs)

        val cp1251Sample = "[00:10.00] Лесник и гитара".toByteArray(java.nio.charset.Charset.forName("windows-1251"))
        val decoded1251 = com.maks.music.media.LyricsExtractor.decodeTextBytes(cp1251Sample)
        assertEquals("[00:10.00] Лесник и гитара", decoded1251)
    }
}