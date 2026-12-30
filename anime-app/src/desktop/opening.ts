import { CURVE, type Mark } from '../../../shared/opening-page'

/** Abertura do Animes no Windows: o play é riscado em três traços e se preenche. */
export const mark: Mark = {
  accent: '229,9,20',
  ground: 'radial-gradient(circle at center,#17404c,#0f2a33 70%)',
  svg: `<svg viewBox="29 24 60 60" aria-hidden="true"><g fill="none" stroke="rgb(var(--o))" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"><path class="a" pathLength="1" d="M43 34V74"/><path class="b" pathLength="1" d="M43 74L77 54"/><path class="c" pathLength="1" d="M77 54L43 34"/></g><path class="f" d="M43 34V74L77 54Z" fill="rgb(var(--o))"/></svg>`,
  css: `#opening .a,#opening .b,#opening .c{stroke-dasharray:1 2;animation:o-draw .09s linear both}
#opening .b{animation-delay:.08s}#opening .c{animation-delay:.16s}
#opening .f{animation:o-fill .12s .2s ${CURVE} both}
#opening[data-long] [data-logo] svg{animation:o-breathe 1.3s ease-in-out infinite alternate}
@keyframes o-draw{from{stroke-dashoffset:1;opacity:0}1%{opacity:1}to{stroke-dashoffset:0}}
@keyframes o-fill{from{opacity:0}}
@keyframes o-breathe{to{transform:scale(1.06)}}`,
}
