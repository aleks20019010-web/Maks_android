import { useEffect, useMemo, useRef } from 'react';

interface TrackPalette {
  c1: [number, number, number];
  c2: [number, number, number];
  c3: [number, number, number];
  core: [number, number, number];
  brightness: number;
}

interface BranchSpec {
  baseAngle: number;
  reach: number;
  colorSlot: number;
  phaseOffset: number;
  trunkX: number[];
  trunkY: number[];
  fork1Start: number;
  fork1X: number[];
  fork1Y: number[];
  fork2Start: number;
  fork2X: number[];
  fork2Y: number[];
}

interface SparkSpec {
  angle: number;
  baseRadius: number;
  speed: number;
  phase: number;
  size: number;
  colorSlot: number;
}

function pseudoRand(seed: number): number {
  const x = Math.sin(seed * 12.9898 + 78.233) * 43758.5453;
  return x - Math.floor(x);
}

/**
 * Автоматически подбирает палитру энергетических разрядов по текущему треку/обложке:
 * - оранжевая обложка -> янтарные и золотистые разряды;
 * - синяя -> электрические синие и голубые;
 * - красная -> алые и рубиновые;
 * - фиолетовая -> пурпурные и сиреневые;
 * - тёмная обложка -> сдержанные холодные оттенки с небольшими световыми акцентами.
 */
function resolveTrackPalette(trackId?: string, genre?: string, artist?: string): TrackPalette {
  const key = `${trackId ?? ''} ${genre ?? ''} ${artist ?? ''}`.toLowerCase();

  // Оранжевая / янтарная палитра
  if (key.includes('ария') || key.includes('кино') || key.includes('amber') || key.includes('rock')) {
    return {
      c1: [255, 142, 28],
      c2: [242, 92, 18],
      c3: [158, 52, 12],
      core: [255, 226, 172],
      brightness: 0.94,
    };
  }
  // Красная / рубиновая палитра
  if (key.includes('король') || key.includes('сплин') || key.includes('metal') || key.includes('punk')) {
    return {
      c1: [244, 42, 86],
      c2: [188, 22, 68],
      c3: [116, 14, 46],
      core: [255, 198, 212],
      brightness: 0.92,
    };
  }
  // Синяя / электрическая голубая палитра
  if (key.includes('наутилус') || key.includes('electronic') || key.includes('dance') || key.includes('chill')) {
    return {
      c1: [24, 168, 255],
      c2: [18, 108, 224],
      c3: [16, 62, 148],
      core: [195, 238, 255],
      brightness: 0.94,
    };
  }
  // Тёмная обложка — сдержанные холодные оттенки с небольшими световыми акцентами
  if (key.includes('би-2') || key.includes('dark') || key.includes('ambient')) {
    return {
      c1: [82, 114, 158],
      c2: [58, 84, 124],
      c3: [38, 54, 86],
      core: [182, 206, 236],
      brightness: 0.64,
    };
  }
  // Фиолетовая / пурпурно-сиреневая палитра (по умолчанию)
  return {
    c1: [168, 74, 255],
    c2: [218, 48, 184],
    c3: [92, 36, 172],
    core: [238, 206, 255],
    brightness: 0.92,
  };
}

