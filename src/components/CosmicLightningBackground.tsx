import React, { useEffect, useRef } from 'react';
import type { AudioBands } from '../core/localAudioEngine';

export interface CoverEnergyPalette {
  id: string;
  primary: [number, number, number];
  secondary: [number, number, number];
  tertiary: [number, number, number];
  coreHighlight: [number, number, number];
  brightnessScale?: number;
  contrastMode?: number;
}

interface CosmicLightningBackgroundProps {
  trackId?: string;
  genre?: string;
  artist?: string;
  coverUrl?: string;
  palette?: CoverEnergyPalette;
  isPlaying: boolean;
  audioEnergy?: number;
  getAudioBands?: () => AudioBands;
}

const TRACK_COVER_PALETTES: Record<string, CoverEnergyPalette> = {
  t1: {
    // Electric sapphire, vivid neon violet & hot magenta-rose
    id: 't1',
    primary: [0, 145, 255],
    secondary: [184, 24, 255],
    tertiary: [255, 16, 148],
    coreHighlight: [236, 224, 255],
  },
  t2: {
    // Neon amber-orange, hot crimson & ultraviolet plasma
    id: 't2',
    primary: [255, 122, 0],
    secondary: [255, 18, 96],
    tertiary: [162, 24, 255],
    coreHighlight: [255, 236, 206],
  },
  t3: {
    // Laser cyan, cobalt neon blue & vivid aquamarine
    id: 't3',
    primary: [0, 235, 255],
    secondary: [56, 74, 255],
    tertiary: [0, 255, 178],
    coreHighlight: [220, 250, 255],
  },
  t4: {
    // Neon ruby, hot orchid-purple & electric tangerine
    id: 't4',
    primary: [255, 18, 96],
    secondary: [176, 18, 255],
    tertiary: [255, 92, 16],
    coreHighlight: [255, 222, 240],
  },
  t5: {
    // Neon mint-emerald, sapphire & radiant violet
    id: 't5',
    primary: [0, 245, 184],
    secondary: [18, 128, 255],
    tertiary: [172, 48, 255],
    coreHighlight: [222, 255, 248],
  },
};

function resolveCoverPalette(
  trackId?: string,
  genre?: string,
  artist?: string,
  explicitPalette?: CoverEnergyPalette
): CoverEnergyPalette {
  if (explicitPalette) return explicitPalette;
  if (trackId && TRACK_COVER_PALETTES[trackId]) {
    return TRACK_COVER_PALETTES[trackId];
  }

  const key = `${genre ?? ''} ${artist ?? ''} ${trackId ?? ''}`.toLowerCase();
  if (key.includes('рок') || key.includes('rock') || key.includes('гребенщиков')) {
    return TRACK_COVER_PALETTES.t2;
  }
  if (key.includes('электро') || key.includes('быстрее') || key.includes('synth') || key.includes('фонк')) {
    return TRACK_COVER_PALETTES.t3;
  }
  if (key.includes('энерг') || key.includes('тяж') || key.includes('весел')) {
    return TRACK_COVER_PALETTES.t4;
  }
  if (key.includes('лёгк') || key.includes('чилл') || key.includes('джаз') || key.includes('спокой')) {
    return TRACK_COVER_PALETTES.t5;
  }
  return TRACK_COVER_PALETTES.t1;
}

function lerpRgb(
  a: [number, number, number],
  b: [number, number, number],
  t: number
): [number, number, number] {
  const k = Math.max(0, Math.min(1, t));
  return [
    a[0] + (b[0] - a[0]) * k,
    a[1] + (b[1] - a[1]) * k,
    a[2] + (b[2] - a[2]) * k,
  ];
}

function rgbToHsl(r: number, g: number, b: number): [number, number, number] {
  const rn = r / 255;
  const gn = g / 255;
  const bn = b / 255;
  const max = Math.max(rn, gn, bn);
  const min = Math.min(rn, gn, bn);
  let h = 0;
  let s = 0;
  const l = (max + min) / 2;

  if (max !== min) {
    const d = max - min;
    s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
    switch (max) {
      case rn:
        h = (gn - bn) / d + (gn < bn ? 6 : 0);
        break;
      case gn:
        h = (bn - rn) / d + 2;
        break;
      default:
        h = (rn - gn) / d + 4;
        break;
    }
    h /= 6;
  }
  return [h * 360, s, l];
}

function hslToRgb(hDeg: number, s: number, l: number): [number, number, number] {
  const h = (((hDeg % 360) + 360) % 360) / 360;
  const sc = Math.max(0, Math.min(1, s));
  const lc = Math.max(0, Math.min(1, l));

  if (sc === 0) {
    const v = Math.round(lc * 255);
    return [v, v, v];
  }

  const hue2rgb = (p: number, q: number, t: number) => {
    let tt = t;
    if (tt < 0) tt += 1;
    if (tt > 1) tt -= 1;
    if (tt < 1 / 6) return p + (q - p) * 6 * tt;
    if (tt < 1 / 2) return q;
    if (tt < 2 / 3) return p + (q - p) * (2 / 3 - tt) * 6;
    return p;
  };

  const q = lc < 0.5 ? lc * (1 + sc) : lc + sc - lc * sc;
  const p = 2 * lc - q;
  return [
    Math.round(hue2rgb(p, q, h + 1 / 3) * 255),
    Math.round(hue2rgb(p, q, h) * 255),
    Math.round(hue2rgb(p, q, h - 1 / 3) * 255),
  ];
}

