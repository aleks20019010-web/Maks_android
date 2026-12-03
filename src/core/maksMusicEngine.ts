import musicWordsRaw from '../../android/app/src/main/assets/config/music_words.json';
import artistAliasesRaw from '../../android/app/src/main/assets/config/aliases.json';
import genreAliasesRaw from '../../android/app/src/main/assets/config/genre_aliases.json';
import genreTagsRaw from '../../android/app/src/main/assets/config/genre_tags.json';
import moodAliasesRaw from '../../android/app/src/main/assets/config/mood_aliases.json';
import searchNoiseRaw from '../../android/app/src/main/assets/config/search_noise.json';
import intentRoutesRaw from '../../android/app/src/main/assets/config/intent_routes_music.json';

import musicPlayRaw from '../../android/app/src/main/assets/responses/music_play.json';
import musicContextRaw from '../../android/app/src/main/assets/responses/music_context.json';
import musicExtraRaw from '../../android/app/src/main/assets/responses/music_extra.json';
import appraisalRaw from '../../android/app/src/main/assets/responses/appraisal.json';
import wakeRaw from '../../android/app/src/main/assets/responses/wake.json';
import smalltalkRaw from '../../android/app/src/main/assets/responses/smalltalk.json';
import errorsRaw from '../../android/app/src/main/assets/responses/errors.json';
import identityRaw from '../../android/app/src/main/assets/config/identity.json';

export type MusicIntent =
  | 'MUSIC_PLAY'
  | 'MUSIC_WAVE'
  | 'MUSIC_LIKE'
  | 'MUSIC_DISLIKE'
  | 'MUSIC_LOCAL_LIKED'
  | 'MUSIC_PAUSE'
  | 'MUSIC_STOP'
  | 'MUSIC_RESUME'
  | 'MUSIC_NEXT'
  | 'MUSIC_PREV'
  | 'MUSIC_NOW_PLAYING'
  | 'VOLUME_UP'
  | 'VOLUME_DOWN'
  | 'VOLUME_SET'
  | 'SMALLTALK'
  | 'UNKNOWN';

export interface LocalTrackItem {
  id: string;
  artist: string;
  title: string;
  album: string;
  genre: string;
  durationSec: number;
  isRussian: boolean;
  objectUrl?: string;
  synthRootHz?: number;
  synthMood?: 'rock' | 'calm' | 'upbeat' | 'dark' | 'classic';
}

export interface ParsedMusicDecision {
  intent: MusicIntent;
  action: string;
  entityType?: string;
  entityValue?: string;
  language?: 'russian' | 'not-russian';
  volumeLevel?: number;
  normalizedText: string;
  confidence: number;
}

export interface PhraseOption {
  text: string;
  style?: string;
  weight?: number;
  night?: boolean;
  drowsy?: boolean;
  emotion?: string;
  rate?: string;
  pitch?: string;
}

export interface MaksVoiceReply {
  displayText: string;
  emotion: string;
  speechRate: number;
  speechPitch: number;
}

const VOWELS = 'аеёиоуыэюя';
const VOWEL_MAP: Record<string, string> = { я: 'а', е: 'э', ю: 'у', и: 'и' };

const genreAliases = genreAliasesRaw as Record<string, string>;
const genreTags = genreTagsRaw as Record<string, string[]>;
const moodAliases = moodAliasesRaw as Record<string, string>;
const artistAliases = new Map<string, string>();
for (const [k, v] of Object.entries(
  artistAliasesRaw as Record<string, string | { artist_name?: string }>,
)) {
  const key = k.toLowerCase().trim();
  const canonical = typeof v === 'string' ? v.trim() : (v?.artist_name ?? '').trim();
  if (key && canonical) {
    artistAliases.set(key, canonical);
  }
}
export const BUNDLED_ARTIST_ALIAS_COUNT = artistAliases.size;
export const BUNDLED_GENRE_ALIAS_COUNT = Object.keys(genreAliases).length;
const searchNoise = new Set<string>(
  ((searchNoiseRaw as { noise_words?: string[] }).noise_words ?? []).map((w) => w.toLowerCase()),
);
const musicWords = musicWordsRaw as {
  stop_prefixes?: string[];
  play_triggers?: string[];
  noise_words?: string[];
  artist_hints?: string[];
  track_hints?: string[];
  number_words?: Record<string, number>;
};

const STOP_PREFIXES = [...(musicWords.stop_prefixes ?? ['макс', 'макса', 'максу'])].sort(
  (a, b) => b.length - a.length,
);
const PLAY_TRIGGERS = new Set([
  ...(musicWords.play_triggers ?? ['включи', 'поставь', 'сыграй', 'вруби']),
  'навали',
  'зажги',
]);
const NOISE_WORDS = new Set([
  ...(musicWords.noise_words ?? []),
  'хочу',
  'послушать',
  'послушаем',
]);
const ARTIST_HINTS = new Set(musicWords.artist_hints ?? []);
const TRACK_HINTS = new Set(musicWords.track_hints ?? []);
const GENERIC_MUSIC_WORDS = new Set([
  'музыку', 'музыка', 'музыки', 'музыке', 'песни', 'песню', 'песен', 'треки', 'треков',
]);

const LANG_MODIFIERS: Record<string, 'russian' | 'not-russian'> = {
  русская: 'russian', русскую: 'russian', русский: 'russian', русские: 'russian',
  русского: 'russian', русской: 'russian', русское: 'russian',
  отечественная: 'russian', отечественную: 'russian', отечественный: 'russian', отечественное: 'russian',
  наша: 'russian', нашу: 'russian', наши: 'russian', наше: 'russian',
  зарубежная: 'not-russian', зарубежную: 'not-russian', зарубежный: 'not-russian',
  зарубежные: 'not-russian', зарубежного: 'not-russian', зарубежное: 'not-russian',
  западная: 'not-russian', западную: 'not-russian', западный: 'not-russian',
  западные: 'not-russian', западного: 'not-russian', западное: 'not-russian',
  иностранная: 'not-russian', иностранную: 'not-russian', иностранный: 'not-russian', иностранное: 'not-russian',
  английская: 'not-russian', английскую: 'not-russian', английский: 'not-russian', английское: 'not-russian',
};

