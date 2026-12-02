import React, { useCallback, useRef, useState } from 'react';

export interface Wave3dWebPreset {
  id: string;
  title: string;
  command: string;
  neonColor: string;
  deepColor: string;
  icon: 'star' | 'guitar' | 'note' | 'leaf' | 'wind' | 'bolt' | 'heart' | 'vinyl' | 'flame' | 'mic';
}

export const WAVE_3D_WEB_PRESETS: Wave3dWebPreset[] = [
  {
    id: 'pop_main',
    title: 'Это поп!',
    command: 'включи поп',
    neonColor: '#ff2a95',
    deepColor: '#4b0930',
    icon: 'star',
  },
  {
    id: 'ru_rock',
    title: 'Русский\nрок',
    command: 'включи русский рок',
    neonColor: '#ff7a18',
    deepColor: '#4a1e05',
    icon: 'guitar',
  },
  {
    id: 'calm_easy',
    title: 'Лёгкая\nмузыка',
    command: 'включи спокойную музыку',
    neonColor: '#14e0b0',
    deepColor: '#063b32',
    icon: 'leaf',
  },
  {
    id: 'ru_only',
    title: 'Только\nна русском',
    command: 'включи русскую волну',
    neonColor: '#ff2e55',
    deepColor: '#4d0818',
    icon: 'mic',
  },
  {
    id: 'forgotten_all',
    title: 'Давно\nне слушал',
    command: 'включи мою волну',
    neonColor: '#00e5ff',
    deepColor: '#053947',
    icon: 'vinyl',
  },
  {
    id: 'favorites_all',
    title: 'Любимое',
    command: 'включи мои лайки',
    neonColor: '#ff3366',
    deepColor: '#4c081d',
    icon: 'heart',
  },
  {
    id: 'heavy_metal',
    title: 'Тяжёлый\nзвук',
    command: 'включи метал',
    neonColor: '#b324ff',
    deepColor: '#2d0745',
    icon: 'bolt',
  },
  {
    id: 'electronic_all',
    title: 'Электроника',
    command: 'включи электронику',
    neonColor: '#00d4ff',
    deepColor: '#053347',
    icon: 'bolt',
  },
  {
    id: 'ru_rap',
    title: 'Русский\nрэп',
    command: 'включи русский рэп',
    neonColor: '#d946ef',
    deepColor: '#3e0a47',
    icon: 'mic',
  },
  {
    id: 'energetic_ru_rock',
    title: 'Бодрый\nрусский рок',
    command: 'включи русский рок',
    neonColor: '#ff6d00',
    deepColor: '#471c03',
    icon: 'flame',
  },
  {
    id: 'faster_wind',
    title: 'Быстрее\nветра',
    command: 'включи бодрую музыку',
    neonColor: '#1ea7ff',
    deepColor: '#072b4f',
    icon: 'wind',
  },
  {
    id: 'energetic_music',
    title: 'Энергичная\nмузыка',
    command: 'включи энергичную музыку',
    neonColor: '#8b5cf6',
    deepColor: '#23114b',
    icon: 'note',
  },
];

