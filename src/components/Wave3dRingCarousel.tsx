import React, { useCallback, useRef, useState } from 'react';

export interface Wave3dWebPreset {
  id: string;
  title: string;
  command: string;
  neonColor: string;
  deepColor: string;
  icon: 'star' | 'guitar' | 'note' | 'leaf' | 'wind' | 'bolt' | 'heart' | 'vinyl' | 'flame' | 'mic' | 'spark';
}

export const WAVE_3D_WEB_PRESETS: Wave3dWebPreset[] = [
  {
    id: 'pop_main',
    title: 'Это поп!',
    command: 'включи поп',
    neonColor: '#ff249b',
    deepColor: '#700845',
    icon: 'star',
  },
  {
    id: 'ru_rock',
    title: 'Русский\nрок',
    command: 'включи русский рок',
    neonColor: '#ff7a12',
    deepColor: '#6e2903',
    icon: 'guitar',
  },
  {
    id: 'calm_easy',
    title: 'Лёгкая\nмузыка',
    command: 'включи спокойную музыку',
    neonColor: '#00f5b8',
    deepColor: '#045443',
    icon: 'leaf',
  },
  {
    id: 'ru_only',
    title: 'Только\nна русском',
    command: 'включи русскую волну',
    neonColor: '#ff2452',
    deepColor: '#6e061e',
    icon: 'mic',
  },
  {
    id: 'forgotten_all',
    title: 'Давно\nне слушал',
    command: 'включи мою волну',
    neonColor: '#00e5ff',
    deepColor: '#044e63',
    icon: 'vinyl',
  },
  {
    id: 'favorites_all',
    title: 'Любимое',
    command: 'включи мои лайки',
    neonColor: '#ff2e63',
    deepColor: '#6b0726',
    icon: 'heart',
  },
  {
    id: 'my_wave_default',
    title: 'Моя волна',
    command: 'включи мою волну',
    neonColor: '#c84bff',
    deepColor: '#470b6b',
    icon: 'spark',
  },
  {
    id: 'heavy_metal',
    title: 'Тяжёлый\nзвук',
    command: 'включи метал',
    neonColor: '#b92bff',
    deepColor: '#3e0661',
    icon: 'bolt',
  },
  {
    id: 'electronic_all',
    title: 'Электроника',
    command: 'включи электронику',
    neonColor: '#00dcff',
    deepColor: '#044663',
    icon: 'bolt',
  },
  {
    id: 'ru_rap',
    title: 'Русский\nрэп',
    command: 'включи русский рэп',
    neonColor: '#e03bff',
    deepColor: '#560a66',
    icon: 'mic',
  },
  {
    id: 'ru_pop_joy',
    title: 'Русский\nпоп',
    command: 'включи поп',
    neonColor: '#ff3366',
    deepColor: '#660a24',
    icon: 'star',
  },
  {
    id: 'energetic_ru_rock',
    title: 'Бодрый\nрусский рок',
    command: 'включи русский рок',
    neonColor: '#ff6d00',
    deepColor: '#632603',
    icon: 'flame',
  },
  {
    id: 'new_discoveries',
    title: 'Новые\nоткрытия',
    command: 'включи мою волну',
    neonColor: '#8c52ff',
    deepColor: '#2b106b',
    icon: 'spark',
  },
  {
    id: 'indie_alt',
    title: 'Инди и\nальтернатива',
    command: 'включи инди',
    neonColor: '#00e699',
    deepColor: '#044f36',
    icon: 'note',
  },
  {
    id: 'jazz_blues',
    title: 'Джаз и\nблюз',
    command: 'включи джаз',
    neonColor: '#ffae00',
    deepColor: '#613803',
    icon: 'note',
  },
  {
    id: 'foreign_hits',
    title: 'Зарубежные\nхиты',
    command: 'включи зарубежную волну',
    neonColor: '#6e72ff',
    deepColor: '#1f2166',
    icon: 'star',
  },
  {
    id: 'dance_drive',
    title: 'Танцевальный\nдрайв',
    command: 'включи электронику',
    neonColor: '#00e1ff',
    deepColor: '#044657',
    icon: 'flame',
  },
  {
    id: 'fav_ru_rock',
    title: 'Любимый\nрусский рок',
    command: 'включи русский рок',
    neonColor: '#ff7714',
    deepColor: '#632803',
    icon: 'heart',
  },
  {
    id: 'faster_wind',
    title: 'Быстрее\nветра',
    command: 'включи бодрую музыку',
    neonColor: '#1cb0ff',
    deepColor: '#063c6e',
    icon: 'wind',
  },
  {
    id: 'energetic_music',
    title: 'Энергичная\nмузыка',
    command: 'включи энергичную музыку',
    neonColor: '#9b5cff',
    deepColor: '#31146b',
    icon: 'note',
  },
];