const NUMBER_WORDS: Record<string, number> = {
  ...(musicWords.number_words ?? {}),
  один: 1, два: 2, три: 3, четыре: 4, пять: 5, шесть: 6, семь: 7, восемь: 8, девять: 9,
  пятнадцать: 15, максимум: 100, минимум: 10,
};

const exactIntentMap = new Map<string, MusicIntent>();
const allRouteEntries: Array<[string, MusicIntent]> = [];
for (const [intentName, phrases] of Object.entries(intentRoutesRaw as Record<string, string[]>)) {
  const intent = intentName as MusicIntent;
  for (const phrase of phrases) {
    const p = phrase.toLowerCase().trim();
    if (!p) continue;
    if (!exactIntentMap.has(p)) exactIntentMap.set(p, intent);
    allRouteEntries.push([p, intent]);
  }
}

const allResponses: Record<string, PhraseOption[]> = {};
for (const bundle of [
  musicPlayRaw,
  musicContextRaw,
  musicExtraRaw,
  appraisalRaw,
  wakeRaw,
  smalltalkRaw,
  errorsRaw,
]) {
  for (const [key, list] of Object.entries(bundle as Record<string, unknown>)) {
    if (!Array.isArray(list)) continue;
    allResponses[key] = list.map((item) =>
      typeof item === 'string' ? { text: item } : (item as PhraseOption),
    );
  }
}

const identityData = identityRaw as { name?: string; role?: string; purpose?: string };
const IDENTITY_ABOUT = `Я ${identityData.name ?? 'Макс'}, ваш ${identityData.role ?? 'музыкальный помощник'}. ${identityData.purpose ?? ''}`.trim();
const IDENTITY_CAN =
  'Я умею включать русскую и зарубежную музыку, жанры, артистов, треки, вашу волну, лайки и управлять громкостью.';

/** Точный порт workers/music/phon.py */
export function phon(input: string): string {
  let w = input.toLowerCase().replace(/ё/g, 'е');
  w = w.replace(/[ьъ]([яеюи])/g, (_, g1: string) => 'й' + (VOWEL_MAP[g1] ?? g1));
  w = w.replace(/и([яеюё])/g, (_, g1: string) => 'й' + (VOWEL_MAP[g1] ?? g1));
  w = w.replace(new RegExp(`([${VOWELS}])и([${VOWELS}])`, 'g'), '$1й$2');
  w = w.replace(new RegExp(`(^|[${VOWELS}])я`, 'g'), '$1йа');
  w = w.replace(new RegExp(`(^|[${VOWELS}])ю`, 'g'), '$1йу');
  w = w.replace(/[ьъ]/g, '');
  return w.replace(/й+/g, 'й');
}

export function ratio(a: string, b: string): number {
  if (a === b) return 1;
  if (!a || !b) return 0;
  const m = a.length;
  const n = b.length;
  let prev = Array.from({ length: n + 1 }, (_, i) => i);
  let curr = new Array<number>(n + 1);
  for (let i = 1; i <= m; i++) {
    curr[0] = i;
    for (let j = 1; j <= n; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      curr[j] = Math.min(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost);
    }
    const tmp = prev;
    prev = curr;
    curr = tmp;
  }
  return Math.max(0, 1 - (2 * prev[n]) / (m + n));
}

export function cleanSpeechText(raw: string): string {
  if (!raw.trim()) return '';
  let t = raw.replace(/\+([аеёиоуыэюяАЕЁИОУЫЭЮЯ])/g, '$1');
  t = t.replace(/sil<\[\s*(\d+)\s*]>/g, (_, msStr: string) =>
    Number(msStr) >= 150 ? ', ' : ' ',
  );
  t = t.replace(/^[\s,;:?!]+/, '').trim();
  t = t.replace(/\s+([,.!?;:])/g, '$1');
  t = t.replace(/([,.!?])\s*[,.]+/g, '$1');
  t = t.replace(/^[\s,;:?!]+/, '').replace(/\s+/g, ' ').trim();
  return /[а-яёa-z0-9]/i.test(t) ? t : '';
}

export function normalizeText(raw: string): string {
  let q = raw.toLowerCase().trim();
  let changed = true;
  while (changed) {
    changed = false;
    for (const prefix of STOP_PREFIXES) {
      if (q === prefix || (q.startsWith(prefix) && !/[а-яёa-z0-9]/i.test(q[prefix.length] ?? ''))) {
        q = q.slice(prefix.length).replace(/^[\s,.!?:;-]+/, '');
        changed = true;
        break;
      }
    }
  }
  q = q.replace(/[^\p{L}\p{N}\s]/gu, ' ');
  q = q.replace(/(^|\s)(пожалуйста|будь добр|будь добра|макс|эй|слушай|ну|вот|как бы|типа|давай)(?=\s|$)/gi, ' ');
  return q.replace(/\s+/g, ' ').trim();
}

export function parseVolume(text: string): number | null {
  const lower = text.toLowerCase();
  if (!/(громкост|звук|процент)/.test(lower)) return null;
  const digit = lower.match(/\b(\d{1,3})\b/);
  if (digit) return Math.min(100, Math.max(0, Number(digit[1])));
  let sum = 0;
  let found = false;
  for (const tok of lower.split(/\s+/)) {
    if (tok in NUMBER_WORDS) {
      sum += NUMBER_WORDS[tok];
      found = true;
    }
  }
  return found ? Math.min(100, Math.max(0, sum)) : null;
}