function buildBranches(): BranchSpec[] {
  const anglesDeg = [-152, -124, -62, -26, 14, 44, 138, 168];
  const reaches = [0.56, 0.52, 0.5, 0.58, 0.54, 0.48, 0.48, 0.55];

  return anglesDeg.map((deg, idx) => {
    const baseAngle = (deg * Math.PI) / 180;
    const reach = reaches[idx];
    const dirX = Math.cos(baseAngle);
    const dirY = Math.sin(baseAngle);
    const perpX = -dirY;
    const perpY = dirX;

    const trunkCount = 13;
    const trunkX: number[] = [];
    const trunkY: number[] = [];
    let lateral = 0;

    for (let i = 0; i < trunkCount; i++) {
      const f = i / (trunkCount - 1);
      if (i > 0 && i < trunkCount - 1) {
        const jitter = (pseudoRand(idx * 101 + i * 17) - 0.5) * 0.11;
        lateral = Math.max(-0.14, Math.min(0.14, lateral * 0.68 + jitter));
      } else if (i === 0) {
        lateral = 0;
      }
      const dist = f * reach;
      trunkX.push(dirX * dist + perpX * lateral);
      trunkY.push(dirY * dist + perpY * lateral);
    }

    const fork1Start = 4 + (idx % 2);
    const f1Angle = baseAngle + (idx % 2 === 0 ? 0.46 : -0.44);
    const f1DirX = Math.cos(f1Angle);
    const f1DirY = Math.sin(f1Angle);
    const f1PerpX = -f1DirY;
    const f1PerpY = f1DirX;
    const fork1X: number[] = [];
    const fork1Y: number[] = [];
    let f1Lat = 0;
    for (let i = 0; i < 7; i++) {
      const f = i / 6;
      if (i > 0) f1Lat += (pseudoRand(idx * 211 + i * 29) - 0.5) * 0.045;
      const d = f * (reach * 0.42);
      fork1X.push(trunkX[fork1Start] + f1DirX * d + f1PerpX * f1Lat);
      fork1Y.push(trunkY[fork1Start] + f1DirY * d + f1PerpY * f1Lat);
    }

    const fork2Start = 7 + (idx % 3);
    const f2Angle = baseAngle + (idx % 2 === 0 ? -0.52 : 0.5);
    const f2DirX = Math.cos(f2Angle);
    const f2DirY = Math.sin(f2Angle);
    const f2PerpX = -f2DirY;
    const f2PerpY = f2DirX;
    const fork2X: number[] = [];
    const fork2Y: number[] = [];
    let f2Lat = 0;
    for (let i = 0; i < 6; i++) {
      const f = i / 5;
      if (i > 0) f2Lat += (pseudoRand(idx * 307 + i * 41) - 0.5) * 0.038;
      const d = f * (reach * 0.32);
      fork2X.push(trunkX[fork2Start] + f2DirX * d + f2PerpX * f2Lat);
      fork2Y.push(trunkY[fork2Start] + f2DirY * d + f2PerpY * f2Lat);
    }

    return {
      baseAngle,
      reach,
      colorSlot: idx % 3,
      phaseOffset: idx * 1.15,
      trunkX,
      trunkY,
      fork1Start,
      fork1X,
      fork1Y,
      fork2Start,
      fork2X,
      fork2Y,
    };
  });
}

function buildSparks(): SparkSpec[] {
  return Array.from({ length: 26 }, (_, i) => ({
    angle: i * 2.399963,
    baseRadius: 0.08 + ((i * 37) % 100) / 100 * 0.46,
    speed: 0.025 + (i % 5) * 0.008,
    phase: i * 0.91,
    size: 1.3 + (i % 3) * 0.65,
    colorSlot: i % 3,
  }));
}

interface Props {
  trackId?: string;
  genre?: string;
  artist?: string;
  isPlaying: boolean;
}