function render3dSvgIcon(icon: Wave3dWebPreset['icon'], color: string) {
  switch (icon) {
    case 'star':
    case 'wind':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(255,255,255,0.72)]">
          <polygon
            points="18,3 22.4,12.6 33,14 25.1,21.4 27.1,32 18,26.8 8.9,32 10.9,21.4 3,14 13.6,12.6"
            fill={color}
            stroke="rgba(255,255,255,0.92)"
            strokeWidth="1.6"
            strokeLinejoin="round"
          />
        </svg>
      );
    case 'guitar':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(255,150,50,0.72)]">
          <g transform="rotate(-38 18 18)">
            <line x1="18" y1="3" x2="18" y2="17" stroke="rgba(255,255,255,0.92)" strokeWidth="3" strokeLinecap="round" />
            <circle cx="18" cy="3" r="2.4" fill="#fff" />
            <path
              d="M18 14 C23 14 22 19 20.5 20.5 C25 22 24.5 31 18 31 C11.5 31 11 22 15.5 20.5 C14 19 13 14 18 14 Z"
              fill={color}
              stroke="rgba(255,255,255,0.92)"
              strokeWidth="1.5"
            />
            <circle cx="18" cy="23.5" r="2.4" fill="#1a0d04" />
          </g>
        </svg>
      );
    case 'note':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(167,139,250,0.75)]">
          <path
            d="M12 25 V9 L26 6 V22"
            fill="none"
            stroke={color}
            strokeWidth="3.4"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
          <circle cx="9.5" cy="25.5" r="4.2" fill={color} stroke="rgba(255,255,255,0.9)" strokeWidth="1.1" />
          <circle cx="23.5" cy="22.5" r="4.2" fill={color} stroke="rgba(255,255,255,0.9)" strokeWidth="1.1" />
        </svg>
      );
    case 'leaf':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(20,224,176,0.75)]">
          <path
            d="M8 28 C7 14 16 6 29 6 C29 19 21 28 8 28 Z"
            fill={color}
            stroke="rgba(255,255,255,0.92)"
            strokeWidth="1.5"
          />
          <line x1="9" y1="27" x2="24" y2="12" stroke="#062e26" strokeWidth="1.9" strokeLinecap="round" />
        </svg>
      );
    case 'heart':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(255,51,102,0.75)]">
          <path
            d="M18 30 C6 21 5 10 12 8 C15.5 7 18 10 18 12 C18 10 20.5 7 24 8 C31 10 30 21 18 30 Z"
            fill={color}
            stroke="rgba(255,255,255,0.92)"
            strokeWidth="1.5"
          />
        </svg>
      );
    case 'bolt':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(0,212,255,0.75)]">
          <polygon
            points="20,3 8,19 17,19 14,33 28,16 19,16"
            fill={color}
            stroke="rgba(255,255,255,0.92)"
            strokeWidth="1.5"
            strokeLinejoin="round"
          />
        </svg>
      );
    case 'vinyl':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(0,229,255,0.75)]">
          <circle cx="18" cy="18" r="12.5" fill={color} stroke="rgba(255,255,255,0.92)" strokeWidth="1.6" />
          <circle cx="18" cy="18" r="4.4" fill="#0b0e1a" />
          <circle cx="18" cy="18" r="1.5" fill="#fff" />
        </svg>
      );
    case 'flame':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(255,109,0,0.75)]">
          <path
            d="M18 4 C26 12 28 24 18 31 C8 24 10 12 18 4 Z"
            fill={color}
            stroke="rgba(255,255,255,0.92)"
            strokeWidth="1.5"
          />
        </svg>
      );
    case 'mic':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(255,46,85,0.75)]">
          <path
            d="M11 30 V6 H20 C27 6 27 18 20 18 H15 V30 Z"
            fill={color}
            stroke="rgba(255,255,255,0.92)"
            strokeWidth="1.5"
          />
        </svg>
      );
    case 'spark':
      return (
        <svg viewBox="0 0 36 36" className="h-11 w-11 drop-shadow-[0_0_10px_rgba(200,75,255,0.75)]">
          <path
            d="M18 3 Q20.5 15.5 33 18 Q20.5 20.5 18 33 Q15.5 20.5 3 18 Q15.5 15.5 18 3 Z"
            fill={color}
            stroke="rgba(255,255,255,0.92)"
            strokeWidth="1.5"
            strokeLinejoin="round"
          />
        </svg>
      );
  }
}

