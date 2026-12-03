import React, { useEffect, useRef } from 'react';
import type { AudioBands } from '../core/localAudioEngine';

export interface CoverEnergyPalette {
  id: string;
  primary: [number, number, number];
  secondary: [number, number, number];
  tertiary: [number, number, number];
  coreHighlight: [number, number, number];
  brightnessScale?: number;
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
  minSat = 0.86,
  targetLightness = 0.50,
  maxLightness = 0.56
): [number, number, number] {
  const [h, s, l] = rgbToHsl(rgb[0], rgb[1], rgb[2]);
  let cleanHue = (h + 360) % 360;
  if (cleanHue >= 38 && cleanHue <= 74 && s < 0.76) {
    cleanHue = cleanHue < 54 ? 30 : 138;
  }
  const cleanSat = Math.max(minSat, Math.min(1.0, s * 1.24));
  const cleanLight = Math.max(0.40, Math.min(maxLightness, l * 0.28 + targetLightness * 0.72));
  return hslToRgb(cleanHue, cleanSat, cleanLight);
}

function pickContrastCompanionHue(dominantHue: number): number {
  const h = ((dominantHue % 360) + 360) % 360;
  if (h < 78 || h >= 310) return 236; // warm yellow/orange/pink/red -> deep sapphire-indigo contrast
  if (h < 185) return 278;             // green/mint/cyan -> deep cosmic amethyst
  return 322;                          // blue/violet -> vibrant magenta-rose accent
}

