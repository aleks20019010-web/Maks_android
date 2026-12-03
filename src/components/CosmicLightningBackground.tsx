import React, { useEffect, useRef } from 'react';
import type { AudioBands } from '../core/localAudioEngine';

export interface CoverEnergyPalette {
  id: string;
  primary: [number, number, number];
  secondary: [number, number, number];
  tertiary: [number, number, number];
  coreHighlight: [number, number, number];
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
 * Purifies cover hues into vivid cosmic gas tones while preserving hue identity
 * and keeping distinct colors separated instead of blending into gray/olive mud.
 */
function purifyNebulaColor(
  rgb: [number, number, number],
  minSat = 0.92,
  targetLightness = 0.51
): [number, number, number] {
  const [h, s, l] = rgbToHsl(rgb[0], rgb[1], rgb[2]);
  let cleanHue = (h + 360) % 360;
  if (cleanHue >= 38 && cleanHue <= 74 && s < 0.78) {
    cleanHue = cleanHue < 54 ? 30 : 138;
  }
  const cleanSat = Math.max(minSat, Math.min(1.0, s * 1.24));
  const cleanLight = Math.max(0.46, Math.min(0.56, l * 0.30 + targetLightness * 0.70));
  return hslToRgb(cleanHue, cleanSat, cleanLight);
}

/**
 * Extracts 2-3 pure distinct colors from a cover image URL using 24 fine 15° hue sectors.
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
    let totalChromatic = 0;

    for (let y = 0; y < size; y++) {
      const ny = y / (size - 1) - 0.5;
      for (let x = 0; x < size; x++) {
        const nx = x / (size - 1) - 0.5;
        const idx = (y * size + x) * 4;
        if (data[idx + 3] < 40) continue;

        const [h, s, l] = rgbToHsl(data[idx], data[idx + 1], data[idx + 2]);
        totalPixels++;
        totalLight += l;
        if (l > 0.30) brightPixels++;

        if (l > 0.12 && l < 0.94 && s > 0.16) {
          const centerWeight = Math.max(0.6, Math.min(1.18, 1.18 - Math.hypot(nx, ny)));
          const w = Math.pow(s, 1.35) * Math.pow(l, 0.75) * centerWeight;
          const b = Math.min(bucketCount - 1, Math.max(0, Math.floor(h / 15)));
          const hRad = (h * Math.PI) / 180;
          weightSum[b] += w;
          cosSum[b] += Math.cos(hRad) * w;
          sinSum[b] += Math.sin(hRad) * w;
          satSum[b] += s * w;
          lightSum[b] += l * w;
          totalChromatic += w;
        }
      }
    }

    if (totalPixels === 0 || (totalLight / totalPixels < 0.18 && brightPixels / totalPixels < 0.11) || totalChromatic < totalPixels * 0.018) {
      return {
        id: 'dark-cover',
        primary: [32, 118, 255],
        secondary: [152, 34, 255],
        tertiary: [0, 206, 232],
        coreHighlight: [222, 236, 255],
      };
    }

    const ranked = Array.from({ length: bucketCount }, (_, i) => i)
      .filter((b) => weightSum[b] > 0.001)
      .sort((a, b) => weightSum[b] - weightSum[a]);

    if (ranked.length === 0) return fallback;

    const bucketToRgb = (b: number): [number, number, number] => {
      const w = Math.max(1e-4, weightSum[b]);
      const hDeg = (((Math.atan2(sinSum[b], cosSum[b]) * 180) / Math.PI) + 360) % 360;
      const s = Math.max(0.76, Math.min(0.96, satSum[b] / w));
      const l = Math.max(0.48, Math.min(0.66, lightSum[b] / w));
      return hslToRgb(hDeg, s, l);
    };

    const bucketHue = (b: number) => (((Math.atan2(sinSum[b], cosSum[b]) * 180) / Math.PI) + 360) % 360;

    const dom = ranked[0];
    const h1 = bucketHue(dom);
    const c1 = purifyNebulaColor(bucketToRgb(dom), 0.80, 0.58);

    const second = ranked.slice(1).find((b) => {
      const d = circularHueDistanceDeg(h1, bucketHue(b));
      const share = weightSum[b] / totalChromatic;
      return (d >= 28 && share >= 0.085) || (d >= 50 && share >= 0.055);
    });

    const h2 = second !== undefined ? bucketHue(second) : (h1 + 34) % 360;
    const c2 = second !== undefined
      ? purifyNebulaColor(bucketToRgb(second), 0.78, 0.56)
      : hslToRgb(h2, 0.86, 0.56);

    const third = ranked.slice(1).find((b) => {
      if (b === second) return false;
      const hb = bucketHue(b);
      const share = weightSum[b] / totalChromatic;
      return circularHueDistanceDeg(h1, hb) >= 26 && circularHueDistanceDeg(h2, hb) >= 26 && share >= 0.05;
    });

    const c3 = third !== undefined
      ? purifyNebulaColor(bucketToRgb(third), 0.74, 0.52)
      : hslToRgb((h1 - 38 + 360) % 360, 0.80, 0.50);

    return {
      id: 'extracted-cover',
      primary: c1,
      secondary: c2,
      tertiary: c3,
      coreHighlight: lerpRgb(c1, [255, 255, 255], 0.72),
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

  float hash31(vec3 p) {
    p = fract(p * vec3(127.1, 311.7, 74.7));
    p += dot(p, p.yzx + 34.53);
    return fract((p.x + p.y) * p.z);
  }

  float noise3d(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    vec3 u = f * f * (3.0 - 2.0 * f);

    float n000 = hash31(i + vec3(0.0, 0.0, 0.0));
    float n100 = hash31(i + vec3(1.0, 0.0, 0.0));
    float n010 = hash31(i + vec3(0.0, 1.0, 0.0));
    float n110 = hash31(i + vec3(1.0, 1.0, 0.0));
    float n001 = hash31(i + vec3(0.0, 0.0, 1.0));
    float n101 = hash31(i + vec3(1.0, 0.0, 1.0));
    float n011 = hash31(i + vec3(0.0, 1.0, 1.0));
    float n111 = hash31(i + vec3(1.0, 1.0, 1.0));

    float nx00 = mix(n000, n100, u.x);
    float nx10 = mix(n010, n110, u.x);
    float nx01 = mix(n001, n101, u.x);
    float nx11 = mix(n011, n111, u.x);

    float nxy0 = mix(nx00, nx10, u.y);
    float nxy1 = mix(nx01, nx11, u.y);

    return mix(nxy0, nxy1, u.z);
  }

  float fbm3d(vec3 p) {
    float v = 0.0;
    float a = 0.585;
    for (int i = 0; i < 3; i++) {
      v += a * noise3d(p);
      p = vec3(
        p.x * 1.56 - p.y * 1.12 + 1.37,
        p.x * 1.12 + p.y * 1.56 - 0.89,
        p.z * 1.42 + 2.13
      );
      a *= 0.48;
    }
    return clamp(v, 0.0, 1.0);
  }

  vec2 domainWarp(vec2 q, float zTime, float warpStrength) {
    float wx = fbm3d(vec3(q * 1.05 + vec2(1.7, 3.2), zTime)) - 0.5;
    float wy = fbm3d(vec3(q * 1.05 + vec2(5.4, -2.1), zTime + 4.8)) - 0.5;
    return q + vec2(wx, wy) * warpStrength;
  }

  void main() {
    vec2 res = max(u_resolution, vec2(1.0));
    vec2 uvRaw = gl_FragCoord.xy / res;
    vec2 uv = vec2(uvRaw.x, 1.0 - uvRaw.y);
    float aspect = res.x / res.y;

    vec2 coverOrigin = vec2(0.50, 0.25);
    vec2 p = vec2((uv.x - coverOrigin.x) * aspect, uv.y - coverOrigin.y);
    float dist = length(p);

    float morphT = u_time * 0.20;
    float warpAmt = 0.98 + u_mid * 0.36;
    float breathScale = 1.0 - u_bass * 0.09;

    // Field 1 (Primary)
    vec2 w1 = domainWarp(p * (1.26 * breathScale) + u_flow * 0.55, morphT * 0.55 + 1.1, warpAmt);
    float f1 = fbm3d(vec3(w1 + u_flow * 0.18, morphT * 0.48 + 0.6));
    float mask1 = smoothstep(0.39, 0.68, f1);
    float glow1 = smoothstep(0.28, 0.62, f1) * 0.44;

    // Field 2 (Secondary - independent phase & rotation)
    vec2 rotP2 = vec2(p.x * 0.78 - p.y * 0.62, p.x * 0.62 + p.y * 0.78);
    vec2 w2 = domainWarp(rotP2 * 1.46 - u_flow * 0.78 + vec2(2.6, -1.7), morphT * 0.68 + 5.2, warpAmt * 1.08);
    float f2 = fbm3d(vec3(w2 - u_flow * 0.22, morphT * 0.58 + 3.4));
    float mask2 = smoothstep(0.41, 0.70, f2);
    float glow2 = smoothstep(0.30, 0.64, f2) * 0.40;

    // Field 3 (Tertiary - deep parallax layer)
    vec2 rotP3 = vec2(p.x * 0.88 + p.y * 0.47, -p.x * 0.47 + p.y * 0.88);
    vec2 w3 = domainWarp(rotP3 * 1.12 + u_flow * 0.36 + vec2(-2.3, 2.9), morphT * 0.44 + 8.7, warpAmt * 0.86);
    float f3 = fbm3d(vec3(w3 + u_flow * 0.12, morphT * 0.40 + 6.9));
    float mask3 = smoothstep(0.38, 0.69, f3);

    // Vivid neon screen blend over obsidian dark space
    vec3 spaceVoid = vec3(0.008, 0.006, 0.020);
    vec3 col1 = u_c1 * (pow(mask1, 1.15) * 0.94 + glow1 * 0.56);
    vec3 col2 = u_c2 * (pow(mask2, 1.15) * 0.88 + glow2 * 0.50);
    vec3 col3 = u_c3 * (pow(mask3, 1.18) * 0.80);

    vec3 nebula = spaceVoid;
    nebula = 1.0 - (1.0 - nebula) * (1.0 - clamp(col3, 0.0, 0.96));
    nebula = 1.0 - (1.0 - nebula) * (1.0 - clamp(col1, 0.0, 0.96));
    nebula = 1.0 - (1.0 - nebula) * (1.0 - clamp(col2, 0.0, 0.96));

    // Luminous cover aura
    float coverAura = exp(-dist * (2.02 - u_bass * 0.35));
    vec3 auraTint = mix(u_c1, u_c2, smoothstep(-0.35, 0.35, p.x));
    nebula += auraTint * (coverAura * (0.34 + u_bass * 0.16 + u_accent * 0.24));

    // Soft glowing internal plasma veins strictly inside cloud masses
    vec2 veinWarp = domainWarp(p * 1.55 + u_flow * 0.88, morphT * 0.76 + 11.4, 1.38 + u_mid * 0.30);
    float veinScalar = fbm3d(vec3(veinWarp, morphT * 0.62 + 2.8));
    float cloudPresence = clamp(max(mask1, mask2) * 1.15 + mask3 * 0.55, 0.0, 1.0);
    float veinLife = smoothstep(0.32, 0.68, noise3d(vec3(p * 1.05 + u_flow * 0.35, morphT * 0.45 + 9.2)));
    float veinCore = exp(-abs(veinScalar - 0.51) * 16.0) * cloudPresence * veinLife;
    float veinHalo = exp(-abs(veinScalar - 0.51) * 6.0) * cloudPresence * veinLife;

    vec3 veinColor = mix(mix(u_c1, u_c2, mask2 / max(mask1 + mask2, 0.001)), u_cCore, 0.38);
    float veinBoost = 0.44 + u_high * 0.24 + u_accent * 0.36;
    nebula += veinColor * (veinCore * veinBoost + veinHalo * veinBoost * 0.48);

    // Fine nebula stardust shimmer
    float dustNoise = noise3d(vec3(p * 16.0 + u_flow * 1.4, morphT * 1.1));
    float dustMask = smoothstep(0.84, 0.985, dustNoise) * cloudPresence * (0.18 + u_high * 0.46);
    nebula += mix(u_cCore, u_c1, 0.35) * dustMask;

    // Vibrance boost keeps neon hues pure and punchy
    float luma = dot(nebula, vec3(0.299, 0.587, 0.114));
    nebula = max(mix(vec3(luma), nebula, 1.32), vec3(0.0));

    // Readability protection behind track title (~0.43) & smooth bottom darkening
    float titleBandDist = abs(uv.y - 0.43);
    float titleGuard = 0.80 + 0.20 * smoothstep(0.02, 0.09, titleBandDist);
    float bottomFade = smoothstep(0.96, 0.60, uv.y);
    float accentPulse = 1.0 + u_accent * 0.24 + u_high * 0.10;

    vec3 finalRgb = nebula * (titleGuard * bottomFade * u_intensity * accentPulse);
    finalRgb = max(finalRgb, vec3(0.004, 0.004, 0.012) * (0.35 + 0.65 * bottomFade));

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
  const initialP1 = purifyNebulaColor(initialResolved.primary, 0.80, 0.58);
  const initialP2 = purifyNebulaColor(initialResolved.secondary, 0.78, 0.56);
  const initialP3 = purifyNebulaColor(initialResolved.tertiary, 0.74, 0.52);
  const initialCore = lerpRgb(initialP1, [255, 255, 255], 0.72);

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
    const applyPalette = (p: CoverEnergyPalette) => {
      const p1 = purifyNebulaColor(p.primary, 0.80, 0.58);
      const p2 = purifyNebulaColor(p.secondary, 0.78, 0.56);
      const p3 = purifyNebulaColor(p.tertiary, 0.74, 0.52);
      targetColorsRef.current = {
        primary: p1,
        secondary: p2,
        tertiary: p3,
        coreHighlight: lerpRgb(p1, [255, 255, 255], 0.72),
      };
    };

    applyPalette(resolved);

    if (coverUrl && !palette) {
      let cancelled = false;
      const img = new Image();
      img.crossOrigin = 'anonymous';
      img.onload = () => {
        if (!cancelled) {
          applyPalette(extractPaletteFromImage(img, resolved));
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

      const targetIntensity = playing ? 1.06 : 0.88;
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