function russianCaseVariants(word: string): string[] {
  if (word.length < 4) return [];
  const out: string[] = [];
  if (word.endsWith('ю')) {
    out.push(word.slice(0, -1) + 'я', word.slice(0, -1) + 'а');
  } else if (word.endsWith('у')) {
    out.push(word.slice(0, -1) + 'а', word.slice(0, -1));
    if (word.length >= 5 && word.endsWith('ку')) {
      out.push(word.slice(0, -2) + 'ок');
    }
  } else if (word.endsWith('а')) {
    out.push(word.slice(0, -1));
    if (word.length >= 5 && word.endsWith('ка')) {
      out.push(word.slice(0, -2) + 'ок');
    }
  } else if (word.endsWith('я')) {
    out.push(word.slice(0, -1) + 'й');
  }
  return out;
}

export function resolveMusicCommand(raw: string, library: LocalTrackItem[]): ParsedMusicDecision {
  const normalized = normalizeText(raw);
  if (!normalized) {
    return { intent: 'UNKNOWN', action: 'fallback', normalizedText: '', confidence: 0 };
  }

  let intent: MusicIntent = 'UNKNOWN';
  let confidence = 0;

  const exact = exactIntentMap.get(normalized);
  if (exact) {
    intent = exact;
    confidence = 1.0;
  } else if (parseVolume(raw) !== null) {
    intent = 'VOLUME_SET';
    confidence = 0.96;
  } else if (['мои лайки', 'мою музыку', 'моя музыка', 'любимое', 'любимые', 'избранное'].some((k) => normalized.includes(k))) {
    intent = 'MUSIC_LOCAL_LIKED';
    confidence = 0.95;
  } else if (normalized.includes('не нравится') || normalized.includes('дизлайк') || normalized.includes('убери трек')) {
    intent = 'MUSIC_DISLIKE';
    confidence = 0.95;
  } else if (normalized.includes('нравится') || normalized === 'лайк' || normalized.includes('лайкни')) {
    intent = 'MUSIC_LIKE';
    confidence = 0.95;
  } else if (normalized.includes('волн')) {
    intent = 'MUSIC_WAVE';
    confidence = 0.95;
  } else if (PLAY_TRIGGERS.has(normalized.split(' ')[0])) {
    intent = 'MUSIC_PLAY';
    confidence = 0.92;
  } else {
    let bestScore = 0;
    let bestIntent: MusicIntent = 'UNKNOWN';
    for (const [phrase, candIntent] of allRouteEntries) {
      const s = ratio(normalized, phrase);
      if (s > bestScore) {
        bestScore = s;
        bestIntent = candIntent;
      }
    }
    if (bestScore >= 0.8) {
      intent = bestIntent;
      confidence = bestScore;
    }
  }

  const controlActions: Partial<Record<MusicIntent, string>> = {
    VOLUME_UP: 'volume_up',
    VOLUME_DOWN: 'volume_down',
    VOLUME_SET: 'volume_set',
    MUSIC_PAUSE: 'pause',
    MUSIC_STOP: 'stop',
    MUSIC_RESUME: 'resume',
    MUSIC_NEXT: 'next',
    MUSIC_PREV: 'prev',
    MUSIC_NOW_PLAYING: 'now_playing',
    MUSIC_LIKE: 'like_current',
    MUSIC_DISLIKE: 'dislike_current',
    MUSIC_LOCAL_LIKED: 'play_local_liked',
    SMALLTALK: 'smalltalk',
  };

  if (controlActions[intent]) {
    return {
      intent,
      action: controlActions[intent]!,
      volumeLevel: intent === 'VOLUME_SET' ? (parseVolume(raw) ?? undefined) : undefined,
      normalizedText: normalized,
      confidence,
    };
  }

  // Извлечение языка
  const tokens = normalized.split(' ').filter(Boolean);
  let language: 'russian' | 'not-russian' | undefined;
  for (const tok of tokens) {
    if (tok in LANG_MODIFIERS) language = LANG_MODIFIERS[tok];
  }

  if (intent === 'MUSIC_WAVE') {
    return {
      intent,
      action: 'play_wave',
      entityType: language ? 'wave_lang' : 'wave',
      entityValue: language,
      language,
      normalizedText: normalized,
      confidence,
    };
  }

  if (intent === 'MUSIC_PLAY') {
    const filtered: string[] = [];
    for (let i = 0; i < tokens.length; i++) {
      if ((tokens[i] === 'что' || tokens[i] === 'чего') && tokens[i + 1] === 'нибудь') {
        i++;
        continue;
      }
      const w = tokens[i];
      if (PLAY_TRIGGERS.has(w) || NOISE_WORDS.has(w) || ARTIST_HINTS.has(w) || TRACK_HINTS.has(w)) {
        continue;
      }
      filtered.push(w);
    }

    const coreWords = filtered.filter((w) => !GENERIC_MUSIC_WORDS.has(w) && !(w in LANG_MODIFIERS));
    if (coreWords.length === 0) {
      return {
        intent,
        action: 'play_wave',
        entityType: language ? 'wave_lang' : 'wave',
        entityValue: language,
        language,
        normalizedText: normalized,
        confidence,
      };
    }

    const candidate = filtered.filter((w) => !GENERIC_MUSIC_WORDS.has(w)).join(' ').trim();
    const candPhon = phon(candidate);
    const candNoLang = language
      ? candidate
          .split(' ')
          .filter((w) => w && !(w in LANG_MODIFIERS))
          .join(' ')
          .trim()
      : '';

    const effectiveGenreLang = (genreId: string): 'russian' | 'not-russian' | undefined => {
      if (language) return language;
      const clean = genreId.toLowerCase().replace(/^genre:/, '');
      return clean.startsWith('rus') || clean === 'shanson' ? 'russian' : undefined;
    };

    if (moodAliases[candidate]) {
      return {
        intent,
        action: 'play_mood',
        entityType: 'mood',
        entityValue: moodAliases[candidate],
        language,
        normalizedText: normalized,
        confidence: 1.0,
      };
    }
    if (candNoLang && moodAliases[candNoLang]) {
      return {
        intent,
        action: 'play_mood',
        entityType: 'mood',
        entityValue: moodAliases[candNoLang],
        language,
        normalizedText: normalized,
        confidence: 1.0,
      };
    }

    if (genreAliases[candidate]) {
      const genreId = genreAliases[candidate];
      return {
        intent,
        action: 'play_genre',
        entityType: 'genre',
        entityValue: genreId,
        language: effectiveGenreLang(genreId),
        normalizedText: normalized,
        confidence: 1.0,
      };
    }
    if (candNoLang && genreAliases[candNoLang]) {
      const genreId = genreAliases[candNoLang];
      return {
        intent,
        action: 'play_genre',
        entityType: 'genre',
        entityValue: genreId,
        language: effectiveGenreLang(genreId),
        normalizedText: normalized,
        confidence: 1.0,
      };
    }

    // Локальные артисты (точный → phon → русские падежи → алиасы)
    const artistMap = new Map<string, string>();
    const trackMap = new Map<string, string>();
    for (const t of library) {
      if (t.artist) {
        artistMap.set(t.artist.toLowerCase(), t.artist);
        artistMap.set(phon(t.artist), t.artist);
      }
      if (t.title && t.title.length >= 3) {
        const label = `${t.artist} — ${t.title}`;
        trackMap.set(t.title.toLowerCase(), label);
        trackMap.set(phon(t.title), label);
        if (t.artist) {
          const combined = `${t.artist} ${t.title}`.toLowerCase();
          trackMap.set(combined, label);
          trackMap.set(phon(combined), label);
        }
      }
    }

    const directArtist = artistMap.get(candidate) ?? artistMap.get(candPhon);
    if (directArtist) {
      return {
        intent,
        action: 'play_artist',
        entityType: 'artist',
        entityValue: directArtist,
        language,
        normalizedText: normalized,
        confidence: 0.98,
      };
    }

    for (const variant of russianCaseVariants(candidate)) {
      const hit = artistMap.get(variant) ?? artistMap.get(phon(variant));
      if (hit) {
        return {
          intent,
          action: 'play_artist',
          entityType: 'artist',
          entityValue: hit,
          language,
          normalizedText: normalized,
          confidence: 0.94,
        };
      }
    }

    // Вшитый словарь алиасов артистов (aliases.json)
    const resolveCanonical = (canon: string): string =>
      artistMap.get(canon.toLowerCase()) ?? artistMap.get(phon(canon)) ?? canon;

    const directAlias = artistAliases.get(candidate);
    if (directAlias) {
      return {
        intent,
        action: 'play_artist',
        entityType: 'artist',
        entityValue: resolveCanonical(directAlias),
        language,
        normalizedText: normalized,
        confidence: 0.98,
      };
    }

    for (const [aliasKey, canonical] of artistAliases.entries()) {
      if (phon(aliasKey) === candPhon) {
        return {
          intent,
          action: 'play_artist',
          entityType: 'artist',
          entityValue: resolveCanonical(canonical),
          language,
          normalizedText: normalized,
          confidence: 0.95,
        };
      }
    }

    for (const variant of russianCaseVariants(candidate)) {
      const hitAlias = artistAliases.get(variant);
      if (hitAlias) {
        return {
          intent,
          action: 'play_artist',
          entityType: 'artist',
          entityValue: resolveCanonical(hitAlias),
          language,
          normalizedText: normalized,
          confidence: 0.93,
        };
      }
    }

    // Точное/фонетическое совпадение по трекам в локальной библиотеке
    const directTrack = trackMap.get(candidate) ?? trackMap.get(candPhon);
    if (directTrack) {
      return {
        intent,
        action: 'play_track',
        entityType: 'track',
        entityValue: candidate,
        language,
        normalizedText: normalized,
        confidence: 0.96,
      };
    }

    // Поиск по локальной библиотеке (UNRESOLVED → play_search)
    const searchQuery =
      normalized
        .split(' ')
        .filter((w) => w && !searchNoise.has(w) && !(w in LANG_MODIFIERS))
        .join(' ')
        .trim() || candidate;

    return {
      intent,
      action: 'play_search',
      entityType: 'search',
      entityValue: searchQuery,
      language,
      normalizedText: normalized,
      confidence: 0.82,
    };
  }

  return { intent: 'UNKNOWN', action: 'fallback', normalizedText: normalized, confidence };
}