interface Props {
  onSelectCommand: (cmd: string) => void;
}

export function Wave3dRingCarousel({ onSelectCommand }: Props) {
  const presets = WAVE_3D_WEB_PRESETS;
  const total = presets.length;
  const ringSlotsCount = 14;
  const halfRingSlots = ringSlotsCount / 2;

  const [wheelPos, setWheelPos] = useState<number>(0);
  const wheelPosRef = useRef<number>(0);
  const dragStartRef = useRef<{
    x: number;
    startPos: number;
    samples: Array<{ x: number; t: number }>;
  } | null>(null);
  const movedRef = useRef<boolean>(false);
  const rafRef = useRef<number | null>(null);

  const stopInertia = useCallback(() => {
    if (rafRef.current !== null) {
      cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    }
  }, []);

  const updateWheelPos = useCallback((next: number) => {
    wheelPosRef.current = next;
    setWheelPos(next);
  }, []);

  const animateToSlot = useCallback(
    (targetSlot: number, triggerCommand: boolean) => {
      stopInertia();
      const rounded = Math.round(targetSlot);
      if (triggerCommand) {
        const idx = ((rounded % total) + total) % total;
        onSelectCommand(presets[idx].command);
      }
      const start = wheelPosRef.current;
      const diff = rounded - start;
      if (Math.abs(diff) < 0.005) {
        updateWheelPos(rounded);
        return;
      }
      const startTime = performance.now();
      const duration = 260;
      const tick = (now: number) => {
        const t = Math.min(1, (now - startTime) / duration);
        const ease = 1 - Math.pow(1 - t, 3);
        updateWheelPos(start + diff * ease);
        if (t < 1) {
          rafRef.current = requestAnimationFrame(tick);
        } else {
          rafRef.current = null;
          updateWheelPos(rounded);
        }
      };
      rafRef.current = requestAnimationFrame(tick);
    },
    [stopInertia, updateWheelPos, total, presets, onSelectCommand],
  );

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    stopInertia();
    const now = performance.now();
    dragStartRef.current = {
      x: e.clientX,
      startPos: wheelPosRef.current,
      samples: [{ x: e.clientX, t: now }],
    };
    movedRef.current = false;
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!dragStartRef.current) return;
    const now = performance.now();
    const dx = e.clientX - dragStartRef.current.x;
    if (Math.abs(dx) > 6) {
      if (!movedRef.current) {
        movedRef.current = true;
        try {
          e.currentTarget.setPointerCapture(e.pointerId);
        } catch {
          // ignore if pointer capture is unavailable
        }
      }
    }
    const samples = dragStartRef.current.samples;
    samples.push({ x: e.clientX, t: now });
    while (samples.length > 2 && now - samples[0].t > 105) {
      samples.shift();
    }
    if (movedRef.current) {
      updateWheelPos(dragStartRef.current.startPos - dx / 54);
    }
  };

  const handlePointerUp = () => {
    if (!dragStartRef.current) return;
    const now = performance.now();
    const samples = dragStartRef.current.samples.filter((s) => now - s.t <= 105);
    dragStartRef.current = null;
    if (!movedRef.current) return;

    let rawSlotVel = 0;
    if (samples.length >= 2) {
      const first = samples[0];
      const last = samples[samples.length - 1];
      const dtSec = Math.max(0.016, (last.t - first.t) / 1000);
      rawSlotVel = -((last.x - first.x) / 54) / dtSec;
    }

    const absRaw = Math.abs(rawSlotVel);
    const boostedAbs =
      absRaw <= 3.2
        ? absRaw
        : 3.2 + (absRaw - 3.2) * 1.85 + Math.pow((absRaw - 3.2) * 0.14, 1.35);
    const vel = Math.max(-56, Math.min(56, rawSlotVel >= 0 ? boostedAbs : -boostedAbs));

    // Свободное инерционное вращение БЕЗ автозапуска музыки при остановке
    stopInertia();
    let currentVel = vel;
    let lastTime = performance.now();
    const friction = 0.978;

    const inertiaTick = (tickNow: number) => {
      const dt = Math.min(0.05, (tickNow - lastTime) / 1000);
      lastTime = tickNow;
      currentVel *= Math.pow(friction, dt * 60);
      const nextPos = wheelPosRef.current + currentVel * dt;
      updateWheelPos(nextPos);

      if (Math.abs(currentVel) > 0.22) {
        rafRef.current = requestAnimationFrame(inertiaTick);
      } else {
        rafRef.current = null;
        animateToSlot(Math.round(nextPos), false);
      }
    };

    if (Math.abs(currentVel) > 0.65) {
      rafRef.current = requestAnimationFrame(inertiaTick);
    } else {
      animateToSlot(Math.round(wheelPosRef.current), false);
    }
  };

  const baseSlot = Math.round(wheelPos);
  const activeIdx = ((baseSlot % total) + total) % total;
  const activePreset = presets[activeIdx];

  const leftPreset = presets[(activeIdx - 1 + total) % total];
  const rightPreset = presets[(activeIdx + 1) % total];

  const slots: Array<{
    key: number;
    preset: Wave3dWebPreset;
    slotOffset: number;
    thetaRad: number;
    sinT: number;
    cosT: number;
  }> = [];

  for (let k = -halfRingSlots; k <= halfRingSlots; k++) {
    const virtualSlot = baseSlot + k;
    const slotOffset = virtualSlot - wheelPos;
    if (slotOffset > -halfRingSlots + 0.02 && slotOffset <= halfRingSlots) {
      const thetaRad = (slotOffset / ringSlotsCount) * (2 * Math.PI);
      const idx = ((virtualSlot % total) + total) % total;
      slots.push({
        key: virtualSlot,
        preset: presets[idx],
        slotOffset,
        thetaRad,
        sinT: Math.sin(thetaRad),
        cosT: Math.cos(thetaRad),
      });
    }
  }

  slots.sort((a, b) => a.cosT - b.cosT);

  const cosmicSparks = [
    { x: 12, y: 22, size: 2.6, color: leftPreset.neonColor, opacity: 0.48 },
    { x: 26, y: 76, size: 2.2, color: activePreset.neonColor, opacity: 0.42 },
    { x: 48, y: 14, size: 3.2, color: activePreset.neonColor, opacity: 0.52 },
    { x: 66, y: 84, size: 2.4, color: rightPreset.neonColor, opacity: 0.45 },
    { x: 86, y: 24, size: 2.8, color: rightPreset.neonColor, opacity: 0.5 },
    { x: 18, y: 48, size: 2.0, color: '#ffffff', opacity: 0.38 },
    { x: 80, y: 52, size: 2.2, color: '#ffffff', opacity: 0.38 },
    { x: 52, y: 88, size: 2.6, color: activePreset.neonColor, opacity: 0.44 },
  ];

  return (
    <div
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={handlePointerUp}
      onPointerCancel={handlePointerUp}
      className="relative my-1.5 h-60 sm:h-64 w-full select-none overflow-visible touch-pan-y cursor-grab active:cursor-grabbing"
      style={{ perspective: '1000px' }}
    >
      {/* Мягкая космическая туманность в глубине сцены */}
      <div
        className="pointer-events-none absolute left-1/2 top-1/2 h-44 w-80 -translate-x-1/2 -translate-y-1/2 rounded-full blur-3xl transition-colors duration-300"
        style={{
          background: `radial-gradient(circle, ${activePreset.neonColor}4a 0%, ${leftPreset.neonColor}22 52%, transparent 82%)`,
        }}
      />

      {/* Свободно парящие световые микрочастицы в 3D-пространстве */}
      {cosmicSparks.map((spark, idx) => (
        <span
          key={idx}
          className="pointer-events-none absolute rounded-full"
          style={{
            left: `${spark.x}%`,
            top: `${spark.y}%`,
            width: `${spark.size}px`,
            height: `${spark.size}px`,
            backgroundColor: '#ffffff',
            opacity: spark.opacity,
            boxShadow: `0 0 9px 2px ${spark.color}`,
          }}
        />
      ))}

      {/* Единое объёмное 3D-колесо из 14 одновременно видимых крупных карточек с перспективной глубиной */}
      {slots.map((slot) => {
        const isCenter = Math.abs(slot.slotOffset) < 0.36;
        const depthNorm = Math.max(0, Math.min(1, (slot.cosT + 1) * 0.5));
        const cameraDist = 2.65;
        const perspScale = (cameraDist - 1) / (cameraDist - slot.cosT);
        const centerFocusFactor = Math.max(0, Math.min(1, 1 - Math.abs(slot.slotOffset) / 0.85));
        const focusBoost = 1 + 0.08 * centerFocusFactor;
        const uniformScale = perspScale * focusBoost;

        const radiusX = 186;
        const orbitCenterY = -8;
        const orbitRadiusY = 48;
        const projXFactor = 0.79 + 0.21 * perspScale;
        const projYFactor = 0.85 + 0.15 * perspScale;
        const xPx = slot.sinT * radiusX * projXFactor;
        const yPx = orbitCenterY + slot.cosT * orbitRadiusY * projYFactor;
        const rotY = -slot.sinT * 52;
        const rotX = slot.cosT * 6;
        const opacity = 0.50 + depthNorm * 0.50;

        return (
          <button
            key={slot.key}
            type="button"
            onClick={() => {
              if (!movedRef.current) {
                animateToSlot(wheelPosRef.current + slot.slotOffset, true);
              }
            }}
            className="absolute left-1/2 top-1/2 flex h-[102px] w-[98px] -ml-[49px] -mt-[51px] flex-col items-center justify-between overflow-hidden rounded-[22px] px-2 py-2 text-center transition-shadow cursor-pointer"
            style={{
              transform: `translate3d(${xPx}px, ${yPx}px, 0px) rotateY(${rotY}deg) rotateX(${rotX}deg) scale(${uniformScale})`,
              opacity,
              backgroundColor: '#05060e',
              backgroundImage: `
                linear-gradient(135deg, rgba(255,255,255,0.24) 0%, rgba(255,255,255,0.05) 38%, transparent 55%),
                radial-gradient(circle at 50% 28%, ${slot.preset.neonColor}${isCenter ? 'f0' : 'be'} 0%, ${slot.preset.deepColor}f5 62%, #05060e 100%)
              `,
              border: `${isCenter ? '2.5px' : '1.7px'} solid ${isCenter ? '#ffffff' : slot.preset.neonColor}`,
              boxShadow: isCenter
                ? `0 0 28px ${slot.preset.neonColor}eb, inset 0 0 16px ${slot.preset.neonColor}88`
                : `0 0 14px ${slot.preset.neonColor}7a, inset 0 1px 1px rgba(255,255,255,0.32)`,
              zIndex: Math.round((slot.cosT + 2) * 100),
            }}
          >
            <div className="mt-0.5 flex items-center justify-center">
              {render3dSvgIcon(slot.preset.icon, slot.preset.neonColor)}
            </div>
            <span
              className="whitespace-pre-line text-[12.5px] font-extrabold leading-[1.12] text-white"
              style={{ textShadow: '0 1.8px 6px rgba(0,0,0,0.95)' }}
            >
              {slot.preset.title}
            </span>
            {isCenter ? (
              <span className="h-2 w-2 rounded-full bg-white shadow-[0_0_8px_#fff]" />
            ) : (
              <span className="h-1 w-1" />
            )}
          </button>
        );
      })}
    </div>
  );
}
