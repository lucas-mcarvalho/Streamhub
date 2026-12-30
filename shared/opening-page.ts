import { LIMIT, WAIT } from './opening-rule'

/**
 * A abertura do app de computador, posta no index.html pelo Vite (modo desktop): aparece antes de o React carregar. Fora
 * do Windows ela se remove antes do primeiro quadro.
 */
export type Mark = { ground: string; /** cor de destaque enquanto a pessoa não escolheu outra (r,g,b) */ accent: string; /** SVG da marca, com as animações próprias em css */ svg: string; css: string; character?: string }

export const CURVE = 'cubic-bezier(.2,.78,.18,1)'

export function openingHtml(html: string, m: Mark) {
  const css = `
#opening{--o:${m.accent};position:fixed;inset:0;z-index:2000;display:grid;place-items:center;color:#fff;font:500 14px/1.4 system-ui,sans-serif}
#opening [data-ground]{position:absolute;inset:0;background:${m.ground}}
#opening [data-logo]{position:relative;width:132px;height:132px}
#opening [data-logo] svg{display:block;width:100%;height:100%;overflow:visible;animation:o-in .62s linear both}
#opening [data-wait]{position:absolute;left:0;right:0;top:calc(50% + 96px);text-align:center;opacity:0;transition:opacity .24s}
#opening[data-long] [data-wait]{opacity:1}
#opening [data-bar]{position:relative;width:140px;height:3px;margin:14px auto 0;border-radius:3px;overflow:hidden;background:rgba(255,255,255,.18)}
#opening [data-bar]::after{content:"";position:absolute;inset:0 65% 0 0;border-radius:3px;background:rgb(var(--o));animation:o-bar 1.4s ease-in-out infinite alternate}
#opening [data-who]{position:absolute;left:-20px;top:-100px;width:172px;opacity:0;transform:translateY(60px);transition:transform .36s ${CURVE},opacity .24s}
#opening[data-long] [data-who]{opacity:1;transform:none}
@keyframes o-bar{to{transform:translateX(186%)}}
@keyframes o-in{0%{transform:scale(.4);opacity:0}12%{opacity:1}26%{transform:scale(.93)}40%{transform:scale(1.09)}54%{transform:scale(1.045)}72%{transform:scale(.99)}100%{transform:scale(1)}}
${m.css}
@media (prefers-reduced-motion:reduce){#opening *,#opening *::after{animation:none!important;transition:none!important}}`
  const js = `(function(){var o=document.getElementById('opening'),n=window.Native||{},seen=false;
try{seen=!!sessionStorage.getItem('opening');sessionStorage.setItem('opening','1')}catch(e){}
try{var c=localStorage.getItem('opening.accent');if(/^[\\d,]+$/.test(c||''))o.style.setProperty('--o',c)}catch(e){}
function show(){try{window.__TAURI_INTERNALS__.invoke('show_window')}catch(e){}}
if(n.platform!=='windows'||seen){o.remove();show();return}
var long=setTimeout(function(){o.setAttribute('data-long','')},${WAIT}),limit=setTimeout(function(){o.remove()},${LIMIT});
window.__opening={t0:performance.now(),say:function(t){o.querySelector('[data-say]').textContent=t},stop:function(){clearTimeout(long);clearTimeout(limit)}};
setTimeout(show,0)})()`
  const page = `<div id="opening" aria-label="Abrindo o app" role="status"><div data-ground></div><div data-logo>${m.character ? `<div data-who>${m.character}</div>` : ''}${m.svg}</div><div data-wait><span data-say>Abrindo o app</span><div data-bar></div></div></div>`
  return html.replace('</head>', `<style>${css}</style>\n  </head>`).replace('<div id="root"></div>', `<div id="root"></div>\n    ${page}\n    <script>${js}</script>`)
}
