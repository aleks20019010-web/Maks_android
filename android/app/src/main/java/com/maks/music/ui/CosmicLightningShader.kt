package com.maks.music.ui

/**
 * AGSL-шейдер «космическая туманность с молниями» (Android 13+).
 * Уникформы те же, что у старого COSMIC_LIGHTNING_NETWORK_AGSL, + необязательный iLite.
 *
 * - цвета: c1 → c2 → c3 вдоль диагонали (берутся из обложки), cCore — яркие искры жил;
 * - тонкие рваные светящиеся жилы (ridged-контуры fbm с доменным варпом);
 * - музыка: iBass — дыхание/яркость жил, iMid — сила турбулентности, iHigh — звёзды,
 *   iAccent — вспышки жил; всё сглаживается в Kotlin;
 * - нижний край плавно уходит в чёрный (bottomFade), как раньше.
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
            p = rot2(p) * 2.03 + float2(17.3, 9.1);
            a *= gain;
        }
        return s * (1.0 - pow(0.5, float(n))) / max(norm, 0.001);
    }

    // fbm с самозавихрением: контуры получаются рваными на всех масштабах
    float wfbm(float2 p, int n, float gain, float warp) {
        float a = 0.5;
        float s = 0.0;
        float norm = 0.0;
        for (int i = 0; i < 5; i++) {
            if (i >= n) break;
            float nn = vnoise(p);
            s += a * nn;
            norm += a;
            p += (nn - 0.5) * warp * float2(1.3, 0.9);
            p = rot2(p) * 2.1 + float2(17.3, 9.1);
            a *= gain;
        }
        return s * (1.0 - pow(0.5, float(n))) / max(norm, 0.001);
    }

    float3 lift(float3 c, float minPeak) {
        float pk = max(max(c.r, c.g), c.b);
        return c * (max(minPeak, pk) / max(pk, 0.001));
    }

    // Плавное смешивание без провала в серо-бурый тон
    float3 mixVivid(float3 a, float3 b, float t) {
        float3 m = mix(a, b, t);
        float targetMax = mix(max(max(a.r, a.g), a.b), max(max(b.r, b.g), b.b), t);
        float targetMin = mix(min(min(a.r, a.g), a.b), min(min(b.r, b.g), b.b), t);
        float mn = min(min(m.r, m.g), m.b);
        float3 clean = max(m - float3(max(mn - targetMin, 0.0) * 0.9), float3(0.0));
        float cm = max(max(clean.r, clean.g), clean.b);
        if (cm > 0.001) clean *= clamp(targetMax / cm, 0.9, 2.2);
        return clean;
    }

    half4 main(float2 fragCoord) {
        float2 res = max(iResolution, float2(1.0));
        float2 uv = fragCoord / res;
        if (uv.y > 0.945) return half4(0.0, 0.0, 0.0, 1.0);

        float aspect = res.x / res.y;
        float t = iTime;
        float bottomFade = 1.0 - smoothstep(0.57, 0.95, uv.y);
        float light = clamp(iContrastMode, 0.0, 1.0);
        bool lite = iLite > 0.5;

        float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.40);
        float2 b = p * (2.3 * (1.0 - iBass * 0.035));
        float2 drift = float2(0.35 * sin(t * 0.11), 0.30 * cos(t * 0.09))
            + 0.22 * float2(sin(iFlow.x * 0.7), cos(iFlow.y * 0.6));

        float w1 = fbm(b * 0.9 + drift + float2(3.1, 1.7), 3, 0.5);
        float w2 = fbm(b * 0.9 + float2(-drift.y, drift.x) + float2(8.4, 5.2), 3, 0.5);
        float2 q = b + (float2(w1, w2) - 0.5) * (1.25 + iMid * 0.35);

        // Цвета обложки вдоль диагонали
        float3 cA = lift(c1, 0.85);
        float3 cB = lift(c2, 0.85);
        float3 cC = lift(c3, 0.85);
        float s = clamp(0.5 + (p.x * 0.62 - p.y * 0.78) * 1.3 + (w1 - 0.5) * 1.0, 0.0, 1.0);
        float3 hue;
        if (s < 0.5) {
            hue = mixVivid(cA, cB, s / 0.5);
        } else {
            hue = mixVivid(cB, cC, (s - 0.5) / 0.5);
        }

        float wisp = 0.0;
        float mass = 0.0;
        float v = 0.0;
        float halo = 0.0;
        if (bottomFade > 0.03) {
            // Дымка-туманность
            float cn = wfbm(q * 1.6 + drift, lite ? 4 : 5, 0.55, 0.5);
            wisp = pow(clamp(1.0 - abs(cn * 2.0 - 1.0), 0.0, 1.0), 2.2);
            mass = smoothstep(0.35, 0.70, fbm(q * 0.9 + drift, 4, 0.5));

            // Жилы-молнии: крупные длинные + мелкие рваные
            for (int k = 0; k < 2; k++) {
                if (k == 1 && lite) break;
                float kk = float(k);
                float f = (k == 0) ? 0.8 : 2.0;
                float wt = (k == 0) ? 1.0 : 0.6;
                float wp = (k == 0) ? 0.5 : 1.2;
                float n = wfbm(q * f * 1.5 + drift * (1.0 + kk) + float2(5.0 * kk, -5.0 * kk),
                               lite ? 4 : 5, 0.58, wp);
                float d = abs(n - 0.5);
                v += clamp(0.0026 / (d + 0.0018), 0.0, 2.6) * wt;
                halo += exp(-d * 9.0) * wt * 0.3;
            }
        }
        float bm = 0.75 + iBass * 0.4 + iAccent * 0.5;

        float3 neb = float3(0.003, 0.002, 0.010)
            + pow(hue, float3(1.3)) * (wisp * (0.14 + 0.45 * mass) * (1.0 - 0.3 * light));
        neb += pow(hue, float3(1.2)) * (halo * (0.15 + 0.85 * mass) * 0.28);
        neb += (hue * 0.85 + cCore * 0.35) * (v * bm * (0.45 + 0.55 * mass) * 1.35);
        neb += float3(1.0) * (clamp(v - 1.2, 0.0, 2.0) * 0.25);

        // Слабое гало вокруг обложки (пульсирует в такт)
        float2 pc = float2((uv.x - 0.5) * aspect, uv.y - 0.225);
        float aura = exp(-length(pc) * (2.3 - iBass * 0.32));
        neb += hue * (aura * (0.04 + iBass * 0.07 + iAccent * 0.09) * (1.0 - 0.22 * light));

        // Звёзды
        float2 g = float2(uv.x * aspect * 38.0, uv.y * 38.0);
        float h = hash21(floor(g));
        float2 f2 = fract(g) - 0.5;
        float star = step(0.965, h) * exp(-dot(f2, f2) * 90.0)
            * (0.5 + 0.5 * sin(t * 2.0 + h * 50.0)) * (0.7 + iHigh * 1.2);
        neb += cCore * (star * 0.9);

        neb = float3(1.0) - exp(-neb * 1.9);

        float guardFloor = mix(0.90, 0.78, light);
        float statusGuard = guardFloor + (1.0 - guardFloor) * smoothstep(0.015, 0.095, uv.y);
        float titleGuard = (guardFloor + 0.04) + (0.96 - guardFloor) * smoothstep(0.015, 0.095, abs(uv.y - 0.41));
        float accentPulse = 1.0 + iAccent * 0.12 + iHigh * 0.05;

        float3 finalRgb = neb * (statusGuard * titleGuard * bottomFade * iIntensity * accentPulse);
        return half4(clamp(finalRgb, 0.0, 1.0), 1.0);
    }
"""
