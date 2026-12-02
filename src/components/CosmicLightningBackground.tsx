import React, { useEffect, useRef } from 'react';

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
  palette?: CoverEnergyPalette;
  isPlaying: boolean;
  audioEnergy?: number;
}

const TRACK_COVER_PALETTES: Record<string, CoverEnergyPalette> = {
  t1: {
    // Тётя в пролёте — Deep electric blue, royal violet, vibrant magenta-crimson & warm amber flare
    id: 't1',
    primary: [240, 24, 155],
    secondary: [52, 92, 255],
    tertiary: [255, 118, 38],
    coreHighlight: [255, 228, 252],
  },
  t2: {
    // русский рок — fiery amber, golden copper & deep crimson
    id: 't2',
    primary: [245, 130, 32],
    secondary: [220, 48, 38],
    tertiary: [255, 196, 68],
    coreHighlight: [255, 244, 214],
  },
  t3: {
    // электроника / синтвейв — electric cyan, cobalt blue & neon violet
    id: 't3',
    primary: [18, 178, 255],
    secondary: [96, 56, 255],
    tertiary: [0, 232, 198],
    coreHighlight: [224, 250, 255],
  },
  t4: {
    // фонк / драйв — ruby crimson, darkscarlet & purple plasma
    id: 't4',
    primary: [236, 28, 76],
    secondary: [158, 24, 224],
    tertiary: [255, 92, 54],
    coreHighlight: [255, 224, 234],
  },
  t5: {
    // чилл / лёгкая — emerald teal, soft sapphire & lavender
    id: 't5',
    primary: [24, 206, 168],
    secondary: [48, 118, 246],
    tertiary: [142, 84, 248],
    coreHighlight: [224, 255, 246],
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
  if (key.includes('электро') || key.includes('быстрее') || key.includes('synth')) {
    return TRACK_COVER_PALETTES.t3;
  }
  if (key.includes('энерг') || key.includes('фонк') || key.includes('тяж')) {
    return TRACK_COVER_PALETTES.t4;
  }
  if (key.includes('лёгк') || key.includes('чилл') || key.includes('джаз')) {
    return TRACK_COVER_PALETTES.t5;
  }
  return TRACK_COVER_PALETTES.t1;
}

interface Volumetric3dSubBranch {
  attachIndex: number;
  sideSign: number;
  pitchZ: number;
  length3d: number;
  phaseOffset: number;
  cycleDuration: number;
  noiseSeed: number;
  px: Float32Array;
  py: Float32Array;
}

interface Volumetric3dDischarge {
  baseAngle: number;
  angularVelocity: number;
  baseDepthZ: number;
  depthAmplitudeZ: number;
  depthSpeed: number;
  reach3d: number;
  helixGroup: number;
  helixPhaseOffset: number;
  cycleDuration: number;
  initialPhaseOffset: number;
  colorSlot: number;
  noiseSeed: number;
  subBranches: Volumetric3dSubBranch[];
  px: Float32Array;
  py: Float32Array;
  pz: Float32Array;
  ctrlX: Float32Array;
  ctrlY: Float32Array;
  ctrlZ: Float32Array;
}

interface Volumetric3dNebulaCloud {
  angle: number;
  angularSpeed: number;
  radius3d: number;
  baseZ: number;
  depthPhase: number;
  size3d: number;
  colorSlot: number;
}

interface Volumetric3dParticle {
  angle: number;
  angularSpeed: number;
  radialDist: number;
  radialPhase: number;
  zDepth: number;
  zSpeed: number;
  sizeDp: number;
  colorSlot: number;
}

const MAIN_POINTS = 17;
const SUB_POINTS = 8;

function lerpRgb(
  a: [number, number, number],
  b: [number, number, number],
  t: number
): [number, number, number] {
  const k = Math.max(0, Math.min(1, t));
  return [
    Math.round(a[0] + (b[0] - a[0]) * k),
    Math.round(a[1] + (b[1] - a[1]) * k),
    Math.round(a[2] + (b[2] - a[2]) * k),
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

/**
 * Cleans up dull, muddy, or low-saturation cover art colors into pure luminous plasma tones
 * while preserving the cover's authentic hue family.
 */
function purifyPlasmaColor(
  rgb: [number, number, number],
  hueShiftDeg = 0,
  minSat = 0.78,
  targetLightness = 0.58
): [number, number, number] {
  const [h, s, l] = rgbToHsl(rgb[0], rgb[1], rgb[2]);
  let cleanHue = (h + hueShiftDeg + 360) % 360;
  // Pull murky yellow-brown midtones toward clean gold/amber or vibrant crimson
  if (cleanHue >= 32 && cleanHue <= 54 && l < 0.48) {
    cleanHue = cleanHue < 43 ? 28 : 52;
  }
  const cleanSat = Math.max(minSat, Math.min(0.98, s * 1.15));
  const cleanLight = Math.max(0.46, Math.min(0.72, l * 0.45 + targetLightness * 0.55));
  return hslToRgb(cleanHue, cleanSat, cleanLight);
}

/**
 * Continuous 3D curl-like plasma wave field.
 * Evaluates smooth 3D trigonometric turbulence so discharges bend, morph, and undulate
 * organically in (X, Y, Z) without chaotic jumps or flickering.
 */
function smoothPlasmaField3D(
  x: number,
  y: number,
  z: number,
  time: number,
  seed: number
): [number, number, number] {
  const t1 = time * 0.42 + seed;
  const t2 = time * 0.27 - seed * 0.63;

  const nx =
    Math.sin(y * 2.5 + z * 1.9 + t1) * 0.52 +
    Math.cos(z * 3.8 - x * 2.2 + t2 * 1.35) * 0.31 +
    Math.sin((x + y) * 4.9 + t1 * 1.75) * 0.17;

  const ny =
    Math.cos(x * 2.6 - z * 2.1 + t2) * 0.52 +
    Math.sin(z * 3.6 + y * 2.4 - t1 * 1.25) * 0.31 +
    Math.cos((y - z) * 4.7 + t2 * 1.65) * 0.17;

  const nz =
    Math.sin(x * 2.3 + y * 2.5 - t1 * 0.9) * 0.55 +
    Math.cos(y * 3.4 - x * 2.8 + t2 * 1.15) * 0.3 +
    Math.sin((z + x) * 4.3 + t1 * 1.4) * 0.15;

  return [nx, ny, nz];
}

/**
 * Protects UI readability across the track title ("Тётя в пролёте" around yNorm ~ 0.38),
 * transport buttons (yNorm ~ 0.49), and bottom navigation while keeping energy rich
 * around the cover art and behind the 3D genre carousel.
 */
function computeUiReadabilityAttenuation(yNorm: number): number {
  const titleDelta = (yNorm - 0.385) / 0.058;
  const titleGuard = 1 - 0.54 * Math.exp(-titleDelta * titleDelta);

  const controlsDelta = (yNorm - 0.495) / 0.062;
  const controlsGuard = 1 - 0.34 * Math.exp(-controlsDelta * controlsDelta);

  let bottomFade = 1;
  if (yNorm > 0.68) {
    const t = Math.min(1, Math.max(0, (yNorm - 0.68) / 0.25));
    bottomFade = Math.pow(1 - t, 1.85);
  }

  return Math.max(0.03, Math.min(1, titleGuard * controlsGuard * bottomFade));
}

function buildSmoothSplinePath(
  ctx: CanvasRenderingContext2D,
  xs: Float32Array,
  ys: Float32Array,
  count: number
) {
  ctx.beginPath();
  if (count < 2) return;
  ctx.moveTo(xs[0], ys[0]);
  if (count === 2) {
    ctx.lineTo(xs[1], ys[1]);
    return;
  }
  for (let i = 1; i < count - 1; i++) {
    const midX = (xs[i] + xs[i + 1]) * 0.5;
    const midY = (ys[i] + ys[i + 1]) * 0.5;
    ctx.quadraticCurveTo(xs[i], ys[i], midX, midY);
  }
  ctx.lineTo(xs[count - 1], ys[count - 1]);
}

function createVolumetric3dScene() {
  const discharges: Volumetric3dDischarge[] = [];
  const totalDischarges = 10;

  for (let i = 0; i < totalDischarges; i++) {
    const baseAngle = (i / totalDischarges) * Math.PI * 2 + (i % 2 === 0 ? 0.12 : -0.09);
    const depthTier = i % 3; // 0 = foreground near camera, 1 = mid-space, 2 = deep nebula
    const baseDepthZ = depthTier === 0 ? -0.44 : depthTier === 1 ? 0.14 : 0.78;
    const depthAmp = depthTier === 0 ? 0.26 : depthTier === 1 ? 0.34 : 0.4;
    const angularVel = (i % 2 === 0 ? 1 : -1) * (0.028 + (i % 4) * 0.007);
    const reach3d = depthTier === 0 ? 1.12 : depthTier === 1 ? 1.28 : 1.46;

    const helixGroup = i < 6 ? Math.floor(i / 2) + 1 : 0;
    const helixOffset = (i % 2) * Math.PI;

    const subBranches: Volumetric3dSubBranch[] = [0, 1, 2].map((sIdx) => ({
      attachIndex: (3 + sIdx * 4 + (i % 3)) % (MAIN_POINTS - 4) + 2,
      sideSign: (sIdx + i) % 2 === 0 ? 1 : -1,
      pitchZ: (sIdx - 1) * 0.36,
      length3d: 0.25 + sIdx * 0.08 + (i % 2) * 0.05,
      phaseOffset: sIdx * 0.33 + i * 0.19,
      cycleDuration: 6.2 + sIdx * 1.7 + (i % 3) * 0.85,
      noiseSeed: i * 19.3 + sIdx * 7.1 + 3.7,
      px: new Float32Array(SUB_POINTS),
      py: new Float32Array(SUB_POINTS),
    }));

    discharges.push({
      baseAngle,
      angularVelocity: angularVel,
      baseDepthZ,
      depthAmplitudeZ: depthAmp,
      depthSpeed: 0.19 + (i % 4) * 0.05,
      reach3d,
      helixGroup,
      helixPhaseOffset: helixOffset,
      cycleDuration: 10.5 + (i % 4) * 2.3,
      initialPhaseOffset: (i / totalDischarges) * 0.95,
      colorSlot: i % 3,
      noiseSeed: i * 13.7 + 1.9,
      subBranches,
      px: new Float32Array(MAIN_POINTS),
      py: new Float32Array(MAIN_POINTS),
      pz: new Float32Array(MAIN_POINTS),
      ctrlX: new Float32Array(MAIN_POINTS),
      ctrlY: new Float32Array(MAIN_POINTS),
      ctrlZ: new Float32Array(MAIN_POINTS),
    });
  }

  const clouds: Volumetric3dNebulaCloud[] = [0, 1, 2, 3, 4, 5].map((cIdx) => ({
    angle: (cIdx / 6) * Math.PI * 2 + 0.35,
    angularSpeed: (cIdx % 2 === 0 ? 1 : -1) * (0.016 + cIdx * 0.004),
    radius3d: 0.32 + (cIdx % 3) * 0.24,
    baseZ: -0.22 + (cIdx % 3) * 0.44,
    depthPhase: cIdx * 1.3,
    size3d: 0.56 + (cIdx % 3) * 0.18,
    colorSlot: cIdx % 3,
  }));

  const particles: Volumetric3dParticle[] = Array.from({ length: 32 }, (_, pIdx) => ({
    angle: (pIdx / 32) * Math.PI * 2,
    angularSpeed: (pIdx % 2 === 0 ? 1 : -1) * (0.025 + (pIdx % 5) * 0.009),
    radialDist: 0.18 + ((pIdx * 17) % 100) / 100 * 0.85,
    radialPhase: pIdx * 0.77,
    zDepth: -0.58 + (pIdx % 8) * 0.22,
    zSpeed: 0.15 + (pIdx % 4) * 0.05,
    sizeDp: 1.4 + (pIdx % 3) * 0.85,
    colorSlot: pIdx % 4,
  }));

  const sortedIndices = new Int32Array(totalDischarges);
  const averageDepths = new Float32Array(totalDischarges);

  return {
    discharges,
    clouds,
    particles,
    sortedIndices,
    averageDepths,
  };
}

export const CosmicLightningBackground: React.FC<CosmicLightningBackgroundProps> = ({
  trackId,
  genre,
  artist,
  palette,
  isPlaying,
  audioEnergy = 0.5,
}) => {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const sceneRef = useRef(createVolumetric3dScene());

  const activePalette = resolveCoverPalette(trackId, genre, artist, palette);

  // Purify and harmonize target palette so dull covers never produce murky colors
  // and single-color covers always get rich multi-shade depth
  const purifiedPrimary = purifyPlasmaColor(activePalette.primary, 0, 0.82, 0.58);
  const purifiedSecondary = purifyPlasmaColor(activePalette.secondary, 16, 0.84, 0.56);
  const purifiedTertiary = purifyPlasmaColor(activePalette.tertiary, -22, 0.78, 0.52);
  const purifiedCore = lerpRgb(purifiedPrimary, [255, 255, 255], 0.75);

  const currentColorsRef = useRef({
    primary: [...purifiedPrimary] as [number, number, number],
    secondary: [...purifiedSecondary] as [number, number, number],
    tertiary: [...purifiedTertiary] as [number, number, number],
    coreHighlight: [...purifiedCore] as [number, number, number],
  });

  const targetColorsRef = useRef({
    primary: purifiedPrimary,
    secondary: purifiedSecondary,
    tertiary: purifiedTertiary,
    coreHighlight: purifiedCore,
  });

  useEffect(() => {
    const resolved = resolveCoverPalette(trackId, genre, artist, palette);
    const p1 = purifyPlasmaColor(resolved.primary, 0, 0.82, 0.58);
    const p2 = purifyPlasmaColor(resolved.secondary, 16, 0.84, 0.56);
    const p3 = purifyPlasmaColor(resolved.tertiary, -22, 0.78, 0.52);
    const core = lerpRgb(p1, [255, 255, 255], 0.75);

    targetColorsRef.current = {
      primary: p1,
      secondary: p2,
      tertiary: p3,
      coreHighlight: core,
    };
  }, [trackId, genre, artist, palette]);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let animationFrameId: number;
    let phaseTime = 14.0;
    let lastTimestamp = performance.now();
    let smoothedFrameMs = 16.6;

    const renderFrame = (now: number) => {
      const rawDtMs = now - lastTimestamp;
      lastTimestamp = now;

      if (rawDtMs > 0 && rawDtMs < 120) {
        smoothedFrameMs = smoothedFrameMs * 0.92 + rawDtMs * 0.08;
      }
      const highPerformanceTier = smoothedFrameMs < 24.5;

      // Advance simulation smoothly when playing and tab is visible
      const dtSec = Math.min(0.05, Math.max(0.001, rawDtMs / 1000));
      if (isPlaying && !document.hidden) {
        phaseTime += dtSec * (0.85 + audioEnergy * 0.35);
      }

      // Smooth palette transition (no abrupt color jumps on track change)
      const cur = currentColorsRef.current;
      const tgt = targetColorsRef.current;
      const colorStep = Math.min(1, dtSec * 2.4);
      cur.primary = lerpRgb(cur.primary, tgt.primary, colorStep);
      cur.secondary = lerpRgb(cur.secondary, tgt.secondary, colorStep);
      cur.tertiary = lerpRgb(cur.tertiary, tgt.tertiary, colorStep);
      cur.coreHighlight = lerpRgb(cur.coreHighlight, tgt.coreHighlight, colorStep);

      const dpr = Math.min(window.devicePixelRatio || 1, 2);
      const w = canvas.clientWidth;
      const h = canvas.clientHeight;
      if (canvas.width !== Math.floor(w * dpr) || canvas.height !== Math.floor(h * dpr)) {
        canvas.width = Math.floor(w * dpr);
        canvas.height = Math.floor(h * dpr);
      }

      ctx.save();
      ctx.scale(dpr, dpr);

      // Cover art origin in 3D space
      const originX = w * 0.5;
      const originY = h * 0.215;
      const worldScale = Math.min(w, h) * 0.54;
      const cameraFocal = 1.85;
      const cameraOffsetZ = 2.25;

      // 1. Deep space void base
      const bgGrad = ctx.createLinearGradient(0, 0, 0, h);
      bgGrad.addColorStop(0, '#04020A');
      bgGrad.addColorStop(0.55, '#030108');
      bgGrad.addColorStop(1, '#010003');
      ctx.fillStyle = bgGrad;
      ctx.fillRect(0, 0, w, h);

      const scene = sceneRef.current;
      const paletteSlots: [number, number, number][] = [
        cur.primary,
        cur.secondary,
        cur.tertiary,
        cur.coreHighlight,
      ];

      // 2. Volumetric 3D Nebula Clouds drifting in (X, Y, Z) behind and around discharges
      ctx.globalCompositeOperation = 'lighter';
      for (let cIdx = 0; cIdx < scene.clouds.length; cIdx++) {
        const cloud = scene.clouds[cIdx];
        const cAngle =
          cloud.angle +
          phaseTime * cloud.angularSpeed +
          0.18 * Math.sin(phaseTime * 0.24 + cloud.depthPhase);
        const cz =
          cloud.baseZ + 0.34 * Math.sin(phaseTime * 0.21 + cloud.depthPhase);
        const cx =
          Math.cos(cAngle) *
          cloud.radius3d *
          (0.88 + 0.14 * Math.sin(phaseTime * 0.31 + cIdx));
        const cy =
          Math.sin(cAngle) * cloud.radius3d * 0.85 + 0.15;

        const persp = cameraFocal / Math.max(0.45, cz + cameraOffsetZ);
        const sx = originX + cx * worldScale * persp;
        const sy = originY + cy * worldScale * persp;
        const sr = Math.max(45, cloud.size3d * worldScale * persp);

        const yNorm = Math.max(0, Math.min(1, sy / h));
        const uiGuard = computeUiReadabilityAttenuation(yNorm);
        const depthFade = Math.max(0.28, Math.min(1, (1.42 - cz) / 1.85));
        const cloudColor = paletteSlots[cloud.colorSlot];
        const alpha = (0.14 + 0.05 * audioEnergy) * depthFade * uiGuard;

        const nebulaGrad = ctx.createRadialGradient(sx, sy, 0, sx, sy, sr);
        nebulaGrad.addColorStop(
          0,
          `rgba(${cloudColor[0]}, ${cloudColor[1]}, ${cloudColor[2]}, ${alpha.toFixed(3)})`
        );
        nebulaGrad.addColorStop(
          0.48,
          `rgba(${cloudColor[0]}, ${cloudColor[1]}, ${cloudColor[2]}, ${(alpha * 0.42).toFixed(3)})`
        );
        nebulaGrad.addColorStop(1, 'rgba(0, 0, 0, 0)');

        ctx.fillStyle = nebulaGrad;
        ctx.beginPath();
        ctx.arc(sx, sy, sr, 0, Math.PI * 2);
        ctx.fill();
      }

      // Subtle central cover aura
      const auraRadius = w * (0.48 + 0.04 * Math.sin(phaseTime * 0.8));
      const auraGrad = ctx.createRadialGradient(
        originX,
        originY,
        0,
        originX,
        originY,
        auraRadius
      );
      auraGrad.addColorStop(
        0,
        `rgba(${cur.primary[0]}, ${cur.primary[1]}, ${cur.primary[2]}, ${(0.2 + audioEnergy * 0.08).toFixed(3)})`
      );
      auraGrad.addColorStop(
        0.45,
        `rgba(${cur.secondary[0]}, ${cur.secondary[1]}, ${cur.secondary[2]}, 0.075)`
      );
      auraGrad.addColorStop(1, 'rgba(0, 0, 0, 0)');
      ctx.fillStyle = auraGrad;
      ctx.beginPath();
      ctx.arc(originX, originY, auraRadius, 0, Math.PI * 2);
      ctx.fill();

      // 3. Evaluate 3D coordinates (X, Y, Z) of every discharge and perspective-project them
      const discharges = scene.discharges;
      for (let dIdx = 0; dIdx < discharges.length; dIdx++) {
        const d = discharges[dIdx];
        const liveAngle =
          d.baseAngle +
          phaseTime * d.angularVelocity +
          0.22 * Math.sin(phaseTime * 0.25 + d.noiseSeed);

        const dirX = Math.cos(liveAngle);
        const dirY = Math.sin(liveAngle);
        const perpX = -dirY;
        const perpY = dirX;

        const baseZ =
          d.baseDepthZ +
          d.depthAmplitudeZ * Math.sin(phaseTime * d.depthSpeed + d.noiseSeed);

        let sumZ = 0;
        for (let i = 0; i < MAIN_POINTS; i++) {
          const u = i / (MAIN_POINTS - 1);
          const radialDist = (0.1 + u * d.reach3d) * (1 + 0.04 * audioEnergy);

          // Helical 3D intertwining for paired filaments
          let helixLat = 0;
          let helixZ = 0;
          if (d.helixGroup > 0) {
            const helixAngle =
              u * 5.2 - phaseTime * 0.72 + d.helixPhaseOffset;
            const envelope = Math.sin(u * Math.PI) * 0.14;
            helixLat = Math.sin(helixAngle) * envelope;
            helixZ = Math.cos(helixAngle) * envelope;
          }

          // Smooth 3D plasma curl noise bending the filament in X, Y, Z
          const sampleX = dirX * u * 1.45;
          const sampleY = dirY * u * 1.45;
          const sampleZ = baseZ + u * 0.42;
          const [nx, ny, nz] = smoothPlasmaField3D(
            sampleX,
            sampleY,
            sampleZ,
            phaseTime,
            d.noiseSeed
          );

          const bendEnvelope = Math.pow(u, 0.82) * 0.27;
          const x3d =
            dirX * radialDist +
            perpX * (helixLat + nx * bendEnvelope) +
            ny * bendEnvelope * 0.35;
          const y3d =
            dirY * radialDist * 1.06 +
            perpY * (helixLat + ny * bendEnvelope) +
            nx * bendEnvelope * 0.35;
          const z3d = Math.max(
            -0.78,
            Math.min(1.25, baseZ + helixZ + nz * (0.24 * u))
          );

          d.ctrlX[i] = x3d;
          d.ctrlY[i] = y3d;
          d.ctrlZ[i] = z3d;
          sumZ += z3d;

          const persp = cameraFocal / Math.max(0.42, z3d + cameraOffsetZ);
          d.px[i] = originX + x3d * worldScale * persp;
          d.py[i] = originY + y3d * worldScale * persp;
          d.pz[i] = z3d;
        }

        scene.averageDepths[dIdx] = sumZ / MAIN_POINTS;
        scene.sortedIndices[dIdx] = dIdx;
      }

      // 4. Sort discharges back-to-front by average Z depth (far nebula first, near foreground last)
      for (let i = 1; i < discharges.length; i++) {
        const keyIdx = scene.sortedIndices[i];
        const keyDepth = scene.averageDepths[keyIdx];
        let j = i - 1;
        while (j >= 0 && scene.averageDepths[scene.sortedIndices[j]] < keyDepth) {
          scene.sortedIndices[j + 1] = scene.sortedIndices[j];
          j--;
        }
        scene.sortedIndices[j + 1] = keyIdx;
      }

      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';

      // 5. Render living 3D discharges and their sprouting/dissolving 3D sub-branches
      for (let orderIdx = 0; orderIdx < discharges.length; orderIdx++) {
        const dIdx = scene.sortedIndices[orderIdx];
        const d = discharges[dIdx];
        const avgZ = scene.averageDepths[dIdx];

        // Smooth lifecycle emergence & dissolution bell curve (zero flickering)
        const rawCycle =
          (phaseTime / d.cycleDuration + d.initialPhaseOffset) % 1.0;
        const lifePhase = rawCycle < 0 ? rawCycle + 1 : rawCycle;
        const lifeEnvelope = Math.pow(Math.sin(lifePhase * Math.PI), 1.55);
        if (lifeEnvelope < 0.025) continue;

        const depthScale = Math.max(0.45, Math.min(1.32, (1.52 - avgZ) / 1.72));
        const depthAlpha = Math.max(0.24, Math.min(1.0, (1.42 - avgZ) / 1.65));

        const midYNorm = Math.max(
          0,
          Math.min(1, d.py[Math.floor(MAIN_POINTS / 2)] / h)
        );
        const uiAttenuation = computeUiReadabilityAttenuation(midYNorm);

        const visibility =
          lifeEnvelope *
          depthAlpha *
          uiAttenuation *
          (0.84 + 0.16 * audioEnergy);
        if (visibility < 0.025) continue;

        const branchColor = paletteSlots[d.colorSlot];

        // Traveling longitudinal energy wave so brightness varies along the length
        const pulsePos =
          0.18 +
          0.62 *
            (0.5 + 0.5 * Math.sin(phaseTime * 0.68 + d.noiseSeed));
        const pulseIdx = Math.min(
          MAIN_POINTS - 2,
          Math.max(1, Math.round(pulsePos * (MAIN_POINTS - 1)))
        );

        const startX = d.px[0];
        const startY = d.py[0];
        const endX = d.px[MAIN_POINTS - 1];
        const endY = d.py[MAIN_POINTS - 1];

        // Build smooth quadratic spline path for the main 3D discharge
        buildSmoothSplinePath(ctx, d.px, d.py, MAIN_POINTS);

        // Longitudinal gradient for non-uniform brightness along the filament
        const makeBranchGradient = (peakAlpha: number, coreMix = 0) => {
          const c =
            coreMix > 0
              ? lerpRgb(branchColor, cur.coreHighlight, coreMix)
              : branchColor;
          const grad = ctx.createLinearGradient(startX, startY, endX, endY);
          grad.addColorStop(
            0,
            `rgba(${c[0]}, ${c[1]}, ${c[2]}, ${(peakAlpha * 0.15).toFixed(3)})`
          );
          grad.addColorStop(
            Math.max(0.08, pulsePos - 0.25),
            `rgba(${c[0]}, ${c[1]}, ${c[2]}, ${(peakAlpha * 0.65).toFixed(3)})`
          );
          grad.addColorStop(
            pulsePos,
            `rgba(${c[0]}, ${c[1]}, ${c[2]}, ${peakAlpha.toFixed(3)})`
          );
          grad.addColorStop(
            Math.min(0.92, pulsePos + 0.25),
            `rgba(${c[0]}, ${c[1]}, ${c[2]}, ${(peakAlpha * 0.55).toFixed(3)})`
          );
          grad.addColorStop(1, 'rgba(0, 0, 0, 0)');
          return grad;
        };

        // Pass 1: Wide volumetric atmospheric halo
        ctx.strokeStyle = makeBranchGradient(0.16 * visibility, 0);
        ctx.lineWidth = 13 * depthScale;
        ctx.stroke();

        // Pass 2: Medium emissive plasma aura
        ctx.strokeStyle = makeBranchGradient(0.42 * visibility, 0.22);
        ctx.lineWidth = 4.4 * depthScale;
        ctx.stroke();

        // Pass 3: Razor-thin hot filament core
        ctx.strokeStyle = makeBranchGradient(0.88 * visibility, 0.78);
        ctx.lineWidth = 1.25 * depthScale;
        ctx.stroke();

        // Soft glowing plasma node at the energy heart along the curve
        const heartX = d.px[pulseIdx];
        const heartY = d.py[pulseIdx];
        const heartR = 14 * depthScale;
        const heartGrad = ctx.createRadialGradient(
          heartX,
          heartY,
          0,
          heartX,
          heartY,
          heartR
        );
        heartGrad.addColorStop(
          0,
          `rgba(${cur.coreHighlight[0]}, ${cur.coreHighlight[1]}, ${cur.coreHighlight[2]}, ${(0.62 * visibility).toFixed(3)})`
        );
        heartGrad.addColorStop(
          0.4,
          `rgba(${branchColor[0]}, ${branchColor[1]}, ${branchColor[2]}, ${(0.24 * visibility).toFixed(3)})`
        );
        heartGrad.addColorStop(1, 'rgba(0, 0, 0, 0)');
        ctx.fillStyle = heartGrad;
        ctx.beginPath();
        ctx.arc(heartX, heartY, heartR, 0, Math.PI * 2);
        ctx.fill();

        // 5b. Procedural 3D sub-branches that softly sprout, grow outward, bend, and dissolve
        // Kept deliberately subtle ("вторичные — едва заметными")
        const maxSubs = highPerformanceTier ? d.subBranches.length : 1;
        for (let sIdx = 0; sIdx < maxSubs; sIdx++) {
          const sub = d.subBranches[sIdx];
          const rawSubCycle =
            (phaseTime / sub.cycleDuration + sub.phaseOffset) % 1.0;
          const subCycle = rawSubCycle < 0 ? rawSubCycle + 1 : rawSubCycle;

          const subLife = Math.pow(Math.sin(subCycle * Math.PI), 1.7);
          const subVisibility = visibility * subLife * 0.42;
          if (subVisibility < 0.018) continue;

          const growthFactor = Math.min(
            1,
            Math.max(0.28, Math.sin(subCycle * Math.PI * 0.85) * 1.12)
          );

          const aIdx = sub.attachIndex;
          const ax = d.ctrlX[aIdx];
          const ay = d.ctrlY[aIdx];
          const az = d.ctrlZ[aIdx];

          const tx = d.ctrlX[aIdx + 1] - d.ctrlX[aIdx - 1];
          const ty = d.ctrlY[aIdx + 1] - d.ctrlY[aIdx - 1];
          const tLen = Math.max(
            0.001,
            Math.hypot(tx, ty)
          );
          const ux = tx / tLen;
          const uy = ty / tLen;

          // Fork angle ~38 degrees off parent tangent in 3D
          const forkCos = 0.78;
          const forkSin = 0.62 * sub.sideSign;
          const bDirX = ux * forkCos - uy * forkSin;
          const bDirY = uy * forkCos + ux * forkSin;

          for (let k = 0; k < SUB_POINTS; k++) {
            const v = (k / (SUB_POINTS - 1)) * growthFactor;
            const dist = v * sub.length3d;

            const [snx, sny, snz] = smoothPlasmaField3D(
              ax + bDirX * dist * 1.6,
              ay + bDirY * dist * 1.6,
              az + sub.pitchZ * dist,
              phaseTime * 1.1,
              sub.noiseSeed
            );

            const bend = Math.pow(v, 0.9) * 0.13;
            const sx3d = ax + bDirX * dist + snx * bend;
            const sy3d = ay + bDirY * dist + sny * bend;
            const sz3d = Math.max(
              -0.78,
              Math.min(1.28, az + sub.pitchZ * dist + snz * bend * 0.8)
            );

            const sPersp =
              cameraFocal / Math.max(0.42, sz3d + cameraOffsetZ);
            sub.px[k] = originX + sx3d * worldScale * sPersp;
            sub.py[k] = originY + sy3d * worldScale * sPersp;
          }

          buildSmoothSplinePath(ctx, sub.px, sub.py, SUB_POINTS);

          // Subtle secondary halo
          ctx.strokeStyle = `rgba(${branchColor[0]}, ${branchColor[1]}, ${branchColor[2]}, ${(0.22 * subVisibility).toFixed(3)})`;
          ctx.lineWidth = 2.6 * depthScale;
          ctx.stroke();

          // Whisper-thin secondary filament core
          const subCore = lerpRgb(branchColor, cur.coreHighlight, 0.55);
          ctx.strokeStyle = `rgba(${subCore[0]}, ${subCore[1]}, ${subCore[2]}, ${(0.52 * subVisibility).toFixed(3)})`;
          ctx.lineWidth = 0.75 * depthScale;
          ctx.stroke();
        }
      }

      // 6. Volumetric 3D energy particles floating across depth layers
      const particleLimit = highPerformanceTier ? scene.particles.length : 16;
      for (let pIdx = 0; pIdx < particleLimit; pIdx++) {
        const p = scene.particles[pIdx];
        const pAngle = p.angle + phaseTime * p.angularSpeed;
        const pRad =
          p.radialDist *
          (0.84 + 0.16 * Math.sin(phaseTime * 0.35 + p.radialPhase));
        const pz =
          p.zDepth + 0.42 * Math.sin(phaseTime * p.zSpeed + p.radialPhase);

        const px3d = Math.cos(pAngle) * pRad;
        const py3d = Math.sin(pAngle) * pRad * 1.08 + 0.08;

        const persp = cameraFocal / Math.max(0.45, pz + cameraOffsetZ);
        const sx = originX + px3d * worldScale * persp;
        const sy = originY + py3d * worldScale * persp;

        if (sx < -20 || sx > w + 20 || sy < -20 || sy > h + 20) continue;

        const yNorm = Math.max(0, Math.min(1, sy / h));
        const uiAtten = computeUiReadabilityAttenuation(yNorm);
        const pLife =
          0.5 + 0.5 * Math.sin(phaseTime * 0.9 + p.radialPhase * 2.1);
        const depthAlpha = Math.max(0.2, Math.min(1, (1.42 - pz) / 1.8));
        const alpha = (0.18 + 0.44 * pLife) * depthAlpha * uiAtten;
        if (alpha < 0.03) continue;

        const pColor = paletteSlots[p.colorSlot];
        const pRadius = Math.max(0.8, p.sizeDp * persp * 0.85);

        const pGrad = ctx.createRadialGradient(
          sx,
          sy,
          0,
          sx,
          sy,
          pRadius * 3.4
        );
        pGrad.addColorStop(
          0,
          `rgba(${cur.coreHighlight[0]}, ${cur.coreHighlight[1]}, ${cur.coreHighlight[2]}, ${alpha.toFixed(3)})`
        );
        pGrad.addColorStop(
          0.45,
          `rgba(${pColor[0]}, ${pColor[1]}, ${pColor[2]}, ${(alpha * 0.42).toFixed(3)})`
        );
        pGrad.addColorStop(1, 'rgba(0, 0, 0, 0)');

        ctx.fillStyle = pGrad;
        ctx.beginPath();
        ctx.arc(sx, sy, pRadius * 3.4, 0, Math.PI * 2);
        ctx.fill();
      }

      // 7. Protective UI Readability & Deep Bottom Darkening Overlay
      ctx.globalCompositeOperation = 'source-over';
      const vignette = ctx.createLinearGradient(0, 0, 0, h);
      vignette.addColorStop(0, 'rgba(2, 1, 6, 0.35)');
      vignette.addColorStop(0.18, 'rgba(2, 1, 6, 0.05)');
      vignette.addColorStop(0.38, 'rgba(3, 1, 8, 0.36)'); // Protects track title text
      vignette.addColorStop(0.54, 'rgba(3, 1, 8, 0.16)'); // Keeps 3D genre wheel atmospheric
      vignette.addColorStop(0.75, 'rgba(2, 1, 6, 0.62)');
      vignette.addColorStop(0.9, 'rgba(1, 0, 4, 0.92)');
      vignette.addColorStop(1, 'rgba(1, 0, 3, 0.98)');
      ctx.fillStyle = vignette;
      ctx.fillRect(0, 0, w, h);

      ctx.restore();
      animationFrameId = requestAnimationFrame(renderFrame);
    };

    animationFrameId = requestAnimationFrame(renderFrame);
    return () => cancelAnimationFrame(animationFrameId);
  }, [isPlaying, audioEnergy]);

  return (
    <canvas
      ref={canvasRef}
      className="pointer-events-none absolute inset-0 z-0 h-full w-full"
    />
  );
};