export function CosmicLightningBackground({ trackId, genre, artist, isPlaying }: Props) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const targetPalette = useMemo(
    () => resolveTrackPalette(trackId, genre, artist),
    [trackId, genre, artist],
  );
  const branches = useMemo(() => buildBranches(), []);
  const sparks = useMemo(() => buildSparks(), []);

  const currentPaletteRef = useRef<TrackPalette>(targetPalette);
  const targetPaletteRef = useRef<TrackPalette>(targetPalette);
  targetPaletteRef.current = targetPalette;

  const isPlayingRef = useRef<boolean>(isPlaying);
  isPlayingRef.current = isPlaying;

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let rafId = 0;
    let timeSec = 0;
    let lastMs = performance.now();

    const lerp = (a: number, b: number, t: number) => a + (b - a) * t;
    const lerpRgb = (
      a: [number, number, number],
      b: [number, number, number],
      t: number,
    ): [number, number, number] => [lerp(a[0], b[0], t), lerp(a[1], b[1], t), lerp(a[2], b[2], t)];

    const rgba = (rgb: [number, number, number], alpha: number) =>
      `rgba(${Math.round(rgb[0])}, ${Math.round(rgb[1])}, ${Math.round(rgb[2])}, ${Math.max(0, Math.min(1, alpha))})`;

    const renderFrame = (nowMs: number) => {
      if (document.hidden) {
        lastMs = nowMs;
        rafId = requestAnimationFrame(renderFrame);
        return;
      }

      const dt = Math.min(0.05, (nowMs - lastMs) / 1000);
      lastMs = nowMs;

      // Плавная интерполяция палитры при смене трека без резких скачков
      const cur = currentPaletteRef.current;
      const tgt = targetPaletteRef.current;
      const k = Math.min(1, dt * 2.2);
      cur.c1 = lerpRgb(cur.c1, tgt.c1, k);
      cur.c2 = lerpRgb(cur.c2, tgt.c2, k);
      cur.c3 = lerpRgb(cur.c3, tgt.c3, k);
      cur.core = lerpRgb(cur.core, tgt.core, k);
      cur.brightness = lerp(cur.brightness, tgt.brightness, k);

      const flowSpeed = isPlayingRef.current ? 0.58 : 0.14;
      timeSec += dt * flowSpeed;
      const intensity = (isPlayingRef.current ? 1.0 : 0.58) * cur.brightness;

      const dpr = Math.min(2, window.devicePixelRatio || 1);
      const w = canvas.clientWidth;
      const h = canvas.clientHeight;
      if (w > 4 && h > 4) {
        if (canvas.width !== Math.floor(w * dpr) || canvas.height !== Math.floor(h * dpr)) {
          canvas.width = Math.floor(w * dpr);
          canvas.height = Math.floor(h * dpr);
        }
        ctx.save();
        ctx.scale(dpr, dpr);

        // 1. Тёмная космическая основа
        ctx.fillStyle = '#03040a';
        ctx.fillRect(0, 0, w, h);

        // Центр излучения — обложка текущего трека
        const originX = w * 0.5;
        const originY = h * 0.22;
        const scaleSpan = Math.min(w, h) * 1.12;

        // 2. Мягкие туманности и облака света вокруг обложки
        ctx.globalCompositeOperation = 'lighter';
        const clouds = [
          {
            x: originX + w * 0.14 * Math.cos(timeSec * 0.25),
            y: originY + h * 0.05 * Math.sin(timeSec * 0.22),
            r: w * 0.68,
            col1: cur.c1,
            col2: cur.c2,
            a: 0.36 * intensity,
          },
          {
            x: originX - w * 0.18 * Math.sin(timeSec * 0.2 + 1.1),
            y: originY + h * 0.11 * Math.cos(timeSec * 0.18 + 0.7),
            r: w * 0.62,
            col1: cur.c2,
            col2: cur.c3,
            a: 0.3 * intensity,
          },
          {
            x: originX,
            y: originY,
            r: w * 0.45,
            col1: cur.c1,
            col2: cur.c3,
            a: 0.28 * intensity,
          },
        ];

        for (const cl of clouds) {
          const g = ctx.createRadialGradient(cl.x, cl.y, 0, cl.x, cl.y, cl.r);
          g.addColorStop(0, rgba(cl.col1, cl.a));
          g.addColorStop(0.5, rgba(cl.col2, cl.a * 0.45));
          g.addColorStop(1, 'rgba(0,0,0,0)');
          ctx.fillStyle = g;
          ctx.beginPath();
          ctx.arc(cl.x, cl.y, cl.r, 0, Math.PI * 2);
          ctx.fill();
        }

        // 3. Разветвлённые световые молнии и энергетические прожилки
        ctx.lineCap = 'round';
        ctx.lineJoin = 'round';

        for (const br of branches) {
          const brCol = br.colorSlot === 0 ? cur.c1 : br.colorSlot === 1 ? cur.c2 : cur.c3;
          const slowBreath = 0.58 + 0.42 * Math.sin(timeSec * 0.62 + br.phaseOffset);
          const branchAlpha = Math.min(0.95, intensity * (0.44 + 0.42 * slowBreath));

          const dirX = Math.cos(br.baseAngle);
          const dirY = Math.sin(br.baseAngle);
          const perpX = -dirY;
          const perpY = dirX;

          const nTrunk = br.trunkX.length;
          const ptsX: number[] = [];
          const ptsY: number[] = [];

          for (let i = 0; i < nTrunk; i++) {
            const f = i / (nTrunk - 1);
            const sway = Math.sin(timeSec * 0.85 + br.phaseOffset + i * 0.65) * (0.014 * f);
            ptsX.push(originX + (br.trunkX[i] + perpX * sway) * scaleSpan);
            ptsY.push(originY + (br.trunkY[i] + perpY * sway) * scaleSpan);
          }

          const strokePolyline = (xs: number[], ys: number[], width: number, strokeStyle: string) => {
            ctx.beginPath();
            for (let i = 0; i < xs.length; i++) {
              if (i === 0) ctx.moveTo(xs[i], ys[i]);
              else ctx.lineTo(xs[i], ys[i]);
            }
            ctx.lineWidth = width;
            ctx.strokeStyle = strokeStyle;
            ctx.stroke();
          };

          // Ответвления
          const f1X: number[] = [];
          const f1Y: number[] = [];
          const anchor1Sway =
            Math.sin(timeSec * 0.85 + br.phaseOffset + br.fork1Start * 0.65) *
            (0.014 * (br.fork1Start / (nTrunk - 1)));
          for (let i = 0; i < br.fork1X.length; i++) {
            const f = i / (br.fork1X.length - 1);
            const forkSway = anchor1Sway + Math.cos(timeSec * 1.05 + br.phaseOffset + i * 0.8) * (0.01 * f);
            f1X.push(originX + (br.fork1X[i] + perpX * forkSway) * scaleSpan);
            f1Y.push(originY + (br.fork1Y[i] + perpY * forkSway) * scaleSpan);
          }

          const f2X: number[] = [];
          const f2Y: number[] = [];
          const anchor2Sway =
            Math.sin(timeSec * 0.85 + br.phaseOffset + br.fork2Start * 0.65) *
            (0.014 * (br.fork2Start / (nTrunk - 1)));
          for (let i = 0; i < br.fork2X.length; i++) {
            const f = i / (br.fork2X.length - 1);
            const forkSway = anchor2Sway + Math.sin(timeSec * 1.15 + br.phaseOffset + i * 0.9) * (0.009 * f);
            f2X.push(originX + (br.fork2X[i] + perpX * forkSway) * scaleSpan);
            f2Y.push(originY + (br.fork2Y[i] + perpY * forkSway) * scaleSpan);
          }

          // Широкое свечение вокруг линий
          strokePolyline(ptsX, ptsY, 8.5, rgba(brCol, branchAlpha * 0.2));
          strokePolyline(f1X, f1Y, 5.5, rgba(brCol, branchAlpha * 0.14));

          // Основная энергетическая ветвь
          strokePolyline(ptsX, ptsY, 2.1, rgba(brCol, branchAlpha * 0.54));
          strokePolyline(f1X, f1Y, 1.4, rgba(brCol, branchAlpha * 0.42));
          strokePolyline(f2X, f2Y, 1.0, rgba(brCol, branchAlpha * 0.34));

          // Яркая сердцевина
          strokePolyline(ptsX, ptsY, 0.85, rgba(cur.core, branchAlpha * 0.48));

          // Короткая бегущая вспышка вдоль ветви
          const pulseNorm = ((timeSec * 0.28 + br.phaseOffset * 0.35) % 1 + 1) % 1;
          const surgeIdx = Math.max(1, Math.min(nTrunk - 2, 1 + Math.floor(pulseNorm * (nTrunk - 3))));
          const surgeEnv = Math.sin(pulseNorm * Math.PI);
          const surgeAlpha = branchAlpha * surgeEnv * 0.82;
          if (surgeAlpha > 0.05) {
            strokePolyline(
              [ptsX[surgeIdx - 1], ptsX[surgeIdx], ptsX[surgeIdx + 1]],
              [ptsY[surgeIdx - 1], ptsY[surgeIdx], ptsY[surgeIdx + 1]],
              1.7,
              rgba(cur.core, surgeAlpha),
            );
            ctx.fillStyle = rgba(cur.core, surgeAlpha * 0.9);
            ctx.beginPath();
            ctx.arc(ptsX[surgeIdx], ptsY[surgeIdx], 1.8, 0, Math.PI * 2);
            ctx.fill();
          }
        }

        // 4. Небольшие светящиеся частицы
        for (const sp of sparks) {
          const radialCycle = ((sp.baseRadius + timeSec * sp.speed) % 0.56) + 0.06;
          const angle = sp.angle + Math.sin(timeSec * 0.32 + sp.phase) * 0.14;
          const px = originX + Math.cos(angle) * (scaleSpan * radialCycle);
          const py = originY + Math.sin(angle) * (scaleSpan * radialCycle * 0.88);
          if (py > h * 0.72) continue;

          const distFade = Math.sin(((radialCycle - 0.06) / 0.56) * Math.PI);
          const twinkle = 0.5 + 0.5 * Math.sin(timeSec * 1.45 + sp.phase);
          const pAlpha = intensity * distFade * twinkle * 0.72;
          if (pAlpha <= 0.04) continue;

          const spCol = sp.colorSlot === 0 ? cur.c1 : sp.colorSlot === 1 ? cur.c2 : cur.c3;
          ctx.fillStyle = rgba(spCol, pAlpha * 0.45);
          ctx.beginPath();
          ctx.arc(px, py, sp.size * 2.4, 0, Math.PI * 2);
          ctx.fill();

          ctx.fillStyle = rgba(cur.core, pAlpha);
          ctx.beginPath();
          ctx.arc(px, py, sp.size * 0.75, 0, Math.PI * 2);
          ctx.fill();
        }

        // 5. Постоянный вертикальный градиент глубокого затемнения нижней части экрана
        ctx.globalCompositeOperation = 'source-over';
        const darkGrad = ctx.createLinearGradient(0, 0, 0, h);
        darkGrad.addColorStop(0.0, 'rgba(2, 3, 8, 0.06)');
        darkGrad.addColorStop(0.38, 'rgba(2, 3, 8, 0.14)');
        darkGrad.addColorStop(0.56, 'rgba(2, 3, 8, 0.52)');
        darkGrad.addColorStop(0.7, 'rgba(2, 3, 8, 0.84)');
        darkGrad.addColorStop(0.86, 'rgba(1, 2, 5, 0.96)');
        darkGrad.addColorStop(1.0, 'rgba(0, 0, 0, 0.99)');
        ctx.fillStyle = darkGrad;
        ctx.fillRect(0, 0, w, h);

        ctx.restore();
      }

      rafId = requestAnimationFrame(renderFrame);
    };

    rafId = requestAnimationFrame(renderFrame);
    return () => cancelAnimationFrame(rafId);
  }, [branches, sparks]);

  return (
    <canvas
      ref={canvasRef}
      className="pointer-events-none absolute inset-0 z-0 h-full w-full rounded-[28px]"
    />
  );
}