function circularHueDistanceDeg(h1: number, h2: number): number {
  const diff = Math.abs(h1 - h2) % 360;
  return diff > 180 ? 360 - diff : diff;
}

/**
 * Purifies cover hues into vivid cosmic gas tones while preserving hue identity,
 * keeping distinct colors separated and preventing bright covers from washing out.
 */
function purifyNebulaColor(
  rgb: [number, number, number],
  minSat = 0.93,
  targetLightness = 0.50,
  maxLightness = 0.54
): [number, number, number] {
  const [h, s, l] = rgbToHsl(rgb[0], rgb[1], rgb[2]);
  let cleanHue = (h + 360) % 360;
  if (cleanHue >= 36 && cleanHue <= 76 && s < 0.80) {
    cleanHue = cleanHue < 54 ? 30 : 142;
  }
  const cleanSat = Math.max(minSat, Math.min(1.0, s * 1.38));
  const cleanLight = Math.max(0.45, Math.min(maxLightness, l * 0.22 + targetLightness * 0.78));
  return hslToRgb(cleanHue, cleanSat, cleanLight);
}

function pickContrastCompanionHue(dominantHue: number): number {
  const h = ((dominantHue % 360) + 360) % 360;
  if (h < 78 || h >= 310) return 236; // warm yellow/orange/pink/red -> deep sapphire-indigo contrast
  if (h < 185) return 278;             // green/mint/cyan -> deep cosmic amethyst
  return 322;                          // blue/violet -> vibrant magenta-rose accent
}

/**
 * Extracts 2-3 pure distinct neon colors from a cover image using 24 fine 15° hue sectors
 * with light/dark contrast balancing (mixing dark tones for light covers and bright neon accents for dark covers).
 */