export function genreDisplayLabel(genreId: string, language?: 'russian' | 'not-russian'): string {
  const clean = genreId.toLowerCase().replace(/^genre:/, '').trim();
  const baseMap: Record<string, string> = {
    rusrock: 'русский рок',
    rock: 'рок',
    metal: 'метал',
    pop: 'поп',
    ruspop: 'поп',
    rusestrada: 'русскую эстраду',
    alternative: 'альтернативу',
    rap: 'рэп',
    rusrap: 'рэп',
    indie: 'инди',
    jazz: 'джаз',
    classical: 'классику',
    blues: 'блюз',
    folk: 'фолк',
    hardcore: 'хардкор',
    dnb: 'драм-н-бейс',
    trance: 'транс',
    house: 'хаус',
    postrock: 'пост-рок',
    shanson: 'шансон',
    rnb: 'ар-н-би',
    reggae: 'регги',
    ska: 'ска',
    industrial: 'индастриал',
    electro: 'электронику',
    electronic: 'электронику',
    electronics: 'электронику',
  };
  const base = baseMap[clean] ?? (clean || 'музыку');
  if (base.startsWith('русск') || base.startsWith('зарубеж')) return base;
  if (language === 'russian') return clean === 'shanson' ? 'русский шансон' : `русский ${base}`;
  if (language === 'not-russian') return `зарубежный ${base}`;
  return base;
}

