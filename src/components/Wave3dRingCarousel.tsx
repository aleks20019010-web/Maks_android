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
  const dragStartRef = useRef<{ x: number; startPos: number } | null>(null);
  const movedRef = useRef<boolean>(false);

  const snapToSlot = useCallback(
    (targetSlot: number, triggerCommand = true) => {
      const rounded = Math.round(targetSlot);
      setWheelPos(rounded);
      if (triggerCommand) {
        const idx = ((rounded % total) + total) % total;
        onSelectCommand(presets[idx].command);
      }
    },
    [total, presets, onSelectCommand],
  );

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    e.currentTarget.setPointerCapture(e.pointerId);
    dragStartRef.current = { x: e.clientX, startPos: wheelPos };
    movedRef.current = false;
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!dragStartRef.current) return;
    const dx = e.clientX - dragStartRef.current.x;
    if (Math.abs(dx) > 5) movedRef.current = true;
    setWheelPos(dragStartRef.current.startPos - dx / 68);
  };

  const handlePointerUp = () => {
    if (!dragStartRef.current) return;
    dragStartRef.current = null;
    if (movedRef.current) {
      snapToSlot(wheelPos, true);
    }
  };

  const baseSlot = Math.round(wheelPos);
  const activeIdx = ((baseSlot % total) + total) % total;
  const activePreset = presets[activeIdx];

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

  return (
    <div
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={handlePointerUp}
      onPointerCancel={handlePointerUp}
      className="relative my-3 h-44 w-full select-none overflow-visible touch-pan-y cursor-grab active:cursor-grabbing"
      style={{ perspective: '860px' }}
    >
      {/* Фоновое свечение под центральной карточкой */}
      <div
        className="pointer-events-none absolute left-1/2 top-1/2 h-32 w-64 -translate-x-1/2 -translate-y-1/2 rounded-full blur-2xl transition-colors duration-300"
        style={{ background: `${activePreset.neonColor}44` }}
      />

      {/* Неоновые 3D-рельсы кольца (верхняя и нижняя лазерные дуги) */}
      <svg
        viewBox="0 0 420 176"
        className="pointer-events-none absolute inset-0 h-full w-full overflow-visible"
      >
        <defs>
          <linearGradient id="neonRailGrad" x1="0%" y1="0%" x2="100%" y2="0%">
            <stop offset="0%" stopColor="#1ea7ff" stopOpacity="0.65" />
            <stop offset="25%" stopColor="#8b5cf6" stopOpacity="0.88" />
            <stop offset="50%" stopColor={activePreset.neonColor} stopOpacity="1" />
            <stop offset="75%" stopColor="#ff7a18" stopOpacity="0.88" />
            <stop offset="100%" stopColor="#14e0b0" stopOpacity="0.65" />
          </linearGradient>
        </defs>
        {/* Верхняя дуга */}
        <path
          d="M 24 44 A 188 26 0 0 0 396 44"
          fill="none"
          stroke="url(#neonRailGrad)"
          strokeWidth="2"
          strokeOpacity="0.72"
        />
        {/* Нижняя главная неоновая рельса с bloom */}
        <path
          d="M 12 114 A 198 34 0 0 0 408 114"
          fill="none"
          stroke="url(#neonRailGrad)"
          strokeWidth="7"
          strokeOpacity="0.34"
        />
        <path
          d="M 12 114 A 198 34 0 0 0 408 114"
          fill="none"
          stroke="url(#neonRailGrad)"
          strokeWidth="2.2"
          strokeOpacity="0.98"
        />
        {/* Лазерные вспышки сверху и снизу центральной карточки */}
        <circle cx="210" cy="40" r="10" fill={activePreset.neonColor} fillOpacity="0.55" />
        <circle cx="210" cy="40" r="3" fill="#ffffff" />
        <circle cx="210" cy="147" r="13" fill={activePreset.neonColor} fillOpacity="0.65" />
        <circle cx="210" cy="147" r="3.5" fill="#ffffff" />
      </svg>

      {/* Карточки по кругу (задняя и передняя полусферы + зеркальное отражение) */}
      {slots.map((slot) => {
        const isBack = slot.cosT < -0.05;
        const isCenter = Math.abs(slot.slotOffset) < 0.36;
        const radiusX = 152;
        const xPx = slot.sinT * (isBack ? radiusX * 0.88 : radiusX);
        const yPx = isBack
          ? -14 + slot.cosT * 20
          : 8 - (1 - slot.cosT) * 9;
        const scale = isBack
          ? 0.48 + ((slot.cosT + 1) * 0.5) * 0.22
          : 0.68 + Math.max(0, slot.cosT) * 0.34;
        const scaleX = scale * (0.74 + 0.26 * Math.abs(slot.cosT));
        const rotY = -slot.sinT * 46;
        const opacity = isBack
          ? 0.16 + ((slot.cosT + 1) * 0.5) * 0.26
          : 0.58 + Math.max(0, slot.cosT) * 0.42;

        return (
          <React.Fragment key={slot.key}>
            {/* Зеркальное отражение передних карточек в полу */}
            {!isBack && (
              <div
                className="pointer-events-none absolute left-1/2 top-1/2 h-24 w-24 -ml-12 -mt-12 rounded-[20px]"
                style={{
                  transform: `translate3d(${xPx}px, ${yPx + 74}px, 0px) rotateY(${rotY}deg) scale(${scaleX}, ${-scale * 0.55})`,
                  opacity: opacity * 0.22,
                  background: `linear-gradient(180deg, transparent 25%, ${slot.preset.deepColor}88 70%, ${slot.preset.neonColor}aa 100%)`,
                  border: `1px solid ${slot.preset.neonColor}55`,
                  zIndex: Math.round((slot.cosT + 1) * 40),
                }}
              />
            )}

            {/* Сама 3D-карточка */}
            <button
              type="button"
              onClick={() => {
                if (!movedRef.current && !isBack) {
                  snapToSlot(wheelPos + slot.slotOffset, true);
                }
              }}
              className="absolute left-1/2 top-1/2 flex h-24 w-24 -ml-12 -mt-12 flex-col items-center justify-between rounded-[20px] p-2 text-center transition-shadow"
              style={{
                transform: `translate3d(${xPx}px, ${yPx}px, 0px) rotateY(${rotY}deg) scale(${scaleX}, ${scale})`,
                opacity,
                filter: isBack ? 'blur(1.6px)' : 'none',
                background: `radial-gradient(circle at 50% 28%, ${slot.preset.neonColor}${isCenter ? 'b8' : '66'} 0%, ${slot.preset.deepColor}e8 58%, rgba(10,11,20,0.95) 100%)`,
                border: `${isCenter ? '2px' : '1.4px'} solid ${isCenter ? '#ffffff' : slot.preset.neonColor}`,
                boxShadow: isCenter
                  ? `0 0 22px ${slot.preset.neonColor}cc, inset 0 0 14px ${slot.preset.neonColor}66`
                  : `0 0 10px ${slot.preset.neonColor}55`,
                zIndex: Math.round((slot.cosT + 2) * 100),
              }}
            >
              <div className="mt-1 flex items-center justify-center">
                {render3dSvgIcon(slot.preset.icon, slot.preset.neonColor)}
              </div>
              <span className="whitespace-pre-line text-[11px] font-bold leading-[1.15] text-white drop-shadow">
                {slot.preset.title}
              </span>
              {isCenter ? (
                <span className="mb-0.5 h-1.5 w-1.5 rounded-full bg-white shadow-[0_0_6px_#fff]" />
              ) : (
                <span className="h-1 w-1" />
              )}
            </button>
          </React.Fragment>
        );
      })}
    </div>
  );
}