function extractPaletteFromImage(img: HTMLImageElement, fallback: CoverEnergyPalette): CoverEnergyPalette {
  try {
    const size = 32;
    const canvas = document.createElement('canvas');
    canvas.width = size;
    canvas.height = size;
    const ctx = canvas.getContext('2d');
    if (!ctx) return fallback;

    ctx.drawImage(img, 0, 0, size, size);
    const data = ctx.getImageData(0, 0, size, size).data;

    const bucketCount = 24;
    const weightSum = new Float32Array(bucketCount);
    const cosSum = new Float32Array(bucketCount);
    const sinSum = new Float32Array(bucketCount);
    const satSum = new Float32Array(bucketCount);
    const lightSum = new Float32Array(bucketCount);

    let totalPixels = 0;
    let totalLight = 0;
    let brightPixels = 0;
    let highLightPixels = 0;
    let darkPixels = 0;
    let totalChromatic = 0;
    let faintCos = 0;
    let faintSin = 0;
    let faintWeight = 0;

    for (let y = 0; y < size; y++) {
      const ny = y / (size - 1) - 0.5;
      for (let x = 0; x < size; x++) {
        const nx = x / (size - 1) - 0.5;
        const idx = (y * size + x) * 4;
        if (data[idx + 3] < 40) continue;

        const [h, s, l] = rgbToHsl(data[idx], data[idx + 1], data[idx + 2]);
        const hRad = (h * Math.PI) / 180;
        totalPixels++;
        totalLight += l;
        if (l > 0.30) brightPixels++;
        if (l > 0.64) highLightPixels++;
        if (l < 0.24) darkPixels++;

        if (s > 0.05 && l > 0.08) {
          const fw = s * l;
          faintCos += Math.cos(hRad) * fw;
          faintSin += Math.sin(hRad) * fw;
          faintWeight += fw;
        }

        if (l > 0.12 && l < 0.94 && s > 0.16) {
          const centerWeight = Math.max(0.6, Math.min(1.18, 1.18 - Math.hypot(nx, ny)));
          const w = Math.pow(s, 1.35) * Math.pow(l, 0.75) * centerWeight;
          const b = Math.min(bucketCount - 1, Math.max(0, Math.floor(h / 15)));
          weightSum[b] += w;
          cosSum[b] += Math.cos(hRad) * w;
          sinSum[b] += Math.sin(hRad) * w;
          satSum[b] += s * w;
          lightSum[b] += l * w;
          totalChromatic += w;
        }
      }
    }

    if (totalPixels === 0) return fallback;

    const avgLight = totalLight / totalPixels;
    const brightRatio = brightPixels / totalPixels;
    const highLightRatio = highLightPixels / totalPixels;
    const darkRatio = darkPixels / totalPixels;

    const isVeryDarkOrMono = (avgLight < 0.22 && brightRatio < 0.14) || totalChromatic < totalPixels * 0.018;
    const isLightCover = !isVeryDarkOrMono && (avgLight >= 0.42 || highLightRatio >= 0.24);
    const isDarkCover = isVeryDarkOrMono || (!isLightCover && (avgLight <= 0.34 || darkRatio >= 0.52));

    if (isVeryDarkOrMono) {
      const baseHue = faintWeight > 0.22
        ? (((Math.atan2(faintSin, faintCos) * 180) / Math.PI) + 360) % 360
        : 228;
      const accentHue = pickContrastCompanionHue(baseHue);
      return {
        id: 'dark-cover',
        primary: hslToRgb(baseHue, 0.96, 0.48),
        secondary: hslToRgb(accentHue, 0.94, 0.54),
        tertiary: hslToRgb((accentHue + 34) % 360, 0.90, 0.56),
        coreHighlight: hslToRgb(accentHue, 0.76, 0.72),
        brightnessScale: 1.06,
        contrastMode: -0.95,
      };
    }

    const ranked = Array.from({ length: bucketCount }, (_, i) => i)
      .filter((b) => weightSum[b] > 0.001)
      .sort((a, b) => weightSum[b] - weightSum[a]);

    if (ranked.length === 0) return fallback;

    const bucketToRgb = (b: number): [number, number, number] => {
      const w = Math.max(1e-4, weightSum[b]);
      const hDeg = (((Math.atan2(sinSum[b], cosSum[b]) * 180) / Math.PI) + 360) % 360;
      const s = Math.max(0.88, Math.min(1.0, satSum[b] / w));
      const l = Math.max(0.46, Math.min(0.56, lightSum[b] / w));
      return hslToRgb(hDeg, s, l);
    };

    const bucketHue = (b: number) => (((Math.atan2(sinSum[b], cosSum[b]) * 180) / Math.PI) + 360) % 360;

    const dom = ranked[0];
    const h1 = bucketHue(dom);
    const c1 = purifyNebulaColor(bucketToRgb(dom), 0.93, 0.51, 0.54);

    const second = ranked.slice(1).find((b) => {
      const d = circularHueDistanceDeg(h1, bucketHue(b));
      const share = weightSum[b] / totalChromatic;
      return (d >= 28 && share >= 0.075) || (d >= 50 && share >= 0.045);
    });

    const h2 = second !== undefined ? bucketHue(second) : (h1 + (isDarkCover ? 44 : 34)) % 360;
    const c2 = second !== undefined
      ? purifyNebulaColor(bucketToRgb(second), 0.92, isDarkCover ? 0.54 : 0.51, isDarkCover ? 0.56 : 0.54)
      : hslToRgb(h2, 0.95, isDarkCover ? 0.54 : 0.51);

    const third = ranked.slice(1).find((b) => {
      if (b === second) return false;
      const hb = bucketHue(b);
      const share = weightSum[b] / totalChromatic;
      return circularHueDistanceDeg(h1, hb) >= 26 && circularHueDistanceDeg(h2, hb) >= 26 && share >= 0.045;
    });

    let c3: [number, number, number];
    if (isLightCover) {
      const thirdHue = third !== undefined ? bucketHue(third) : pickContrastCompanionHue(h1);
      const contrastHue = circularHueDistanceDeg(h1, thirdHue) >= 70 ? thirdHue : pickContrastCompanionHue(h1);
      c3 = hslToRgb(contrastHue, 0.96, 0.18);
    } else if (isDarkCover) {
      const brightHue = third !== undefined ? bucketHue(third) : pickContrastCompanionHue(h1);
      c3 = hslToRgb(brightHue, 0.90, 0.56);
    } else if (third !== undefined) {
      c3 = purifyNebulaColor(bucketToRgb(third), 0.92, 0.48, 0.52);
    } else {
      c3 = hslToRgb(pickContrastCompanionHue(h1), 0.94, 0.48);
    }

    const contrastMode = isLightCover ? 0.92 : isDarkCover ? -0.92 : 0.0;

    return {
      id: 'extracted-cover',
      primary: c1,
      secondary: c2,
      tertiary: c3,
      coreHighlight: lerpRgb(isDarkCover ? c3 : c1, [255, 255, 255], 0.34),
      brightnessScale: isLightCover ? 0.98 : isDarkCover ? 1.06 : 1.02,
      contrastMode,
    };
  } catch {
    return fallback;
  }
}

const VERTEX_SHADER_SRC = `
  attribute vec2 a_pos;
  void main() {
    gl_Position = vec4(a_pos, 0.0, 1.0);
  }
`;