/**
 * Extracts 2-3 pure distinct colors from a cover image using 24 fine 15° hue sectors
 * with light/dark contrast balancing (mixing dark tones for light covers and bright accents for dark covers).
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
        if (l > 0.68) highLightPixels++;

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
    const isDarkCover = (avgLight < 0.22 && brightRatio < 0.15) || totalChromatic < totalPixels * 0.018;
    const isLightCover = avgLight > 0.50 || highLightRatio > 0.28;

    if (isDarkCover) {
      const baseHue = faintWeight > 0.22
        ? (((Math.atan2(faintSin, faintCos) * 180) / Math.PI) + 360) % 360
        : 228;
      const accentHue = pickContrastCompanionHue(baseHue);
      return {
        id: 'dark-cover',
        primary: hslToRgb(baseHue, 0.92, 0.56),
        secondary: hslToRgb(accentHue, 0.94, 0.55),
        tertiary: hslToRgb((baseHue + 28) % 360, 0.88, 0.24),
        coreHighlight: hslToRgb(baseHue, 0.40, 0.88),
        brightnessScale: 0.98,
      };
    }

    const ranked = Array.from({ length: bucketCount }, (_, i) => i)
      .filter((b) => weightSum[b] > 0.001)
      .sort((a, b) => weightSum[b] - weightSum[a]);

    if (ranked.length === 0) return fallback;

    const bucketToRgb = (b: number): [number, number, number] => {
      const w = Math.max(1e-4, weightSum[b]);
      const hDeg = (((Math.atan2(sinSum[b], cosSum[b]) * 180) / Math.PI) + 360) % 360;
      const s = Math.max(0.76, Math.min(0.98, satSum[b] / w));
      const l = Math.max(0.42, Math.min(0.60, lightSum[b] / w));
      return hslToRgb(hDeg, s, l);
    };

    const bucketHue = (b: number) => (((Math.atan2(sinSum[b], cosSum[b]) * 180) / Math.PI) + 360) % 360;

    const dom = ranked[0];
    const h1 = bucketHue(dom);
    const maxL = isLightCover ? 0.49 : 0.56;
    const targetL = isLightCover ? 0.45 : 0.53;
    const c1 = purifyNebulaColor(bucketToRgb(dom), 0.86, targetL, maxL);

    const second = ranked.slice(1).find((b) => {
      const d = circularHueDistanceDeg(h1, bucketHue(b));
      const share = weightSum[b] / totalChromatic;
      return (d >= 28 && share >= 0.085) || (d >= 50 && share >= 0.055);
    });

    const h2 = second !== undefined ? bucketHue(second) : (h1 + (isLightCover ? 326 : 36)) % 360;
    const c2 = second !== undefined
      ? purifyNebulaColor(bucketToRgb(second), 0.84, isLightCover ? 0.43 : 0.52, isLightCover ? 0.48 : 0.55)
      : hslToRgb(h2, 0.90, isLightCover ? 0.43 : 0.52);

    const third = ranked.slice(1).find((b) => {
      if (b === second) return false;
      const hb = bucketHue(b);
      const share = weightSum[b] / totalChromatic;
      return circularHueDistanceDeg(h1, hb) >= 26 && circularHueDistanceDeg(h2, hb) >= 26 && share >= 0.05;
    });

    let c3: [number, number, number];
    if (isLightCover) {
      const thirdHue = third !== undefined ? bucketHue(third) : pickContrastCompanionHue(h1);
      const contrastHue = circularHueDistanceDeg(h1, thirdHue) >= 75 ? thirdHue : pickContrastCompanionHue(h1);
      c3 = hslToRgb(contrastHue, 0.88, 0.20);
    } else if (third !== undefined) {
      c3 = purifyNebulaColor(bucketToRgb(third), 0.84, 0.34, 0.44);
    } else {
      c3 = hslToRgb(pickContrastCompanionHue(h1), 0.88, avgLight < 0.34 ? 0.46 : 0.28);
    }

    return {
      id: 'extracted-cover',
      primary: c1,
      secondary: c2,
      tertiary: c3,
      coreHighlight: lerpRgb(c1, [255, 255, 255], 0.68),
      brightnessScale: isLightCover ? 0.82 : 0.94,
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
  uniform vec3 u_c1;
  uniform vec3 u_c2;
  uniform vec3 u_c3;
  uniform vec3 u_cCore;

  // C-infinity smooth analytic wave interference (zero floor() lattice lines or polygon corners)
  float smoothWave(vec3 p) {
    float a = sin(p.x * 1.15 + 0.62 * cos(p.y * 0.94 - p.z * 0.72));
    float b = cos(p.y * 1.12 - 0.58 * sin(p.x * 0.88 + p.z * 0.81));
    float c = sin((p.x * 0.74 + p.y * 0.67) + 0.52 * cos(p.z * 1.08 - p.x * 0.61));
    return 0.5 + 0.16667 * (a + b + c);
  }

  float curvedFbm(vec3 p) {
    float v = 0.0;
    float amp = 0.52;
    vec3 q = p;
    for (int i = 0; i < 4; i++) {
      v += amp * smoothWave(q);
      float nx = q.x * 1.48 - q.y * 1.11 + 1.42;
      float ny = q.x * 1.11 + q.y * 1.48 - 0.97;
      float nz = q.z * 1.29 + 0.34 * sin(q.x * 0.75) + 1.85;
      q = vec3(nx, ny, nz);
      amp *= 0.49;
    }
    return clamp(v, 0.0, 1.0);
  }

  vec2 curvedDomainWarp(vec2 p, float zTime, float warpAmt) {
    float wx = sin(p.y * 1.38 + zTime * 0.74 + 0.85 * cos(p.x * 1.12 - zTime * 0.45));
    float wy = cos(p.x * 1.32 - zTime * 0.66 + 0.85 * sin(p.y * 1.18 + zTime * 0.52));
    vec2 curl1 = vec2(wx, wy);

    vec2 r = vec2(p.x * 0.80 - p.y * 0.60, p.x * 0.60 + p.y * 0.80);
    float wx2 = cos(r.y * 2.25 - zTime * 0.92 + 0.55 * sin(r.x * 1.75));
    float wy2 = sin(r.x * 2.18 + zTime * 0.86 + 0.55 * cos(r.y * 1.82));
    vec2 curl2 = vec2(wx2 * 0.44, wy2 * 0.44);

    return p + (curl1 + curl2) * (warpAmt * 0.42);
  }

  void main() {
    vec2 res = max(u_resolution, vec2(1.0));
    vec2 uvRaw = gl_FragCoord.xy / res;
    vec2 uv = vec2(uvRaw.x, 1.0 - uvRaw.y);
    float aspect = res.x / res.y;

    vec2 coverOrigin = vec2(0.50, 0.25);
    vec2 p = vec2((uv.x - coverOrigin.x) * aspect, uv.y - coverOrigin.y);
    float dist = length(p);

    float morphT = u_time * 0.24;
    float warpAmt = 1.05 + u_mid * 0.38;
    float breathScale = 1.0 - u_bass * 0.09;

    // Dark cosmic rifts preserving depth & contrast even for bright covers
    vec2 voidWarp = curvedDomainWarp(p * 1.02 + u_flow * 0.30, morphT * 0.42 + 2.1, warpAmt * 0.85);
    float voidField = curvedFbm(vec3(voidWarp, morphT * 0.36 + 1.4));
    float cosmosContrast = smoothstep(0.24, 0.72, voidField);

    // Field 1 (Primary)
    vec2 w1 = curvedDomainWarp(p * (1.18 * breathScale) + u_flow * 0.52, morphT * 0.58 + 0.8, warpAmt);
    float f1 = curvedFbm(vec3(w1 + u_flow * 0.16, morphT * 0.48 + 0.4));
    float wMask1 = smoothstep(0.32, 0.76, f1) * (0.42 + 0.58 * cosmosContrast);

    // Field 2 (Secondary - independent phase & rotation)
    vec2 rotP2 = vec2(p.x * 0.78 - p.y * 0.62, p.x * 0.62 + p.y * 0.78);
    vec2 w2 = curvedDomainWarp(rotP2 * 1.28 - u_flow * 0.70 + vec2(2.1, -1.5), morphT * 0.66 + 4.9, warpAmt * 1.06);
    float f2 = curvedFbm(vec3(w2 - u_flow * 0.18, morphT * 0.54 + 3.1));
    float wMask2 = smoothstep(0.34, 0.77, f2) * (0.42 + 0.58 * cosmosContrast);

    // Field 3 (Tertiary - deep contrasting depth layer)
    vec2 rotP3 = vec2(p.x * 0.88 + p.y * 0.47, -p.x * 0.47 + p.y * 0.88);
    vec2 w3 = curvedDomainWarp(rotP3 * 1.04 + u_flow * 0.34 + vec2(-2.0, 2.5), morphT * 0.44 + 7.8, warpAmt * 0.88);
    float f3 = curvedFbm(vec3(w3 + u_flow * 0.11, morphT * 0.38 + 6.2));
    float wMask3 = smoothstep(0.26, 0.74, f3);

    // Smooth inter-color blending where clouds meet (zero broken edges)
    float overlap12 = smoothstep(0.08, 0.55, wMask1 * wMask2);
    float overlap13 = smoothstep(0.08, 0.55, wMask1 * wMask3);
    float overlap23 = smoothstep(0.08, 0.55, wMask2 * wMask3);

    vec3 softC1 = mix(u_c1, mix(u_c2, u_c3, 0.35), overlap12 * 0.34 + overlap13 * 0.24);
    vec3 softC2 = mix(u_c2, mix(u_c1, u_c3, 0.35), overlap12 * 0.34 + overlap23 * 0.24);
    vec3 softC3 = mix(u_c3, mix(u_c1, u_c2, 0.50), (overlap13 + overlap23) * 0.22);

    float weightSum = wMask1 + wMask2 + wMask3 * 0.85 + 0.001;
    vec3 blendedHue = (softC1 * wMask1 + softC2 * wMask2 + softC3 * (wMask3 * 0.85)) / weightSum;

    float maxCloud = max(wMask1, wMask2);
    float gasDensity = clamp(maxCloud * 0.82 + (wMask1 * 0.38 + wMask2 * 0.34 + wMask3 * 0.28) * 0.62, 0.0, 1.0);
    float smoothDensity = pow(smoothstep(0.08, 0.94, gasDensity), 1.08);

    vec3 spaceVoid = vec3(0.010, 0.008, 0.026);
    vec3 depthTone = u_c3 * (pow(wMask3, 1.25) * 0.44);
    vec3 nebula = spaceVoid + depthTone * (0.45 + 0.55 * (1.0 - maxCloud));
    nebula = mix(nebula, blendedHue * (0.76 + 0.32 * smoothDensity) + depthTone * 0.24, smoothDensity * 0.90);

    // Luminous cover aura
    float coverAura = exp(-dist * (2.35 - u_bass * 0.34));
    vec3 auraTint = mix(softC1, softC2, smoothstep(-0.45, 0.45, p.x));
    nebula += auraTint * (coverAura * (0.28 + u_bass * 0.14 + u_accent * 0.20));

    // Smooth curved internal plasma filaments inside cloud masses
    vec2 veinWarp = curvedDomainWarp(p * 1.42 + u_flow * 0.72, morphT * 0.70 + 9.4, 1.26 + u_mid * 0.28);
    float veinScalar = curvedFbm(vec3(veinWarp, morphT * 0.56 + 2.4));
    float veinLife = smoothstep(0.28, 0.74, smoothWave(vec3(p * 0.95 + u_flow * 0.32, morphT * 0.42 + 8.1)));
    float veinZone = clamp(maxCloud * 1.1 + wMask3 * 0.35, 0.0, 1.0) * veinLife;
    float veinDiff = veinScalar - 0.50;
    float veinCore = exp(-(veinDiff * veinDiff) * 210.0) * veinZone;
    float veinHalo = exp(-(veinDiff * veinDiff) * 34.0) * veinZone;

    vec3 veinColor = mix(blendedHue, u_cCore, 0.32);
    float veinBoost = 0.38 + u_high * 0.22 + u_accent * 0.30;
    nebula += veinColor * (veinCore * veinBoost + veinHalo * veinBoost * 0.46);

    // Fine nebula stardust shimmer
    float dustWave = smoothWave(vec3(p * 11.5 + u_flow * 1.1, morphT * 0.85))
                   * smoothWave(vec3(p * 17.3 - u_flow * 0.9, morphT * 1.05 + 3.1));
    float dustMask = smoothstep(0.62, 0.94, dustWave) * veinZone * (0.14 + u_high * 0.36);
    nebula += mix(u_cCore, softC1, 0.30) * dustMask;

    // Vibrance + soft shoulder highlight compression so colors stay punchy without washing out
    float luma = dot(nebula, vec3(0.299, 0.587, 0.114));
    nebula = max(mix(vec3(luma), nebula, 1.22), vec3(0.0));
    float peak = max(max(nebula.r, nebula.g), nebula.b);
    if (peak > 0.82) {
      float softPeak = 0.82 + (peak - 0.82) / (1.0 + (peak - 0.82) * 2.4);
      nebula *= softPeak / peak;
    }

    // Status bar & track title/time readability protection + bottom fade
    float statusGuard = 0.72 + 0.28 * smoothstep(0.02, 0.13, uv.y);
    float titleBandDist = abs(uv.y - 0.43);
    float titleGuard = 0.68 + 0.32 * smoothstep(0.025, 0.125, titleBandDist);
    float bottomFade = smoothstep(0.96, 0.59, uv.y);
    float accentPulse = 1.0 + u_accent * 0.20 + u_high * 0.08;

    vec3 finalRgb = nebula * (statusGuard * titleGuard * bottomFade * u_intensity * accentPulse);
    finalRgb = max(finalRgb, vec3(0.005, 0.004, 0.014) * (0.35 + 0.65 * bottomFade));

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
  const targetBrightnessScaleRef = useRef<number>(initialResolved.brightnessScale ?? 0.94);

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
      const p1 = alreadyPurified ? p.primary : purifyNebulaColor(p.primary, 0.84, 0.53, 0.56);
      const p2 = alreadyPurified ? p.secondary : purifyNebulaColor(p.secondary, 0.82, 0.51, 0.55);
      const p3 = alreadyPurified ? p.tertiary : purifyNebulaColor(p.tertiary, 0.78, 0.38, 0.46);
      targetBrightnessScaleRef.current = p.brightnessScale ?? 0.94;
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

      const targetIntensity = (playing ? 1.04 : 0.86) * targetBrightnessScaleRef.current;
      smoothPlayIntensity += (targetIntensity - smoothPlayIntensity) * Math.min(1, dt * 2.2);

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
        ? 0.34 + smoothMid * 0.50 + smoothBass * 0.24 + smoothAccent * 0.22
        : 0.12;
      timeSec += dt * morphSpeed;

      targetFlowAngle += dt * (0.045 + 0.035 * Math.sin(timeSec * 0.23));
      const steer = Math.min(1, dt * 0.65);
      flowDirX += (Math.cos(targetFlowAngle) - flowDirX) * steer;
      flowDirY += (Math.sin(targetFlowAngle) - flowDirY) * steer;

      const driftSpeed = playing ? 0.09 + smoothBass * 0.16 + smoothAccent * 0.09 : 0.028;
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
