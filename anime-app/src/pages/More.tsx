import type { ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { BookOpen, Check, ChevronRight, Download, Moon, Palette, PlayCircle, Sparkles, Trash2, Zap } from 'lucide-react'
import { ACCENTS, THEMES } from '../lib/theme'
import { HISTORY_KEY, LIST_KEY, WATCHED_KEY, save, useSettings, type Settings } from '../lib/store'
import { appVersion, isAndroid, isDesktop, isNative, toast } from '../lib/native'
import { ask } from '../lib/onboarding'
import { PageHeader } from '../components/cards'
import { useRecolor } from '../components/motion'
import { card } from '../components/ui'
import { UpdateSection } from '../components/Update'
import { TorboxSection } from '../components/Torbox'
import { WipeButton } from '../components/Backup'

function Toggle({ label, hint, on, onChange }: { label: string; hint?: string; on: boolean; onChange: (v: boolean) => void }) {
  return (
    <button role="switch" aria-checked={on} onClick={() => onChange(!on)} className="flex w-full items-center gap-3 px-4 py-3 text-left">
      <div className="min-w-0 flex-1"><p className="text-sm font-semibold">{label}</p>{hint && <p className="text-xs text-muted">{hint}</p>}</div>
      <span className={`relative h-7 w-12 shrink-0 rounded-full transition-colors ${on ? 'bg-accent-500' : 'bg-surface2 ring-1 ring-line'}`}>
        <span className={`absolute top-1 h-5 w-5 rounded-full bg-white shadow transition-all ${on ? 'left-6' : 'left-1'}`} />
      </span>
    </button>
  )
}

function Section({ icon: Icon, title, guide, children }: { icon: typeof Moon; title: string; guide?: string; children: ReactNode }) {
  return (
    <section data-guide={guide}>
      <h2 className="mb-2 flex items-center gap-2 text-sm font-bold text-muted"><Icon size={15} />{title}</h2>
      <div className={card + ' divide-y divide-line/50 overflow-hidden'}>{children}</div>
    </section>
  )
}

export default function More() {
  const [s, set] = useSettings()
  const recolor = useRecolor()
  const sizes: { id: Settings['subtitleSize']; name: string }[] = [{ id: 'p', name: 'Pequena' }, { id: 'm', name: 'Média' }, { id: 'g', name: 'Grande' }]
  return (
    <div className="animate-fade">
      <PageHeader title={isDesktop ? 'Ajustes' : 'Mais'} />
      <div className="space-y-6 px-4 pt-4">
        <Link to="/guia" className={card + ' press flex items-center gap-3 p-4'}>
          <span className="grid h-11 w-11 place-items-center rounded-xl bg-accent-500 text-onaccent"><BookOpen size={22} /></span>
          <div className="flex-1"><p className="font-bold">Guia do aplicativo</p><p className="text-xs text-muted">Para que serve cada parte e como resolver problemas</p></div>
          <ChevronRight size={18} className="text-muted" />
        </Link>

        <Section icon={Moon} title="Tema" guide="tema">
          <div className="grid grid-cols-2 gap-2 p-3">
            {THEMES.map((t) => (
              <button key={t.id} onClick={(e) => recolor(e, { theme: t.id })}
                className={`press rounded-xl border-2 p-3 text-left ${s.theme === t.id ? 'border-accent-500' : 'border-transparent bg-surface2/60'}`}>
                <div className="flex h-12 overflow-hidden rounded-lg ring-1 ring-line">
                  {t.id === 'system' ? <><div className="flex-1 bg-[#f6f6f9]" /><div className="flex-1 bg-[#101013]" /></>
                    : <div className={`flex-1 ${t.id === 'light' ? 'bg-[#f6f6f9]' : t.id === 'amoled' ? 'bg-black' : 'bg-[#101013]'}`}>
                      <div className="m-2 h-2 w-8 rounded-full bg-accent-500" /><div className={`mx-2 h-1.5 w-12 rounded-full ${t.id === 'light' ? 'bg-black/20' : 'bg-white/20'}`} />
                    </div>}
                </div>
                <p className="mt-2 flex items-center gap-1 text-sm font-semibold">{t.name}{s.theme === t.id && <Check size={14} className="text-accent-400" />}</p>
                <p className="text-[11px] leading-tight text-muted">{t.hint}</p>
              </button>
            ))}
          </div>
        </Section>

        <Section icon={Palette} title="Cor do aplicativo">
          <div className="grid grid-cols-4 gap-3 p-4">
            {ACCENTS.map((a) => (
              <button key={a.id} onClick={(e) => recolor(e, { accent: a.id })} className="press flex flex-col items-center gap-1.5" aria-label={a.name}>
                <span className={`grid h-12 w-12 place-items-center rounded-full ${s.accent === a.id ? 'ring-4 ring-offset-2 ring-offset-surface' : ''}`}
                  style={{ background: `rgb(${a.rgb.join(' ')})`, ['--tw-ring-color' as string]: `rgb(${a.rgb.join(' ')} / .5)` }}>
                  {s.accent === a.id && <Check size={20} className="text-white drop-shadow" />}
                </span>
                <span className={`text-[11px] ${s.accent === a.id ? 'font-bold' : 'text-muted'}`}>{a.name}</span>
              </button>
            ))}
          </div>
        </Section>

        <Section icon={PlayCircle} title="Reprodução" guide="reproducao">
          <Toggle label="Próximo episódio automático" hint="Ao terminar um episódio, abre o seguinte com o mesmo addon" on={s.autoNext} onChange={(v) => set({ autoNext: v })} />
          <Toggle label="Pular abertura sozinho" hint="Quando os tempos da abertura são conhecidos (AniSkip). Desligado, aparece um botão" on={s.autoSkip} onChange={(v) => set({ autoSkip: v })} />
          <div className="px-4 py-3">
            <p className="text-sm font-semibold">Tamanho da legenda</p>
            <div className="mt-2 flex gap-2">
              {sizes.map((z) => (
                <button key={z.id} onClick={() => set({ subtitleSize: z.id })}
                  className={`press flex-1 rounded-xl py-2 text-sm font-semibold ${s.subtitleSize === z.id ? 'bg-accent-500 text-onaccent' : 'bg-surface2'}`}>{z.name}</button>
              ))}
            </div>
          </div>
          <Toggle label="Fontes de torrent" hint={isDesktop ? 'Nyaa e afins: tocam baixando no próprio computador. O arquivo é apagado ao fechar o player' : 'Nyaa e afins: tocam baixando no próprio celular (no 4G, usa os seus dados). O arquivo é apagado ao fechar o player'} on={s.torrents} onChange={(v) => set({ torrents: v })} />
        </Section>

        <Section icon={Zap} title="TorBox" guide="torbox">
          <TorboxSection />
        </Section>

        <Section icon={Download} title="Atualização do app" guide="atualizacao">
          <UpdateSection />
          {isNative && (
            <button className="flex w-full items-center gap-3 px-4 py-3 text-left" onClick={() => ask({ news: true })}>
              <Sparkles size={16} className="text-accent-400" /><span className="flex-1 text-sm font-semibold">Novidades desta versão</span><ChevronRight size={16} className="text-muted" />
            </button>
          )}
        </Section>

        <Section icon={Sparkles} title="Conteúdo">
          <Toggle label="Traduzir sinopses para português" hint="As sinopses do catálogo vêm em inglês" on={s.translate} onChange={(v) => set({ translate: v })} />
          <button className="flex w-full items-center gap-3 px-4 py-3 text-left text-red-500"
            onClick={() => { if (confirm('Apagar o histórico e o progresso dos episódios? A Minha lista fica.')) { save(HISTORY_KEY, {}); save(WATCHED_KEY, {}); for (let i = localStorage.length - 1; i >= 0; i--) { const k = localStorage.key(i); if (k?.startsWith('pos:')) localStorage.removeItem(k) } toast('Histórico apagado') } }}>
            <Trash2 size={16} /><span className="text-sm font-semibold">Apagar histórico de episódios</span>
          </button>
          <button className="flex w-full items-center gap-3 px-4 py-3 text-left text-red-500"
            onClick={() => { if (confirm('Esvaziar a Minha lista?')) { save(LIST_KEY, []); toast('Lista esvaziada') } }}>
            <Trash2 size={16} /><span className="text-sm font-semibold">Esvaziar Minha lista</span>
          </button>
          {isAndroid && <WipeButton />}
        </Section>

        <p className="pb-4 text-center text-[11px] text-muted">Animes {appVersion()} · catálogo AniList · episódios via addons<br />Tudo fica salvo só neste aparelho.</p>
      </div>
    </div>
  )
}