const FRAGMENT_SHADER_SRC = `
  #ifdef GL_FRAGMENT_PRECISION_HIGH
  precision highp float;
  #else
  precision mediump float;
  #endif

  uniform vec2 u_resolution;
  uniform float u_time;
  uniform float u_intensity;
  uniform float u_bass;
  uniform float u_mid;
  uniform float u_high;
  uniform float u_accent;
  uniform vec2 u_flow;
  uniform float u_contrastMode;
  uniform vec3 u_c1;
  uniform vec3 u_c2;
  uniform vec3 u_c3;
  uniform vec3 u_cCore;

  vec2 curvedFlowWarp(vec2 p, float t, float warpAmt) {
    float wx = sin(p.y * 1.65 + t * 0.72 + 0.75 * cos(p.x * 1.25 - t * 0.44));
    float wy = cos(p.x * 1.55 - t * 0.64 + 0.75 * sin(p.y * 1.32 + t * 0.51));
    vec2 r = vec2(p.x * 0.80 - p.y * 0.60, p.x * 0.60 + p.y * 0.80);
    float wx2 = cos(r.y * 2.35 - t * 0.88) * 0.42;
    float wy2 = sin(r.x * 2.25 + t * 0.82) * 0.42;
    return p + (vec2(wx, wy) + vec2(wx2, wy2)) * (warpAmt * 0.24);
  }

  float orbPlume(vec2 q, vec2 center, float invRadiusSq) {
    vec2 d = q - center;
    return exp(-dot(d, d) * invRadiusSq);
  }

  vec3 mixVivid(vec3 a, vec3 b, float t) {
    float minA = min(min(a.r, a.g), a.b);
    float maxA = max(max(a.r, a.g), a.b);
    float minB = min(min(b.r, b.g), b.b);
    float maxB = max(max(b.r, b.g), b.b);

    vec3 m = mix(a, b, t);
    float minM = min(min(m.r, m.g), m.b);
    float maxM = max(max(m.r, m.g), m.b);
    float curChroma = maxM - minM;

    float targetChroma = max(mix(maxA - minA, maxB - minB, t), 0.001);
    float oppFactor = 1.0 - clamp(curChroma / targetChroma, 0.0, 1.0);
    float tCrisp = mix(t, smoothstep(0.36, 0.64, t), oppFactor * 0.85);

    vec3 m2 = mix(a, b, tCrisp);
    float targetMin = mix(minA, minB, tCrisp);
    float targetMax = mix(maxA, maxB, tCrisp);
    float min2 = min(min(m2.r, m2.g), m2.b);

    vec3 clean = max(m2 - vec3(max(min2 - targetMin, 0.0) * 0.86), vec3(0.0));
    float cleanMax = max(max(clean.r, clean.g), clean.b);
    if (cleanMax > 0.001) {
      clean *= clamp(targetMax / cleanMax, 0.92, 2.40);
    }
    return clean;
  }

  void main() {
    vec2 res = max(u_resolution, vec2(1.0));
    vec2 uvRaw = gl_FragCoord.xy / res;
    vec2 uv = vec2(uvRaw.x, 1.0 - uvRaw.y);
    float aspect = res.x / res.y;

    vec2 coverOrigin = vec2(0.50, 0.25);
    vec2 p = vec2((uv.x - coverOrigin.x) * aspect, uv.y - coverOrigin.y);
    float dist = length(p);

    float t = u_time * 0.62;
    float warpAmt = 0.82 + u_mid * 0.34;
    float breath = 1.0 - u_bass * 0.08;
    vec2 q = curvedFlowWarp(p * breath + u_flow * 0.28, t, warpAmt);

    // Primary color plumes
    vec2 c1A = vec2(0.36 * cos(t * 0.54 + 0.4), 0.22 * sin(t * 0.41 - 0.3));
    vec2 c1B = vec2(-0.34 * sin(t * 0.46 + 1.5), 0.28 * cos(t * 0.50 + 1.1));
    float wave1 = 0.5 + 0.5 * sin(q.x * 2.15 - q.y * 1.45 + t * 0.76 + u_flow.x * 1.2);
    float m1 = clamp(
      orbPlume(q, c1A, 2.75) * 0.95 +
      orbPlume(q, c1B, 3.05) * 0.84 +
      smoothstep(0.46, 0.96, wave1) * 0.40,
      0.0,
      1.0
    );

    // Secondary color plumes
    vec2 c2A = vec2(0.40 * sin(t * 0.48 + 2.2), -0.18 * cos(t * 0.39 + 0.9));
    vec2 c2B = vec2(-0.30 * cos(t * 0.57 + 0.6), 0.32 * sin(t * 0.44 - 1.7));
    float wave2 = 0.5 + 0.5 * cos(q.x * 1.85 + q.y * 2.10 - t * 0.68 - u_flow.y * 1.1);
    float m2 = clamp(
      orbPlume(q, c2A, 2.85) * 0.95 +
      orbPlume(q, c2B, 3.15) * 0.84 +
      smoothstep(0.48, 0.96, wave2) * 0.38,
      0.0,
      1.0
    );

    // Contrasting stream (deep cosmic channels on bright covers / bright neon highlights on dark covers)
    vec2 c3A = vec2(0.38 * cos(t * 0.51 + 3.8), -0.20 * sin(t * 0.45 + 2.4));
    vec2 c3B = vec2(-0.36 * sin(t * 0.42 - 1.1), 0.24 * cos(t * 0.56 + 2.9));
    float wave3 = 0.5 + 0.5 * sin(q.x * 2.40 + q.y * 1.75 + t * 0.84 - u_flow.x * 0.9);
    float m3 = clamp(
      orbPlume(q, c3A, 2.70) * 0.92 +
      orbPlume(q, c3B, 3.05) * 0.80 +
      smoothstep(0.48, 0.97, wave3) * 0.42,
      0.0,
      1.0
    );

    float w1 = pow(m1, 1.42);
    float w2 = pow(m2, 1.42);
    float ratio12 = w2 / max(w1 + w2, 0.001);
    vec3 cloudHue = mixVivid(u_c1, u_c2, smoothstep(0.16, 0.84, ratio12));
    float cloudEnergy = clamp(max(w1, w2) + min(w1, w2) * 0.22, 0.0, 1.0);
    cloudEnergy = pow(cloudEnergy, 1.14);

    float lightCoverAmt = clamp(u_contrastMode, 0.0, 1.0);
    float darkCoverAmt = clamp(-u_contrastMode, 0.0, 1.0);

    float shadowChannel = pow(m3, 1.28) * (0.24 + 0.62 * lightCoverAmt);
    float sculptedCloud = cloudEnergy * (1.0 - shadowChannel * 0.82);

    vec3 spaceVoid = vec3(0.004, 0.003, 0.012);
    vec3 deepChannel = u_c3 * (pow(m3, 1.35) * (0.28 + 0.22 * lightCoverAmt));
    vec3 nebula = spaceVoid + deepChannel * (1.0 - smoothstep(0.15, 0.72, sculptedCloud));

    float cloudMask = smoothstep(0.10, 0.86, sculptedCloud);
    nebula = mixVivid(nebula, cloudHue * (0.94 + 0.18 * sculptedCloud), cloudMask);

    float darkRibbonFactor = max(darkCoverAmt, (1.0 - lightCoverAmt) * 0.35);
    if (darkRibbonFactor > 0.02) {
      float brightPlume = pow(m3, 1.24) * darkRibbonFactor;
      float ribbon = smoothstep(0.58, 0.98, 0.5 + 0.5 * sin(q.x * 2.8 - q.y * 2.2 + t * 0.95));
      vec3 brightTint = mixVivid(u_c3, u_cCore, ribbon * 0.16);
      float neonAdd = clamp(brightPlume * 0.72 + ribbon * darkCoverAmt * 0.20, 0.0, 0.88);
      nebula = max(nebula, brightTint * neonAdd) + brightTint * (neonAdd * 0.26 * (1.0 - nebula));
    }

    float coverAura = exp(-dist * (2.30 - u_bass * 0.32));
    vec3 auraTint = mixVivid(u_c1, mixVivid(u_c2, u_c3, darkCoverAmt * 0.42), 0.5 + 0.5 * sin(t * 0.75 + p.x * 2.0));
    nebula += auraTint * (coverAura * (0.32 + u_bass * 0.16 + u_accent * 0.22) * (1.0 - lightCoverAmt * 0.22));

    float luma = dot(nebula, vec3(0.299, 0.587, 0.114));
    nebula = max(mix(vec3(luma), nebula, 1.44), vec3(0.0));
    float minChan = min(min(nebula.r, nebula.g), nebula.b);
    float maxChan = max(max(nebula.r, nebula.g), nebula.b);
    nebula = max(nebula - vec3(minChan * 0.28 * (1.0 - maxChan * 0.50)), vec3(0.0));

    float peak = max(max(nebula.r, nebula.g), nebula.b);
    if (peak > 0.94) {
      float softPeak = 0.94 + (peak - 0.94) / (1.0 + (peak - 0.94) * 2.4);
      nebula *= softPeak / peak;
    }

    float guardFloor = mix(0.90, 0.78, lightCoverAmt);
    float statusGuard = guardFloor + (1.0 - guardFloor) * smoothstep(0.015, 0.095, uv.y);
    float titleBandDist = abs(uv.y - 0.43);
    float titleGuard = (guardFloor + 0.04) + (0.96 - guardFloor) * smoothstep(0.015, 0.095, titleBandDist);
    float bottomFade = smoothstep(0.96, 0.59, uv.y);
    float accentPulse = 1.0 + u_accent * 0.18 + u_high * 0.08;

    vec3 finalRgb = nebula * (statusGuard * titleGuard * bottomFade * u_intensity * accentPulse);
    finalRgb = max(finalRgb, vec3(0.004, 0.003, 0.012) * (0.35 + 0.65 * bottomFade));

    gl_FragColor = vec4(clamp(finalRgb, 0.0, 1.0), 1.0);
  }
`;