export function matchGenreTracks(
  genreId: string,
  library: LocalTrackItem[],
  language?: 'russian' | 'not-russian',
): LocalTrackItem[] {
  const clean = genreId.toLowerCase().replace(/^genre:/, '').trim();
  const effectiveLang: 'russian' | 'not-russian' | undefined =
    language ?? (clean.startsWith('rus') || clean === 'shanson' ? 'russian' : undefined);

  const langPool = library.filter((t) => {
    if (effectiveLang === 'russian') return t.isRussian;
    if (effectiveLang === 'not-russian') return !t.isRussian;
    return true;
  });
  if (langPool.length === 0) return [];

  const hints = new Set<string>([clean, ...(genreTags[clean] ?? [])]);
  if (clean === 'electro') {
    ['electronic', 'electronics', 'edm', 'dance', 'house', 'techno', 'trance', 'dnb', 'dubstep'].forEach((t) =>
      hints.add(t),
    );
  } else if (clean === 'rusrock') {
    ['rusrock', 'rock', 'punk', 'postpunk', 'alternative', 'hardrock', 'folkrock', 'indie'].forEach((t) =>
      hints.add(t),
    );
  } else if (clean === 'rusestrada') {
    ['rusestrada', 'estrada', 'pop', 'ruspop'].forEach((t) => hints.add(t));
  }
  for (const [alias, tags] of Object.entries(genreTags)) {
    if (alias === clean || tags.includes(clean)) {
      tags.forEach((t) => hints.add(t));
    }
  }

  const matched = langPool.filter((t) => {
    const hay = `${t.genre} ${t.album}`.toLowerCase();
    return Array.from(hints).some((h) => hay.includes(h));
  });
  if (matched.length > 0) return matched;
  if (effectiveLang === 'russian' && (clean.startsWith('rus') || clean === 'shanson')) {
    return langPool;
  }
  return [];
}

export function matchMoodTracks(
  moodName: string,
  library: LocalTrackItem[],
  language?: 'russian' | 'not-russian',
): LocalTrackItem[] {
  const langPool = library.filter((t) => {
    if (language === 'russian') return t.isRussian;
    if (language === 'not-russian') return !t.isRussian;
    return true;
  });
  if (langPool.length === 0) return [];

  const m = moodName.toLowerCase();
  const hints =
    m.includes('энерг') || m.includes('бодр') || m.includes('агресс')
      ? ['rock', 'metal', 'punk', 'dnb', 'dance', 'electro']
      : m.includes('спокой') || m.includes('расслаб') || m.includes('мечтат')
        ? ['classical', 'jazz', 'ambient', 'indie', 'acoustic']
        : m.includes('груст') || m.includes('мрач')
          ? ['blues', 'post', 'indie', 'rock', 'dark']
          : ['pop', 'dance', 'funk'];

  const matched = langPool.filter((t) => {
    const hay = `${t.genre} ${t.album} ${t.title}`.toLowerCase();
    return hints.some((h) => hay.includes(h));
  });
  return matched.length > 0 ? matched : langPool;
}

export function searchLibraryTracks(
  query: string,
  library: LocalTrackItem[],
  language?: 'russian' | 'not-russian',
): LocalTrackItem[] {
  const q = query.toLowerCase().replace(/ё/g, 'е').trim();
  if (!q) return [];
  const qPhon = phon(q);
  const pool = library.filter((t) => {
    if (language === 'russian') return t.isRussian;
    if (language === 'not-russian') return !t.isRussian;
    return true;
  });

  const scored: Array<{ track: LocalTrackItem; score: number }> = [];
  for (const t of pool) {
    const titleLow = t.title.toLowerCase().replace(/ё/g, 'е');
    const artistLow = t.artist.toLowerCase().replace(/ё/g, 'е');
    const combined = `${artistLow} ${titleLow}`.trim();
    let score = 0;
    if (titleLow === q || artistLow === q || combined === q) {
      score = 1.0;
    } else if (combined.includes(q) || phon(titleLow) === qPhon || phon(artistLow) === qPhon) {
      score = 0.94;
    } else {
      score = Math.max(ratio(q, titleLow), ratio(q, artistLow), ratio(qPhon, phon(titleLow)), ratio(qPhon, phon(artistLow)));
    }
    if (score >= 0.72) scored.push({ track: t, score });
  }
  return scored.sort((a, b) => b.score - a.score).map((x) => x.track);
}

const SIMILAR_GENRE_BUCKETS: Array<{
  canonical: string;
  tokens: string[];
  neighbors: string[];
}> = [
  {
    canonical: 'metal',
    tokens: ['metal', 'classicmetal', 'heavy', 'numetal', 'thrash', 'death', 'black', 'power', 'metalcore', 'hardcore', 'industrial', 'метал'],
    neighbors: ['rock'],
  },
  {
    canonical: 'rock',
    tokens: ['rock', 'rusrock', 'punk', 'postpunk', 'postrock', 'alternative', 'grunge', 'folkrock', 'ska', 'рок'],
    neighbors: ['metal', 'indie'],
  },
  {
    canonical: 'indie',
    tokens: ['indie', 'folk', 'acoustic', 'shoegaze', 'инди'],
    neighbors: ['rock'],
  },
  {
    canonical: 'electronic',
    tokens: ['electronic', 'electronics', 'electro', 'edm', 'dance', 'house', 'techno', 'trance', 'dnb', 'dubstep', 'synthwave', 'phonk'],
    neighbors: ['pop'],
  },
  {
    canonical: 'pop',
    tokens: ['pop', 'ruspop', 'rusestrada', 'estrada', 'disco', 'поп'],
    neighbors: ['electronic'],
  },
  {
    canonical: 'rap',
    tokens: ['rap', 'rusrap', 'hip-hop', 'hip', 'trap', 'drill', 'рэп'],
    neighbors: [],
  },
  {
    canonical: 'jazz',
    tokens: ['jazz', 'blues', 'lofi', 'джаз', 'блюз'],
    neighbors: ['ambient'],
  },
  {
    canonical: 'ambient',
    tokens: ['classical', 'ambient', 'neoclassical', 'piano', 'instrumental', 'chill'],
    neighbors: ['jazz'],
  },
  {
    canonical: 'shanson',
    tokens: ['shanson', 'chanson', 'шансон'],
    neighbors: [],
  },
];