function render3dSvgIcon(icon: Wave3dWebPreset['icon'], color: string) {
  switch (icon) {
    case 'star':
    case 'wind':
      return (
        <svg viewBox="0 0 36 36" className="h-7 w-7 drop-shadow-[0_0_8px_rgba(255,255,255,0.65)]">
          <polygon
            points="18,3 22.4,12.6 33,14 25.1,21.4 27.1,32 18,26.8 8.9,32 10.9,21.4 3,14 13.6,12.6"
            fill={color}
            stroke="rgba(255,255,255,0.9)"
            strokeWidth="1.5"
            strokeLinejoin="round"
          />
        </svg>
      );
    case 'guitar':
      return (
        <svg viewBox="0 0 36 36" className="h-7 w-7 drop-shadow-[0_0_8px_rgba(255,150,50,0.65)]">
          <g transform="rotate(-38 18 18)">
            <line x1="18" y1="3" x2="18" y2="17" stroke="rgba(255,255,255,0.9)" strokeWidth="2.8" strokeLinecap="round" />
            <circle cx="18" cy="3" r="2.2" fill="#fff" />
            <path
              d="M18 14 C23 14 22 19 20.5 20.5 C25 22 24.5 31 18 31 C11.5 31 11 22 15.5 20.5 C14 19 13 14 18 14 Z"
              fill={color}
              stroke="rgba(255,255,255,0.9)"
              strokeWidth="1.4"
            />
            <circle cx="18" cy="23.5" r="2.3" fill="#1a0d04" />
          </g>
        </svg>
      );
    case 'note':
      return (
        <svg viewBox="0 0 36 36" className="h-7 w-7 drop-shadow-[0_0_8px_rgba(167,139,250,0.7)]">
          <path
            d="M12 25 V9 L26 6 V22"
            fill="none"
            stroke={color}
            strokeWidth="3.2"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
          <circle cx="9.5" cy="25.5" r="4" fill={color} stroke="rgba(255,255,255,0.85)" strokeWidth="1" />
          <circle cx="23.5" cy="22.5" r="4" fill={color} stroke="rgba(255,255,255,0.85)" strokeWidth="1" />
        </svg>
      );
    case 'leaf':
      return (
        <svg viewBox="0 0 36 36" className="h-7 w-7 drop-shadow-[0_0_8px_rgba(20,224,176,0.7)]">
          <path
            d="M8 28 C7 14 16 6 29 6 C29 19 21 28 8 28 Z"
            fill={color}
            stroke="rgba(255,255,255,0.9)"
            strokeWidth="1.4"
          />
          <line x1="9" y1="27" x2="24" y2="12" stroke="#062e26" strokeWidth="1.8" strokeLinecap="round" />
        </svg>
      );
    case 'heart':
      return (
        <svg viewBox="0 0 36 36" className="h-7 w-7 drop-shadow-[0_0_8px_rgba(255,51,102,0.7)]">
          <path
            d="M18 30 C6 21 5 10 12 8 C15.5 7 18 10 18 12 C18 10 20.5 7 24 8 C31 10 30 21 18 30 Z"
            fill={color}
            stroke="rgba(255,255,255,0.9)"
            strokeWidth="1.4"
          />
        </svg>
      );
    case 'bolt':
      return (
        <svg viewBox="0 0 36 36" className="h-7 w-7 drop-shadow-[0_0_8px_rgba(0,212,255,0.7)]">
          <polygon
            points="20,3 8,19 17,19 14,33 28,16 19,16"
            fill={color}
            stroke="rgba(255,255,255,0.9)"
            strokeWidth="1.4"
            strokeLinejoin="round"
          />
        </svg>
      );
    case 'vinyl':
      return (
        <svg viewBox="0 0 36 36" className="h-7 w-7 drop-shadow-[0_0_8px_rgba(0,229,255,0.7)]">
          <circle cx="18" cy="18" r="12" fill={color} stroke="rgba(255,255,255,0.9)" strokeWidth="1.5" />
          <circle cx="18" cy="18" r="4.2" fill="#0b0e1a" />
          <circle cx="18" cy="18" r="1.4" fill="#fff" />
        </svg>
      );
    case 'flame':
      return (
        <svg viewBox="0 0 36 36" className="h-7 w-7 drop-shadow-[0_0_8px_rgba(255,109,0,0.7)]">
          <path
            d="M18 4 C26 12 28 24 18 31 C8 24 10 12 18 4 Z"
            fill={color}
            stroke="rgba(255,255,255,0.9)"
            strokeWidth="1.4"
          />
        </svg>
      );
    case 'mic':
      return (
        <svg viewBox="0 0 36 36" className="h-7 w-7 drop-shadow-[0_0_8px_rgba(255,46,85,0.7)]">
          <path
            d="M11 30 V6 H20 C27 6 27 18 20 18 H15 V30 Z"
            fill={color}
            stroke="rgba(255,255,255,0.9)"
            strokeWidth="1.4"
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
  const [wheelPos, setWheelPos] = useState<number>(0);
  const wheelPosRef = useRef<number>(0);
  const dragStartRef = useRef<{
    x: number;
    startPos: number;
    lastX: number;
    lastTime: number;
    velocity: number;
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
    dragStartRef.current = {
      x: e.clientX,
      startPos: wheelPosRef.current,
      lastX: e.clientX,
      lastTime: performance.now(),
      velocity: 0,
    };
    movedRef.current = false;
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!dragStartRef.current) return;
    const now = performance.now();
    const dx = e.clientX - dragStartRef.current.x;
    const stepDx = e.clientX - dragStartRef.current.lastX;
    const dt = Math.max(8, now - dragStartRef.current.lastTime);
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
    const instantVel = (-stepDx / 54) / (dt / 1000);
    dragStartRef.current.velocity = dragStartRef.current.velocity * 0.35 + instantVel * 0.65;
    dragStartRef.current.lastX = e.clientX;
    dragStartRef.current.lastTime = now;
    if (movedRef.current) {
      updateWheelPos(dragStartRef.current.startPos - dx / 54);
    }
  };

  const handlePointerUp = () => {
    if (!dragStartRef.current) return;
    const vel = Math.max(-36, Math.min(36, dragStartRef.current.velocity));
    dragStartRef.current = null;
    if (!movedRef.current) return;

    // Свободное инерционное вращение БЕЗ автозапуска музыки при остановке
    stopInertia();
    let currentVel = vel;
    let lastTime = performance.now();
    const friction = 0.94;

    const inertiaTick = (now: number) => {
      const dt = Math.min(0.05, (now - lastTime) / 1000);
      lastTime = now;
      currentVel *= Math.pow(friction, dt * 60);
      const nextPos = wheelPosRef.current + currentVel * dt;
      updateWheelPos(nextPos);

      if (Math.abs(currentVel) > 0.35) {
        rafRef.current = requestAnimationFrame(inertiaTick);
      } else {
        rafRef.current = null;
        // Мягкая доводка к центру ближайшей карточки без запуска волны
        animateToSlot(Math.round(nextPos), false);
      }
    };

    if (Math.abs(currentVel) > 0.5) {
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

  for (let k = -5; k <= 5; k++) {
    const virtualSlot = baseSlot + k;
    const slotOffset = virtualSlot - wheelPos;
    if (Math.abs(slotOffset) <= 5) {
      const thetaRad = (slotOffset / 10) * (2 * Math.PI);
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
    { x: 14, y: 26, size: 2.5, color: leftPreset.neonColor, opacity: 0.45 },
    { x: 28, y: 74, size: 2.0, color: activePreset.neonColor, opacity: 0.38 },
    { x: 46, y: 18, size: 3.0, color: activePreset.neonColor, opacity: 0.5 },
    { x: 64, y: 82, size: 2.2, color: rightPreset.neonColor, opacity: 0.42 },
    { x: 84, y: 28, size: 2.6, color: rightPreset.neonColor, opacity: 0.48 },
    { x: 20, y: 48, size: 1.8, color: '#ffffff', opacity: 0.35 },
    { x: 78, y: 52, size: 2.0, color: '#ffffff', opacity: 0.35 },
    { x: 52, y: 86, size: 2.4, color: activePreset.neonColor, opacity: 0.4 },
  ];

  return (
    <div
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={handlePointerUp}
      onPointerCancel={handlePointerUp}
      className="relative my-3 h-48 w-full select-none overflow-visible touch-pan-y cursor-grab active:cursor-grabbing"
      style={{ perspective: '950px' }}
    >
      {/* Мягкая космическая туманность в глубине сцены (без колец, дуг, линий и платформ) */}
      <div
        className="pointer-events-none absolute left-1/2 top-1/2 h-36 w-72 -translate-x-1/2 -translate-y-1/2 rounded-full blur-3xl transition-colors duration-300"
        style={{
          background: `radial-gradient(circle, ${activePreset.neonColor}44 0%, ${leftPreset.neonColor}1c 52%, transparent 80%)`,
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
            boxShadow: `0 0 8px 2px ${spark.color}`,
          }}
        />
      ))}

      {/* Единое объёмное 3D-колесо свободно парящих карточек с перспективой и свободным пространством между соседями */}
      {slots.map((slot) => {
        const isCenter = Math.abs(slot.slotOffset) < 0.36;
        const depthNorm = Math.max(0, Math.min(1, (slot.cosT + 1) * 0.5));
        const cameraDist = 3.8;
        const perspScale = (cameraDist - 1) / (cameraDist - slot.cosT);
        const centerFocusFactor = Math.max(0, Math.min(1, 1 - Math.abs(slot.slotOffset) / 0.85));
        const focusBoost = 1 + 0.08 * centerFocusFactor;
        const uniformScale = perspScale * focusBoost;

        const radiusX = 164;
        const orbitCenterY = -9;
        const orbitRadiusY = 36;
        const projXFactor = 0.76 + 0.24 * perspScale;
        const projYFactor = 0.84 + 0.16 * perspScale;
        const xPx = slot.sinT * radiusX * projXFactor;
        const yPx = orbitCenterY + slot.cosT * orbitRadiusY * projYFactor;
        const rotY = -slot.sinT * 50;
        const rotX = slot.cosT * 5.5;
        const opacity = 0.48 + depthNorm * 0.52;

        return (
          <button
            key={slot.key}
            type="button"
            onClick={() => {
              if (!movedRef.current) {
                animateToSlot(wheelPosRef.current + slot.slotOffset, true);
              }
            }}
            className="absolute left-1/2 top-1/2 flex h-[74px] w-[72px] -ml-[36px] -mt-[37px] flex-col items-center justify-between overflow-hidden rounded-[18px] px-1.5 py-1.5 text-center transition-shadow"
            style={{
              transform: `translate3d(${xPx}px, ${yPx}px, 0px) rotateY(${rotY}deg) rotateX(${rotX}deg) scale(${uniformScale})`,
              opacity,
              backgroundColor: '#05060e',
              backgroundImage: `
                linear-gradient(135deg, rgba(255,255,255,0.22) 0%, rgba(255,255,255,0.04) 38%, transparent 55%),
                radial-gradient(circle at 50% 26%, ${slot.preset.neonColor}${isCenter ? 'ee' : 'b8'} 0%, ${slot.preset.deepColor}f2 60%, #05060e 100%)
              `,
              border: `${isCenter ? '2.2px' : '1.5px'} solid ${isCenter ? '#ffffff' : slot.preset.neonColor}`,
              boxShadow: isCenter
                ? `0 0 24px ${slot.preset.neonColor}e6, inset 0 0 14px ${slot.preset.neonColor}80`
                : `0 0 12px ${slot.preset.neonColor}75, inset 0 1px 1px rgba(255,255,255,0.3)`,
              zIndex: Math.round((slot.cosT + 2) * 100),
            }}
          >
            <div className="mt-0.5 flex scale-90 items-center justify-center">
              {render3dSvgIcon(slot.preset.icon, slot.preset.neonColor)}
            </div>
            <span
              className="whitespace-pre-line text-[9.8px] font-extrabold leading-[1.1] text-white"
              style={{ textShadow: '0 1.5px 5px rgba(0,0,0,0.95)' }}
            >
              {slot.preset.title}
            </span>
            {isCenter ? (
              <span className="h-1.5 w-1.5 rounded-full bg-white shadow-[0_0_6px_#fff]" />
            ) : (
              <span className="h-1 w-1" />
            )}
          </button>
        );
      })}
    </div>
  );
}