function compileShader(gl: WebGLRenderingContext, type: number, src: string): WebGLShader | null {
  const shader = gl.createShader(type);
  if (!shader) return null;
  gl.shaderSource(shader, src);
  gl.compileShader(shader);
  if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) {
    gl.deleteShader(shader);
    return null;
  }
  return shader;
}

/**
 * Generates soft pre-baked offscreen fractal cloud sprites for Canvas2D fallback
 * when WebGL is unavailable.
 */
function createCloudSprite(rgb: [number, number, number]): HTMLCanvasElement {
  const size = 192;
  const c = document.createElement('canvas');
  c.width = size;
  c.height = size;
  const ctx = c.getContext('2d');
  if (!ctx) return c;

  const half = size / 2;
  for (let i = 0; i < 6; i++) {
    const ox = half + Math.cos(i * 1.1) * size * 0.14;
    const oy = half + Math.sin(i * 1.45) * size * 0.12;
    const r = size * (0.34 + (i % 3) * 0.08);
    const g = ctx.createRadialGradient(ox, oy, 0, ox, oy, r);
    g.addColorStop(0, `rgba(${rgb[0]}, ${rgb[1]}, ${rgb[2]}, 0.26)`);
    g.addColorStop(0.5, `rgba(${rgb[0]}, ${rgb[1]}, ${rgb[2]}, 0.09)`);
    g.addColorStop(1, 'rgba(0, 0, 0, 0)');
    ctx.fillStyle = g;
    ctx.beginPath();
    ctx.arc(ox, oy, r, 0, Math.PI * 2);
    ctx.fill();
  }
  return c;
}