function resolveGenreBucketsForSimilar(rawGenre: string): string[] {
  const clean = rawGenre.toLowerCase().replace(/ё/g, 'е').trim();
  if (!clean) return [];
  const words = clean.split(/[\s,;/|&+_-]+/).filter(Boolean);
  const found: string[] = [];
  for (const word of words) {
    for (const bucket of SIMILAR_GENRE_BUCKETS) {
      if (bucket.tokens.includes(word) && !found.includes(bucket.canonical)) {
        found.push(bucket.canonical);
      }
    }
  }
  return found;
}

export interface SimilarQueueOptions {
  excludeIds?: Set<string>;
  blacklistedIds?: Set<string>;
  blacklistedArtists?: Set<string>;
  likedIds?: Set<string>;
  artistWeights?: Record<string, number>;
  language?: 'russian' | 'not-russian';
  limit?: number;
}

export function buildSimilarTracksQueue(
  seedTrack: LocalTrackItem,
  library: LocalTrackItem[],
  options: SimilarQueueOptions = {},
): LocalTrackItem[] {
  const limit = options.limit ?? 24;
  if (library.length === 0 || limit <= 0) return [];

  const excludeIds = options.excludeIds ?? new Set<string>();
  const blacklistedIds = options.blacklistedIds ?? new Set<string>();
  const blacklistedArtists = options.blacklistedArtists ?? new Set<string>();
  const likedIds = options.likedIds ?? new Set<string>();
  const artistWeights = options.artistWeights ?? {};

  const excludedKeys = new Set<string>([
    `${seedTrack.artist.toLowerCase()}::${seedTrack.title.toLowerCase()}`,
  ]);
  for (const t of library) {
    if (excludeIds.has(t.id)) {
      excludedKeys.add(`${t.artist.toLowerCase()}::${t.title.toLowerCase()}`);
    }
  }

  const deduped = new Map<string, LocalTrackItem>();
  for (const t of library) {
    if (t.id === seedTrack.id || excludeIds.has(t.id)) continue;
    if (blacklistedIds.has(t.id)) continue;
    const artistKey = t.artist.toLowerCase().trim();
    if (artistKey && blacklistedArtists.has(artistKey)) continue;
    if (options.language === 'russian' && !t.isRussian) continue;
    if (options.language === 'not-russian' && t.isRussian) continue;
    const tKey = `${artistKey}::${t.title.toLowerCase().trim()}`;
    if (excludedKeys.has(tKey)) continue;
    if (!deduped.has(tKey)) deduped.set(tKey, t);
  }
  if (deduped.size === 0) return [];

  const seedArtist = seedTrack.artist.toLowerCase().trim();
  const seedBuckets = resolveGenreBucketsForSimilar(seedTrack.genre);
  const seedPrimary = seedBuckets[0] ?? '';
  const seedNeighbors = new Set<string>();
  for (const b of seedBuckets) {
    const def = SIMILAR_GENRE_BUCKETS.find((x) => x.canonical === b);
    def?.neighbors.forEach((n) => seedNeighbors.add(n));
  }

  interface Candidate {
    track: LocalTrackItem;
    artistKey: string;
    isSameArtist: boolean;
    baseScore: number;
  }

  const remaining: Candidate[] = [];
  for (const cand of deduped.values()) {
    const candArtist = cand.artist.toLowerCase().trim();
    const candBuckets = resolveGenreBucketsForSimilar(cand.genre);
    const candPrimary = candBuckets[0] ?? '';

    const isSameArtist =
      Boolean(seedArtist && candArtist) &&
      (candArtist === seedArtist ||
        (seedArtist.length >= 4 &&
          candArtist.length >= 4 &&
          (candArtist.includes(seedArtist) || seedArtist.includes(candArtist))));

    let score = 1.8;
    if (seedBuckets.length > 0 && candBuckets.length > 0) {
      if (candPrimary === seedPrimary) {
        score = 12.0;
      } else if (candBuckets.some((b) => seedBuckets.includes(b))) {
        score = 9.0;
      } else if (seedNeighbors.has(candPrimary) || candBuckets.some((b) => seedNeighbors.has(b))) {
        score = 6.0;
      } else {
        score = 0.25;
      }
    }

    if (isSameArtist) score += 7.5;
    if (seedTrack.album && cand.album && !isSameArtist && seedTrack.album.toLowerCase() === cand.album.toLowerCase()) {
      score += 4.0;
    }

    if (!options.language) {
      const instrumentalSeed = seedPrimary === 'ambient' || seedPrimary === 'electronic' || seedPrimary === 'jazz';
      score *= cand.isRussian === seedTrack.isRussian ? 1.45 : instrumentalSeed ? 0.9 : 0.72;
    }

    if (seedTrack.synthMood && cand.synthMood) {
      if (seedTrack.synthMood === cand.synthMood) {
        score *= 1.28;
      } else if (
        (seedTrack.synthMood === 'rock' && cand.synthMood === 'calm') ||
        (seedTrack.synthMood === 'calm' && (cand.synthMood === 'rock' || cand.synthMood === 'dark'))
      ) {
        score *= 0.45;
      }
    }

    if (likedIds.has(cand.id)) score *= 1.22;
    const w = artistWeights[candArtist] ?? 0;
    score *= Math.max(0.78, Math.min(1.26, 1.0 + w * 0.06));

    remaining.push({
      track: cand,
      artistKey: candArtist,
      isSameArtist,
      baseScore: Math.max(0.05, score),
    });
  }

  const result: LocalTrackItem[] = [];
  const recentArtists: string[] = seedArtist ? [seedArtist] : [];
  let sameSeedArtistPicked = 0;

  while (result.length < limit && remaining.length > 0) {
    const hasOtherArtists = remaining.some((c) => !c.isSameArtist);
    let bestIdx = 0;
    let bestScore = -1;

    for (let i = 0; i < remaining.length; i++) {
      const c = remaining[i];
      let s = c.baseScore;
      if (c.isSameArtist && sameSeedArtistPicked >= 3 && hasOtherArtists) {
        s *= 0.05;
      }
      if (c.artistKey) {
        const revIdx = [...recentArtists].reverse().indexOf(c.artistKey);
        if (revIdx === 0) s *= 0.08;
        else if (revIdx === 1) s *= 0.22;
        else if (revIdx === 2) s *= 0.48;
      }
      s *= 0.94 + Math.random() * 0.12;
      if (s > bestScore) {
        bestScore = s;
        bestIdx = i;
      }
    }

    const [picked] = remaining.splice(bestIdx, 1);
    result.push(picked.track);
    if (picked.isSameArtist) sameSeedArtistPicked++;
    if (picked.artistKey) {
      recentArtists.push(picked.artistKey);
      if (recentArtists.length > 5) recentArtists.shift();
    }
  }

  return result;
}

