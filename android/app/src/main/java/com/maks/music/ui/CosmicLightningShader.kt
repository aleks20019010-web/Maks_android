package com.maks.music.ui

/**
 * AGSL-шейдер «космическая туманность с молниями» (Android 13+).
 * Униформы те же, что передаёт LiveMeshGradientBackground в MaksScreen.kt.
 *
 * - цвета: c1, c2, c3 плавно перетекают из обложки с сохранением насыщенности (mixVivid)
 *   и контрастным балансом (iContrastMode > 0 — тёмные разломы для светлых обложек, < 0 — яркие всполохи для тёмных);
 * - объёмная глубокая туманность без «пыльного» серого налёта;
 * - двухуровневые живые энергетические молнии с мягким свечением, плавным появлением/затуханием
 *   и ощущением потока энергии от обложки трека;
 * - музыка: iBass — пульсация и дыхание от обложки, iMid — турбулентность потоков,
 *   iHigh — мерцание частиц, iAccent — яркие вспышки разрядов.
 */
internal const val COSMIC_LIGHTNING_AGSL_V2 = """
    uniform float2 iResolution;
    uniform float iTime;
    uniform float iIntensity;
    uniform float iBass;
    uniform float iMid;
    uniform float iHigh;
    uniform float iAccent;
    uniform float2 iFlow;
    uniform float iContrastMode;
    uniform float iLite;
    uniform float3 c1;
    uniform float3 c2;
    uniform float3 c3;
    uniform float3 cCore;

    float hash21(float2 p) {
        float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
        p3 += dot(p3, float3(p3.y, p3.z, p3.x) + 33.33);
        return fract((p3.x + p3.y) * p3.z);
    }

    float vnoise(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        float2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
        float a = hash21(i);
        float b = hash21(i + float2(1.0, 0.0));
        float c = hash21(i + float2(0.0, 1.0));
        float d = hash21(i + float2(1.0, 1.0));
        return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
    }

    float2 rot2(float2 p) {
        return float2(0.8 * p.x - 0.6 * p.y, 0.6 * p.x + 0.8 * p.y);
    }

    float fbm(float2 p, int n, float gain) {
        float a = 0.5;
        float s = 0.0;
        float norm = 0.0;
        for (int i = 0; i < 6; i++) {
            if (i >= n) break;
            s += a * vnoise(p);
            norm += a;
            p = rot2(p) * 2.02 + float2(17.3, 9.1);
            a *= gain;
        }
        return s / max(norm, 0.001);
    }

    // Сглаженный вихревой fbm: даёт текучие изогнутые разряды без резких пиксельных изломов
    float wfbm(float2 p, int n, float gain, float warp) {
        float a = 0.5;
        float s = 0.0;
        float norm = 0.0;
        for (int i = 0; i < 5; i++) {
            if (i >= n) break;
            float nn = vnoise(p);
            s += a * nn;
            norm += a;
            p += (nn - 0.5) * warp * float2(1.15, 0.85);
            p = rot2(p) * 2.04 + float2(13.7, 7.9);
            a *= gain;
        }
        return s / max(norm, 0.001);
    }

    float3 lift(float3 c, float minPeak) {
        float pk = max(max(c.r, c.g), c.b);
        return c * (max(minPeak, pk) / max(pk, 0.001));
    }

    // Чистое смешивание цветов без провала в пыльный серо-бурый тон на стыках
    float3 mixVivid(float3 a, float3 b, float t) {
        float minA = min(min(a.r, a.g), a.b);
        float maxA = max(max(a.r, a.g), a.b);
        float minB = min(min(b.r, b.g), b.b);
        float maxB = max(max(b.r, b.g), b.b);

        float3 m = mix(a, b, t);
        float curChroma = max(max(m.r, m.g), m.b) - min(min(m.r, m.g), m.b);
        float targetChroma = max(mix(maxA - minA, maxB - minB, t), 0.001);
        float oppFactor = 1.0 - clamp(curChroma / targetChroma, 0.0, 1.0);
        float tCrisp = mix(t, smoothstep(0.36, 0.64, t), oppFactor * 0.82);

        float3 m2 = mix(a, b, tCrisp);
        float targetMin = mix(minA, minB, tCrisp);
        float targetMax = mix(maxA, maxB, tCrisp);
        float min2 = min(min(m2.r, m2.g), m2.b);

        float3 clean = max(m2 - float3(max(min2 - targetMin, 0.0) * 0.88), float3(0.0));
        float cm = max(max(clean.r, clean.g), clean.b);
        if (cm > 0.001) {
            clean *= clamp(targetMax / cm, 0.92, 2.35);
        }
        return clean;
    }

    half4 main(float2 fragCoord) {
        float2 res = max(iResolution, float2(1.0));
        float2 uv = fragCoord / res;
        if (uv.y > 0.945) return half4(0.0, 0.0, 0.0, 1.0);

        float aspect = res.x / res.y;
        float t = iTime * 0.68;
        float bottomFade = 1.0 - smoothstep(0.57, 0.95, uv.y);
        float light = clamp(iContrastMode, 0.0, 1.0);
        float dark = clamp(-iContrastMode, 0.0, 1.0);
        bool lite = iLite > 0.5;

        // Координаты с фокусом на центре обложки трека
        float2 coverOrigin = float2(0.50, 0.225);
        float2 pc = float2((uv.x - coverOrigin.x) * aspect, uv.y - coverOrigin.y);
        float coverDist = length(pc);
        float2 p = float2((uv.x - 0.50) * aspect, uv.y - 0.36);

        // Живое плавное течение с постоянной компонентой iFlow и мягким дыханием от баса
        float2 flowVec = iFlow * 0.42;
        float2 drift = float2(0.45 * sin(t * 0.32), 0.38 * cos(t * 0.27)) + flowVec;
        float2 b = p * (2.05 * (1.0 - iBass * 0.045));

        float w1 = fbm(b * 0.85 + drift * 0.85 + float2(3.1, 1.7), 3, 0.5);
        float w2 = fbm(b * 0.85 - float2(drift.y, -drift.x) * 0.78 + float2(8.4, 5.2), 3, 0.5);
        float2 q = b + (float2(w1, w2) - 0.5) * (1.15 + iMid * 0.36);

        // Чистые цвета обложки + учёт светлого/тёмного контраста
        float3 cA = lift(c1, 0.90);
        float3 cB = lift(c2, 0.90);
        float3 cC = mix(lift(c3, 0.90), c3, light * 0.82);

        // Перетекающие вихревые зоны цветов c1, c2, c3 по всему экрану
        float orbit1 = 0.5 + 0.5 * sin(q.x * 1.45 - q.y * 1.15 + t * 0.48 + (w1 - 0.5) * 2.4);
        float orbit2 = 0.5 + 0.5 * cos(q.x * 1.25 + q.y * 1.55 - t * 0.41 + (w2 - 0.5) * 2.4);
        float3 cloudHue = mixVivid(cA, cB, smoothstep(0.18, 0.82, orbit1));
        float3 vividHue = mixVivid(cloudHue, cC, smoothstep(0.28, 0.86, orbit2) * (0.48 + 0.38 * dark));

        float wisp = 0.0;
        float mass = 0.0;
        float vDeep = 0.0;
        float vNear = 0.0;
        float halo = 0.0;

        if (bottomFade > 0.03) {
            // Объёмные облака туманности
            float cn = wfbm(q * 1.35 + drift * 0.75, lite ? 3 : 4, 0.54, 0.42);
            wisp = pow(clamp(1.0 - abs(cn * 2.0 - 1.0), 0.0, 1.0), 1.65);
            mass = smoothstep(0.28, 0.76, fbm(q * 0.78 + drift * 0.65, 4, 0.52));

            // Импульс энергии, исходящий от обложки трека
            float radialPulse = 0.72 + 0.28 * sin(coverDist * 5.2 - t * 2.15 + w1 * 2.6);

            // Слой 1 (глубокие плавные энергетические русла внутри туманности)
            float2 qDeep = q * 1.05 + drift * 0.95 + float2(4.2, -2.7);
            float n0 = wfbm(qDeep, lite ? 3 : 4, 0.54, 0.46);
            float d0 = abs(n0 - 0.5);
            float life0 = smoothstep(0.12, 0.88, 0.5 + 0.5 * sin(q.x * 1.3 + q.y * 1.1 - t * 0.95 + w2 * 3.0));
            vDeep = clamp(0.0048 / (d0 + 0.0038), 0.0, 1.85) * (0.45 + 0.55 * life0) * radialPulse;
            halo += exp(-d0 * 7.2) * 0.42 * (0.55 + 0.45 * life0);

            // Слой 2 (передний объёмный слой ветвящихся плазменных молний с мягким жизненным циклом)
            float2 qNear = q * (lite ? 1.55 : 1.75) - drift * 1.25 + float2(-6.1, 3.8);
            float n1 = wfbm(qNear, lite ? 3 : 4, 0.56, 0.64);
            float d1 = abs(n1 - 0.5);
            float life1 = smoothstep(0.18, 0.92, 0.5 + 0.5 * cos(q.x * 1.9 - q.y * 1.6 + t * 1.25 + w1 * 3.4));
            vNear = clamp(0.0036 / (d1 + 0.0030), 0.0, 2.15) * (0.35 + 0.65 * life1) * radialPulse;
            halo += exp(-d1 * 8.8) * 0.34 * (0.45 + 0.55 * life1);
        }

        // На светлых обложках глубокий c3 дополнительно вырезает тёмные космические разломы
        float darkRift = 1.0 - light * 0.56 * smoothstep(0.32, 0.85, orbit2);
        float bm = 0.72 + iBass * 0.42 + iAccent * 0.55;

        // Глубокий чистый космос + сочная объёмная туманность без серой дымки
        float3 spaceVoid = float3(0.004, 0.003, 0.014);
        float cloudStrength = (0.16 + 0.78 * mass + 0.40 * wisp) * darkRift;
        float3 neb = spaceVoid + vividHue * (cloudStrength * 0.80);

        // Тёмный контрастный штрих c3 в просветах для светлых обложек / светлый неон для тёмных
        neb += cC * (light * 0.22 * smoothstep(0.45, 0.90, orbit2) * (1.0 - mass * 0.6));

        // Мягкое свечение плазменного ореола и цветные молнии с живым ядром
        float3 boltTint = mixVivid(vividHue, cC, 0.30 + 0.25 * dark);
        neb += boltTint * (halo * (0.35 + 0.65 * mass) * 0.46);

        float3 deepCoreTint = mixVivid(boltTint, cCore, 0.30);
        float3 nearCoreTint = mixVivid(boltTint, cCore, 0.52);
        neb += deepCoreTint * (vDeep * bm * (0.48 + 0.52 * mass) * 0.52);
        neb += nearCoreTint * (vNear * bm * (0.42 + 0.58 * mass) * 0.62);

        // Энергетическое гало, расходящееся от обложки трека
        float aura = exp(-coverDist * (2.15 - iBass * 0.34));
        neb += mixVivid(cA, cB, 0.5 + 0.5 * sin(t * 0.75)) * (aura * (0.18 + iBass * 0.14 + iAccent * 0.18) * (1.0 - 0.22 * light));

        // Дрейфующие светящиеся космические частицы
        float2 starFlow = float2(flowVec.x * 2.6, flowVec.y * 2.6);
        float2 g = float2(uv.x * aspect * 30.0, uv.y * 30.0) + starFlow;
        float h = hash21(floor(g));
        float2 f2 = fract(g) - 0.5;
        float star = step(0.958, h) * exp(-dot(f2, f2) * 76.0)
            * (0.45 + 0.55 * sin(t * 2.6 + h * 48.0)) * (0.65 + iHigh * 1.15);
        neb += mixVivid(vividHue, cCore, 0.65) * (star * 0.72);

        // Чистота и глубина оттенков без выцветания в пастельную кашу (никакого exp-обесцвечивания)
        float luma = dot(neb, float3(0.299, 0.587, 0.114));
        neb = max(mix(float3(luma), neb, 1.32), float3(0.0));
        float minChan = min(min(neb.r, neb.g), neb.b);
        float maxChan = max(max(neb.r, neb.g), neb.b);
        neb = max(neb - float3(minChan * 0.22 * (1.0 - maxChan * 0.55)), float3(0.0));

        float peak = max(max(neb.r, neb.g), neb.b);
        if (peak > 0.94) {
            float softPeak = 0.94 + (peak - 0.94) / (1.0 + (peak - 0.94) * 2.4);
            neb *= softPeak / peak;
        }

        // Лёгкая защита читаемости верхнего статус-бара и названия трека
        float guardFloor = mix(0.90, 0.78, light);
        float statusGuard = guardFloor + (1.0 - guardFloor) * smoothstep(0.015, 0.095, uv.y);
        float titleGuard = (guardFloor + 0.04) + (0.96 - guardFloor) * smoothstep(0.015, 0.095, abs(uv.y - 0.41));
        float accentPulse = 1.0 + iAccent * 0.16 + iHigh * 0.06;

        float3 finalRgb = neb * (statusGuard * titleGuard * bottomFade * iIntensity * accentPulse);
        finalRgb = max(finalRgb, spaceVoid * bottomFade);
        return half4(clamp(finalRgb, 0.0, 1.0), 1.0);
    }
"""