export const CosmicLightningBackground: React.FC<CosmicLightningBackgroundProps> = ({
  trackId,
  genre,
  artist,
  coverUrl,
  palette,
  isPlaying,
  audioEnergy = 0,
  getAudioBands,
}) => {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const isPlayingRef = useRef(isPlaying);
  const audioEnergyRef = useRef(audioEnergy);
  const getAudioBandsRef = useRef(getAudioBands);

  isPlayingRef.current = isPlaying;
  audioEnergyRef.current = audioEnergy;
  getAudioBandsRef.current = getAudioBands;

  const initialResolved = resolveCoverPalette(trackId, genre, artist, palette);
  const initialP1 = purifyNebulaColor(initialResolved.primary, 0.84, 0.53, 0.56);
  const initialP2 = purifyNebulaColor(initialResolved.secondary, 0.82, 0.51, 0.55);
  const initialP3 = purifyNebulaColor(initialResolved.tertiary, 0.78, 0.38, 0.46);
  const initialCore = lerpRgb(initialP1, [255, 255, 255], 0.68);
  const targetBrightnessScaleRef = useRef<number>(initialResolved.brightnessScale ?? 0.96);
  const targetContrastModeRef = useRef<number>(initialResolved.contrastMode ?? 0);

  const currentColorsRef = useRef({
    primary: [...initialP1] as [number, number, number],
    secondary: [...initialP2] as [number, number, number],
    tertiary: [...initialP3] as [number, number, number],
    coreHighlight: [...initialCore] as [number, number, number],
  });

  const targetColorsRef = useRef({
    primary: initialP1,
    secondary: initialP2,
    tertiary: initialP3,
    coreHighlight: initialCore,
  });

  useEffect(() => {
    const resolved = resolveCoverPalette(trackId, genre, artist, palette);
    const applyPalette = (p: CoverEnergyPalette, alreadyPurified: boolean) => {
      const p1 = alreadyPurified ? p.primary : purifyNebulaColor(p.primary, 0.84, 0.53, 0.57);
      const p2 = alreadyPurified ? p.secondary : purifyNebulaColor(p.secondary, 0.82, 0.52, 0.56);
      const p3 = alreadyPurified ? p.tertiary : purifyNebulaColor(p.tertiary, 0.78, 0.42, 0.50);
      targetBrightnessScaleRef.current = p.brightnessScale ?? 0.96;
      targetContrastModeRef.current = p.contrastMode ?? 0;
      targetColorsRef.current = {
        primary: p1,
        secondary: p2,
        tertiary: p3,
        coreHighlight: lerpRgb(p1, [255, 255, 255], 0.68),
      };
    };

    applyPalette(resolved, false);

    if (coverUrl && !palette) {
      let cancelled = false;
      const img = new Image();
      img.crossOrigin = 'anonymous';
      img.onload = () => {
        if (!cancelled) {
          applyPalette(extractPaletteFromImage(img, resolved), true);
        }
      };
      img.src = coverUrl;
      return () => {
        cancelled = true;
      };
    }
    return undefined;
  }, [trackId, genre, artist, coverUrl, palette]);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;

    const gl = canvas.getContext('webgl', {
      alpha: false,
      antialias: false,
      depth: false,
      stencil: false,
      powerPreference: 'low-power',
    });

    let glProgram: WebGLProgram | null = null;
    let glUniforms: Record<string, WebGLUniformLocation | null> = {};
    let ctx2d: CanvasRenderingContext2D | null = null;
    let fallbackSprites: HTMLCanvasElement[] | null = null;

    if (gl) {
      const vs = compileShader(gl, gl.VERTEX_SHADER, VERTEX_SHADER_SRC);
      const fs = compileShader(gl, gl.FRAGMENT_SHADER, FRAGMENT_SHADER_SRC);
      if (vs && fs) {
        const prog = gl.createProgram();
        if (prog) {
          gl.attachShader(prog, vs);
          gl.attachShader(prog, fs);
          gl.linkProgram(prog);
          if (gl.getProgramParameter(prog, gl.LINK_STATUS)) {
            glProgram = prog;
            const buf = gl.createBuffer();
            gl.bindBuffer(gl.ARRAY_BUFFER, buf);
            gl.bufferData(
              gl.ARRAY_BUFFER,
              new Float32Array([-1, -1, 1, -1, -1, 1, -1, 1, 1, -1, 1, 1]),
              gl.STATIC_DRAW
            );
            const posLoc = gl.getAttribLocation(prog, 'a_pos');
            gl.enableVertexAttribArray(posLoc);
            gl.vertexAttribPointer(posLoc, 2, gl.FLOAT, false, 0, 0);

            glUniforms = {
              u_resolution: gl.getUniformLocation(prog, 'u_resolution'),
              u_time: gl.getUniformLocation(prog, 'u_time'),
              u_intensity: gl.getUniformLocation(prog, 'u_intensity'),
              u_bass: gl.getUniformLocation(prog, 'u_bass'),
              u_mid: gl.getUniformLocation(prog, 'u_mid'),
              u_high: gl.getUniformLocation(prog, 'u_high'),
              u_accent: gl.getUniformLocation(prog, 'u_accent'),
              u_flow: gl.getUniformLocation(prog, 'u_flow'),
              u_contrastMode: gl.getUniformLocation(prog, 'u_contrastMode'),
              u_c1: gl.getUniformLocation(prog, 'u_c1'),
              u_c2: gl.getUniformLocation(prog, 'u_c2'),
              u_c3: gl.getUniformLocation(prog, 'u_c3'),
              u_cCore: gl.getUniformLocation(prog, 'u_cCore'),
            };
          }
        }
      }
    }

    if (!glProgram) {
      ctx2d = canvas.getContext('2d');
      if (ctx2d) {
        fallbackSprites = [
          createCloudSprite(currentColorsRef.current.primary),
          createCloudSprite(currentColorsRef.current.secondary),
          createCloudSprite(currentColorsRef.current.tertiary),
        ];
      }
    }

    let animationFrameId = 0;
    let timeSec = 14.0;
    let lastTimestamp = performance.now();
    let smoothBass = 0;
    let smoothMid = 0;
    let smoothHigh = 0;
    let smoothAccent = 0;
    let smoothPlayIntensity = isPlayingRef.current ? 1.06 : 0.88;
    let smoothContrastMode = targetContrastModeRef.current;
    let targetFlowAngle = 0.42;
    let flowDirX = Math.cos(targetFlowAngle);
    let flowDirY = Math.sin(targetFlowAngle);
    let flowX = 0;
    let flowY = 0;

    const renderFrame = (now: number) => {
      const rawDtMs = now - lastTimestamp;
      lastTimestamp = now;

      if (document.hidden) {
        animationFrameId = requestAnimationFrame(renderFrame);
        return;
      }

      const dt = Math.min(0.05, Math.max(0.001, rawDtMs / 1000));
      const playing = isPlayingRef.current;

      const targetIntensity = (playing ? 1.06 : 0.88) * targetBrightnessScaleRef.current;
      smoothPlayIntensity += (targetIntensity - smoothPlayIntensity) * Math.min(1, dt * 2.2);
      smoothContrastMode += (targetContrastModeRef.current - smoothContrastMode) * Math.min(1, dt * 1.8);

      const bands: AudioBands = playing
        ? getAudioBandsRef.current?.() ?? {
            overall: audioEnergyRef.current,
            bass: audioEnergyRef.current,
            mid: audioEnergyRef.current * 0.85,
            high: audioEnergyRef.current * 0.7,
            accent: 0,
          }
        : { overall: 0, bass: 0, mid: 0, high: 0, accent: 0 };

      const kBass = bands.bass > smoothBass ? 5.5 : 1.8;
      const kMid = bands.mid > smoothMid ? 4.8 : 1.9;
      const kHigh = bands.high > smoothHigh ? 5.2 : 2.2;
      const kAcc = bands.accent > smoothAccent ? 8.5 : 2.4;

      smoothBass += (bands.bass - smoothBass) * Math.min(1, dt * kBass);
      smoothMid += (bands.mid - smoothMid) * Math.min(1, dt * kMid);
      smoothHigh += (bands.high - smoothHigh) * Math.min(1, dt * kHigh);
      smoothAccent += (bands.accent - smoothAccent) * Math.min(1, dt * kAcc);

      const morphSpeed = playing
        ? 0.78 + smoothMid * 0.85 + smoothBass * 0.45 + smoothAccent * 0.36
        : 0.28;
      timeSec += dt * morphSpeed;

      targetFlowAngle += dt * (0.14 + 0.08 * Math.sin(timeSec * 0.32));
      const steer = Math.min(1, dt * 0.85);
      flowDirX += (Math.cos(targetFlowAngle) - flowDirX) * steer;
      flowDirY += (Math.sin(targetFlowAngle) - flowDirY) * steer;

      const driftSpeed = playing ? 0.24 + smoothBass * 0.28 + smoothAccent * 0.16 : 0.09;
      flowX += flowDirX * dt * driftSpeed;
      flowY += flowDirY * dt * driftSpeed;

      // Smooth palette transition (continuous motion, zero flicker)
      const cur = currentColorsRef.current;
      const tgt = targetColorsRef.current;
      const colorStep = Math.min(1, dt * 1.8);
      cur.primary = lerpRgb(cur.primary, tgt.primary, colorStep);
      cur.secondary = lerpRgb(cur.secondary, tgt.secondary, colorStep);
      cur.tertiary = lerpRgb(cur.tertiary, tgt.tertiary, colorStep);
      cur.coreHighlight = lerpRgb(cur.coreHighlight, tgt.coreHighlight, colorStep);

      const dpr = Math.min(window.devicePixelRatio || 1, 1.75);
      const w = canvas.clientWidth;
      const h = canvas.clientHeight;
      const targetW = Math.max(1, Math.floor(w * dpr));
      const targetH = Math.max(1, Math.floor(h * dpr));
      if (canvas.width !== targetW || canvas.height !== targetH) {
        canvas.width = targetW;
        canvas.height = targetH;
      }

      if (gl && glProgram) {
        gl.viewport(0, 0, targetW, targetH);
        gl.useProgram(glProgram);
        gl.uniform2f(glUniforms.u_resolution, targetW, targetH);
        gl.uniform1f(glUniforms.u_time, timeSec);
        gl.uniform1f(glUniforms.u_intensity, smoothPlayIntensity);
        gl.uniform1f(glUniforms.u_bass, smoothBass);
        gl.uniform1f(glUniforms.u_mid, smoothMid);
        gl.uniform1f(glUniforms.u_high, smoothHigh);
        gl.uniform1f(glUniforms.u_accent, smoothAccent);
        gl.uniform2f(glUniforms.u_flow, flowX, flowY);
        gl.uniform1f(glUniforms.u_contrastMode, smoothContrastMode);
        gl.uniform3f(glUniforms.u_c1, cur.primary[0] / 255, cur.primary[1] / 255, cur.primary[2] / 255);
        gl.uniform3f(glUniforms.u_c2, cur.secondary[0] / 255, cur.secondary[1] / 255, cur.secondary[2] / 255);
        gl.uniform3f(glUniforms.u_c3, cur.tertiary[0] / 255, cur.tertiary[1] / 255, cur.tertiary[2] / 255);
        gl.uniform3f(
          glUniforms.u_cCore,
          cur.coreHighlight[0] / 255,
          cur.coreHighlight[1] / 255,
          cur.coreHighlight[2] / 255
        );
        gl.drawArrays(gl.TRIANGLES, 0, 6);
      } else if (ctx2d && fallbackSprites) {
        ctx2d.save();
        ctx2d.scale(dpr, dpr);
        ctx2d.globalCompositeOperation = 'source-over';
        ctx2d.fillStyle = '#04030d';
        ctx2d.fillRect(0, 0, w, h);

        ctx2d.globalCompositeOperation = 'screen';
        for (let i = 0; i < 6; i++) {
          const sprite = fallbackSprites[i % fallbackSprites.length];
          const cx = w * (0.28 + 0.44 * ((i * 0.37 + Math.sin(timeSec * 0.2 + i) * 0.12) % 1));
          const cy = h * (0.16 + 0.26 * ((i * 0.29 + Math.cos(timeSec * 0.17 + i) * 0.1) % 1));
          const r = Math.min(w, h) * (0.48 + (i % 3) * 0.14) * (1 + smoothBass * 0.08);
          ctx2d.globalAlpha = 0.55 * smoothPlayIntensity;
          ctx2d.drawImage(sprite, cx - r, cy - r, r * 2, r * 2);
        }

        ctx2d.globalCompositeOperation = 'source-over';
        ctx2d.globalAlpha = 1;
        const bottomFade = ctx2d.createLinearGradient(0, h * 0.55, 0, h);
        bottomFade.addColorStop(0, 'rgba(3, 2, 10, 0)');
        bottomFade.addColorStop(1, 'rgba(3, 2, 10, 0.96)');
        ctx2d.fillStyle = bottomFade;
        ctx2d.fillRect(0, 0, w, h);
        ctx2d.restore();
      }

      animationFrameId = requestAnimationFrame(renderFrame);
    };

    animationFrameId = requestAnimationFrame(renderFrame);
    return () => cancelAnimationFrame(animationFrameId);
  }, []);

  return (
    <canvas
      ref={canvasRef}
      className="pointer-events-none absolute inset-0 z-0 h-full w-full"
    />
  );
};