const DEFAULT_FALLBACKS: Record<string, string> = {
  WAKE: 'Слушаю',
  WAKE_SHORT: 'Да?',
  WAKE_REPEAT: 'Я здесь, слушаю',
  MORNING_GREETING: 'Доброе утро, слушаю',
  EVENING_GREETING: 'Добрый вечер, слушаю',
  NIGHT_GREETING: 'Доброй ночи, слушаю',
  LONG_SILENCE_RETURN: 'С возвращением, слушаю',
  PLAY_WAVE: 'Включаю вашу локальную волну',
  PLAY_WAVE_RUSSIAN: 'Включаю русскую волну',
  PLAY_WAVE_FOREIGN: 'Включаю зарубежную волну',
  PLAY_ARTIST: 'Включаю {artist}',
  PLAY_GENRE: 'Включаю {genre}',
  PLAY_MOOD: 'Включаю {mood}',
  PLAY_TRACK: 'Включаю {title}',
  PLAY_LOCAL_LIKED: 'Включаю ваши любимые треки',
  PLAY_LOCAL_LIKED_EMPTY: 'В локальном плейлисте пока пусто',
  PLAY_SEARCH_FOUND: 'Включаю {artist} — {title}',
  PLAY_SEARCH_NOT_FOUND: 'В локальной медиатеке не нашёл: {query}',
  LIKE_ADDED: 'Сохранил в любимые: {artist} — {title}',
  LIKE_ALREADY: 'Уже в любимых: {artist} — {title}',
  DISLIKE_ADDED: 'Убрал: {artist} — {title}',
  DISLIKE_ALREADY: 'Этот трек уже убран',
  NEXT_TRACK: 'Дальше',
  PREV_TRACK: 'Предыдущий трек',
  PAUSE: 'Пауза',
  RESUME: 'Продолжаю',
  STOP: 'Остановил воспроизведение',
  VOLUME_UP: 'Сделал громче',
  VOLUME_DOWN: 'Сделал тише',
  VOLUME_SET: 'Громкость {value}',
  VOLUME_MAX: 'Громкость на максимум',
  NOW_PLAYING: 'Сейчас играет {artist} — {title}',
  NO_TRACK_PLAYING: 'Сейчас ничего не играет',
  HELLO: '{greeting}, слушаю',
  THANKS: 'Всегда к вашим услугам',
  WHO_ARE_YOU: '{identity_about}',
  WHAT_CAN_YOU_DO: '{identity_can}',
  HOW_ARE_YOU: 'Работаю стабильно, готов к музыке',
  CANCELLED: 'Хорошо, оставляю в волне',
  NOT_UNDERSTOOD: 'Не распознал музыкальную команду, попробуйте «включи рок» или «моя волна»',
};

const recentPhrases: string[] = [];
let lastWakeAtMs = 0;
let lastWakeBucket: string | null = null;

function bucketForHour(hour: number): 'morning' | 'day' | 'evening' | 'night' {
  if (hour >= 6 && hour <= 11) return 'morning';
  if (hour >= 12 && hour <= 17) return 'day';
  if (hour >= 18 && hour <= 22) return 'evening';
  return 'night';
}

function greetingForHour(hour: number): string {
  const b = bucketForHour(hour);
  if (b === 'morning') return 'Доброе утро';
  if (b === 'day') return 'Добрый день';
  if (b === 'evening') return 'Добрый вечер';
  return 'Доброй ночи';
}

export function pickWakeReply(hour = new Date().getHours(), nowMs = Date.now()): MaksVoiceReply {
  const bucket = bucketForHour(hour);
  const elapsedMs = lastWakeAtMs > 0 ? Math.max(0, nowMs - lastWakeAtMs) : Number.MAX_SAFE_INTEGER;
  const isRepeat = lastWakeAtMs > 0 && elapsedMs <= 18_000;
  const isFirstInBucket = lastWakeBucket !== bucket;
  const isLongSilence = lastWakeAtMs > 0 && elapsedMs >= 45 * 60 * 1000;

  lastWakeAtMs = nowMs;
  lastWakeBucket = bucket;

  let phraseSet = 'WAKE';
  if (isRepeat) {
    phraseSet = 'WAKE_REPEAT';
  } else if (isFirstInBucket || isLongSilence) {
    if (bucket === 'morning') phraseSet = 'MORNING_GREETING';
    else if (bucket === 'evening') phraseSet = 'EVENING_GREETING';
    else if (bucket === 'night') phraseSet = 'NIGHT_GREETING';
    else phraseSet = isLongSilence ? 'LONG_SILENCE_RETURN' : 'WAKE';
  } else if (Math.random() < 0.35) {
    phraseSet = 'WAKE_SHORT';
  }

  return pickPersonalityReply(phraseSet, {}, undefined, hour);
}

