const v = (n) => `rgb(var(--${n}) / <alpha-value>)`

/** Cores vêm de variáveis CSS: o tema (claro/escuro/AMOLED) e a cor de destaque mudam na hora, sem recarregar. */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      colors: {
        accent: { 300: v('accent-300'), 400: v('accent-400'), 500: v('accent'), 600: v('accent-600'), 700: v('accent-700') },
        canvas: v('base'), surface: v('surface'), surface2: v('surface2'), line: v('line'), fg: v('fg'), muted: v('muted'), onaccent: v('on-accent'),
      },
      keyframes: {
        shimmer: { '100%': { transform: 'translateX(100%)' } },
        up: { from: { transform: 'translateY(100%)' }, to: { transform: 'translateY(0)' } },
        fade: { from: { opacity: '0' }, to: { opacity: '1' } },
        rise: { from: { opacity: '0', transform: 'translateY(10px)' }, to: { opacity: '1', transform: 'translateY(0)' } },
      },
      animation: { shimmer: 'shimmer 1.6s infinite', up: 'up var(--spring-sheet-t) var(--spring-sheet)', fade: 'fade var(--t-screen) ease-out', rise: 'rise var(--t-fly) var(--curve) both' },
    },
  },
  plugins: [],
}
