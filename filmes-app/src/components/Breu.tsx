import { useId } from 'react'

/** Breu, a coruja do StreamHub. A mantinha usa a cor de destaque do app. */
export function Breu({ mood = 'oi', className }: { mood?: 'oi' | 'feliz' | 'foco'; className?: string }) {
  const id = useId()
  const O = '#0a1a22', b = '#2b2f63', b2 = '#1d2049', b3 = '#474d92', cr = '#fff1d6', or = '#ff8a3c'
  const c = 'rgb(var(--accent))', d = `color-mix(in srgb, ${c} 70%, #06222b)`, l = `color-mix(in srgb, ${c} 55%, #fff)`
  const S = { stroke: O, strokeWidth: 15, strokeLinejoin: 'round', strokeLinecap: 'round' } as const
  const head = 'M400 118C450 118 486 128 520 146C560 128 604 92 640 62C654 122 652 186 640 226C668 290 662 372 620 424C566 486 234 486 180 424C138 372 132 290 160 226C148 186 146 122 160 62C196 92 240 128 280 146C314 128 350 118 400 118Z'
  const eye = (x: number) => <g key={x}>
    <circle cx={x} cy="300" r="82" fill="#ffc24a" {...S} />
    {mood === 'oi' && <><circle cx={x} cy="300" r="55" fill={O} /><circle cx={x + 20} cy="276" r="19" fill="#fff" /><circle cx={x - 19} cy="324" r="9" fill="#fff" /></>}
    {mood === 'feliz' && <path d={`M${x - 44} 316Q${x} 246 ${x + 44} 316`} fill="none" {...S} strokeWidth="19" />}
    {mood === 'foco' && <><path d={`M${x - 82} 300A82 82 0 0 1 ${x + 82} 300Z`} fill={b3} {...S} /><circle cx={x} cy="326" r="34" fill={O} /><circle cx={x + 12} cy="318" r="9" fill="#fff" /></>}
  </g>
  const dots = [[214, 560], [188, 628], [246, 630], [210, 694], [266, 556], [158, 700], [586, 560], [612, 628], [554, 630], [590, 694], [534, 556], [642, 700]]
  const corn = [[196, 560, 27], [244, 548, 30], [292, 560, 27], [220, 530, 25], [268, 528, 25]]
  return <svg viewBox="0 0 800 800" className={className} aria-hidden="true">
    <path d="M604 520C660 500 712 440 726 372C742 356 760 376 754 398C778 392 786 416 768 432C786 440 782 464 760 468C736 540 680 596 616 606Z" fill={b} {...S} />
    {[338, 462].map((x) => <path key={x} d={`M${x - 46} 762Q${x - 52} 726 ${x - 22} 730Q${x} 716 ${x + 22} 730Q${x + 52} 726 ${x + 46} 762Q${x + 32} 776 ${x + 16} 762Q${x} 778 ${x - 16} 762Q${x - 32} 776 ${x - 46} 762Z`} fill={or} {...S} />)}
    <path d="M400 380C560 380 610 480 604 570C598 676 500 708 400 708C300 708 202 676 196 570C190 480 240 380 400 380Z" fill={b} {...S} />
    <path d="M400 470C500 470 520 560 512 612C500 684 440 696 400 696C360 696 300 684 288 612C280 560 300 470 400 470Z" fill={cr} />
    {[520, 566, 612].map((y) => [352, 400, 448].map((x) => <path key={x + '-' + y} d={`M${x - 24} ${y}q24 34 48 0`} fill="none" stroke="#e0bd8a" strokeWidth="9" strokeLinecap="round" />))}
    <path d="M400 440C270 440 190 470 160 560C140 640 128 700 116 742Q168 716 204 746Q240 712 282 744C300 660 306 560 340 500L400 474L460 500C494 560 500 660 518 744Q560 712 596 746Q632 716 684 742C672 700 660 640 640 560C610 470 530 440 400 440Z" fill={c} {...S} />
    {dots.map(([x, y]) => <circle key={x + '-' + y} cx={x} cy={y} r="9" fill={l} />)}
    <path d="M400 440C300 440 232 456 190 500Q290 520 400 492Q510 520 610 500C568 456 500 440 400 440Z" fill={d} {...S} />
    {corn.map(([x, y, r]) => <circle key={x} cx={x} cy={y} r={r} fill="#fff3cf" stroke={O} strokeWidth="10" />)}
    <path d="M168 566H320L300 700H188Z" fill="#fff" />
    <path d="M168 566H200L210 700H188ZM228 566H260V700H232ZM288 566H320L300 700H278Z" fill="#f0484f" />
    <path d="M168 566H320L300 700H188Z" fill="none" {...S} />
    <path d="M150 640C170 612 214 612 226 642C232 668 196 684 168 676Z" fill={b} {...S} />
    <clipPath id={id}><path d={head} /></clipPath><path d={head} fill={b} />
    <g clipPath={`url(#${id})`}><path d="M160 62L190 160L240 140ZM640 62L610 160L560 140ZM400 118L352 214L400 262L448 214Z" fill={b3} /><path d="M130 420Q400 520 670 420V520H130Z" fill={b2} opacity=".6" /><circle cx="296" cy="316" r="136" fill={cr} /><circle cx="504" cy="316" r="136" fill={cr} /><path d="M400 118L352 214L400 262L448 214Z" fill={b3} /></g>
    <path d={head} fill="none" {...S} />{[302, 498].map(eye)}
    <path d="M362 356Q400 340 438 356L408 420Q400 432 392 420Z" fill={or} {...S} />
    {[204, 596].map((x) => <ellipse key={x} cx={x} cy="392" rx="28" ry="16" fill="#ff8f8a" opacity=".8" />)}
  </svg>
}