export function pickPersonalityReply(
  phraseSet: string,
  params: Record<string, string> = {},
  fallback?: string,
  hour = new Date().getHours(),
): MaksVoiceReply {
  const isNight = hour >= 23 || hour < 6;
  const key = isNight && allResponses[`${phraseSet}_NIGHT`] ? `${phraseSet}_NIGHT` : phraseSet;
  const rawEntries = allResponses[key] ?? [];
  const entries = rawEntries.filter((e) => {
    const clean = cleanSpeechText(e.text);
    if (!clean) return false;
    if (key.startsWith('WAKE') && clean.toLowerCase().includes('макс')) return false;
    return true;
  });

  let chosen: PhraseOption | undefined;
  if (entries.length > 0) {
    const byTime = isNight
      ? entries.filter((e) => Boolean(e.night) || e.style === 'night' || Boolean(e.drowsy))
      : entries.filter((e) => !e.night && !e.drowsy && e.style !== 'night');
    const pool = byTime.length > 0 ? byTime : entries;
    const fresh = pool.filter((e) => !recentPhrases.includes(e.text));
    const list = fresh.length > 0 ? fresh : pool;
    const total = list.reduce((acc, e) => acc + Math.max(0.1, e.weight ?? 1), 0);
    let r = Math.random() * total;
    for (const item of list) {
      r -= Math.max(0.1, item.weight ?? 1);
      if (r <= 0) {
        chosen = item;
        break;
      }
    }
    chosen ??= list[0];
    recentPhrases.push(chosen.text);
    if (recentPhrases.length > 5) recentPhrases.shift();
  }

  const enriched: Record<string, string> = {
    greeting: greetingForHour(hour),
    identity_about: IDENTITY_ABOUT,
    identity_can: IDENTITY_CAN,
    ...params,
  };
  if (enriched.level && !enriched.value) enriched.value = enriched.level;
  if (enriched.value && !enriched.level) enriched.level = enriched.value;

  let template = chosen?.text ?? fallback ?? DEFAULT_FALLBACKS[phraseSet] ?? '';
  for (const [k, v] of Object.entries(enriched)) {
    template = template.replaceAll(`{${k}}`, v);
  }
  template = template.replace(/\{[a-zA-Z0-9_]+\}/g, '').trim();

  const baseRate = isNight ? 0.94 : 1.04;
  const pct = chosen?.rate ? Number(chosen.rate.replace(/[%+]/g, '')) : 0;
  const speechRate = Number.isFinite(pct) ? Math.min(1.3, Math.max(0.8, baseRate * (1 + pct / 100))) : baseRate;

  const basePitch = isNight ? 0.92 : 0.96;
  const hz = chosen?.pitch ? Number(chosen.pitch.replace(/hz|\+/gi, '')) : 0;
  const speechPitch = Number.isFinite(hz) ? Math.min(1.2, Math.max(0.8, basePitch + hz / 150)) : basePitch;

  return {
    displayText: cleanSpeechText(template),
    emotion: chosen?.emotion ?? 'neutral',
    speechRate,
    speechPitch,
  };
}

export const DEMO_LOCAL_LIBRARY: LocalTrackItem[] = [
  {
    id: 'demo-1',
    artist: 'Ария',
    title: 'Штиль',
    album: 'Химера',
    genre: 'rusrock metal',
    durationSec: 218,
    isRussian: true,
    synthRootHz: 146.83,
    synthMood: 'rock',
  },
  {
    id: 'demo-2',
    artist: 'Ария',
    title: 'Беспечный ангел',
    album: 'Штиль',
    genre: 'rusrock metal',
    durationSec: 240,
    isRussian: true,
    synthRootHz: 164.81,
    synthMood: 'rock',
  },
  {
    id: 'demo-3',
    artist: 'Король и Шут',
    title: 'Лесник',
    album: 'Будь как дома, Путник',
    genre: 'rusrock punk',
    durationSec: 192,
    isRussian: true,
    synthRootHz: 196.0,
    synthMood: 'upbeat',
  },
  {
    id: 'demo-4',
    artist: 'Кино',
    title: 'Группа крови',
    album: 'Группа крови',
    genre: 'rusrock postpunk',
    durationSec: 285,
    isRussian: true,
    synthRootHz: 130.81,
    synthMood: 'dark',
  },
  {
    id: 'demo-5',
    artist: 'Сплин',
    title: 'Выхода нет',
    album: 'Гранатовый альбом',
    genre: 'rusrock indie',
    durationSec: 226,
    isRussian: true,
    synthRootHz: 174.61,
    synthMood: 'dark',
  },
  {
    id: 'demo-6',
    artist: 'Ludovico Einaudi',
    title: 'Experience',
    album: 'In a Time Lapse',
    genre: 'classical ambient',
    durationSec: 315,
    isRussian: false,
    synthRootHz: 220.0,
    synthMood: 'calm',
  },
  {
    id: 'demo-7',
    artist: 'Daft Punk',
    title: 'Instant Crush',
    album: 'Random Access Memories',
    genre: 'electronics pop dance',
    durationSec: 337,
    isRussian: false,
    synthRootHz: 185.0,
    synthMood: 'upbeat',
  },
  {
    id: 'demo-8',
    artist: 'Metallica',
    title: 'Nothing Else Matters',
    album: 'Metallica',
    genre: 'rock metal classicmetal',
    durationSec: 388,
    isRussian: false,
    synthRootHz: 164.81,
    synthMood: 'rock',
  },
];
