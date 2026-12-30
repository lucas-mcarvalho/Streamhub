import { isAndroid } from './native'
import type { Settings, ThemeMode } from './store'

/**
 * Temas e cores de destaque. Tudo vira variáveis CSS (cores em "R G B"), lidas pelo Tailwind: trocar o tema ou a cor
 * repinta o app na hora. O Android recebe as mesmas cores para a barra de status e o player.
 */

type RGB = [number, number, number]
type Palette = { base: RGB; surface: RGB; surface2: RGB; line: RGB; fg: RGB; muted: RGB; dark: boolean }

const PALETTES: Record<Exclude<ThemeMode, 'system'>, Palette> = {
  dark: { base: [16, 16, 19], surface: [28, 28, 33], surface2: [40, 40, 47], line: [58, 58, 68], fg: [244, 244, 246], muted: [160, 160, 172], dark: true },
  amoled: { base: [0, 0, 0], surface: [14, 14, 16], surface2: [26, 26, 30], line: [44, 44, 50], fg: [244, 244, 246], muted: [150, 150, 160], dark: true },
  light: { base: [246, 246, 249], surface: [255, 255, 255], surface2: [234, 234, 240], line: [216, 216, 226], fg: [22, 22, 28], muted: [98, 98, 112], dark: false },
}

export const ACCENTS: { id: string; name: string; rgb: RGB }[] = [
  { id: 'vermelho', name: 'Vermelho', rgb: [229, 9, 20] },
  { id: 'laranja', name: 'Laranja', rgb: [244, 117, 33] },
  { id: 'amarelo', name: 'Amarelo', rgb: [234, 179, 8] },
  { id: 'verde', name: 'Verde', rgb: [22, 163, 74] },
  { id: 'ciano', name: 'Ciano', rgb: [6, 182, 212] },
  { id: 'azul', name: 'Azul', rgb: [37, 99, 235] },
  { id: 'roxo', name: 'Roxo', rgb: [139, 72, 230] },
  { id: 'rosa', name: 'Rosa', rgb: [236, 72, 153] },
]

export const THEMES: { id: ThemeMode; name: string; hint: string }[] = [
  { id: 'dark', name: 'Escuro', hint: 'Cinza bem escuro, confortável à noite' },
  { id: 'amoled', name: 'Preto (AMOLED)', hint: 'Preto total: economiza bateria em telas OLED' },
  { id: 'light', name: 'Claro', hint: 'Fundo branco, bom de dia' },
  { id: 'system', name: 'Automático', hint: 'Segue o tema do celular' },
]

if (isAndroid) {
  PALETTES.dark = { base: [8, 17, 24], surface: [15, 30, 40], surface2: [26, 45, 57], line: [51, 74, 86], fg: [242, 249, 248], muted: [165, 186, 194], dark: true }
  ACCENTS.push({ id: 'menta', name: 'Menta', rgb: [58, 225, 193] }, { id: 'ouro', name: 'Ouro', rgb: [255, 193, 76] })
}

const mix = (c: RGB, to: RGB, t: number): RGB => c.map((v, i) => Math.round(v + (to[i] - v) * t)) as RGB
const css = (c: RGB) => c.join(' ')
const hex = (c: RGB) => '#' + c.map((v) => v.toString(16).padStart(2, '0')).join('')
/** Texto sobre a cor de destaque: preto nas cores claras (amarelo, ciano), branco nas outras. */
const onColor = (c: RGB): RGB => (0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2] > 165 ? [17, 17, 17] : [255, 255, 255])

export function resolveMode(mode: ThemeMode): Exclude<ThemeMode, 'system'> {
  if (mode !== 'system') return mode
  return window.matchMedia?.('(prefers-color-scheme: light)').matches ? 'light' : 'dark'
}

export function applyTheme(s: Pick<Settings, 'theme' | 'accent'>) {
  const p = PALETTES[resolveMode(s.theme)]
  const a = (ACCENTS.find((x) => x.id === s.accent) ?? ACCENTS[0]).rgb
  const root = document.documentElement.style
  root.setProperty('--base', css(p.base))
  root.setProperty('--surface', css(p.surface))
  root.setProperty('--surface2', css(p.surface2))
  root.setProperty('--line', css(p.line))
  root.setProperty('--fg', css(p.fg))
  root.setProperty('--muted', css(p.muted))
  root.setProperty('--accent', css(a))
  // a abertura do Windows é desenhada antes deste código e lê a cor daqui
  localStorage.setItem('opening.accent', a.join())
  // no tema claro a variação "400" (textos e ícones em destaque) fica mais escura, para ter contraste no branco
  root.setProperty('--accent-300', css(p.dark ? mix(a, [255, 255, 255], 0.5) : mix(a, [0, 0, 0], 0.3)))
  root.setProperty('--accent-400', css(p.dark ? mix(a, [255, 255, 255], 0.3) : mix(a, [0, 0, 0], 0.15)))
  root.setProperty('--accent-600', css(mix(a, [0, 0, 0], 0.15)))
  root.setProperty('--accent-700', css(mix(a, [0, 0, 0], 0.35)))
  root.setProperty('--on-accent', css(onColor(a)))
  document.documentElement.style.colorScheme = p.dark ? 'dark' : 'light'
  window.Native?.setTheme(p.dark, hex(a), hex(p.base))
}
