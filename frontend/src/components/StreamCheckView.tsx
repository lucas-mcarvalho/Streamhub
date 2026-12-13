import { Activity, AlertTriangle, CheckCircle2, Clock, Gauge, Info, MonitorPlay, Move, ShieldAlert, ShieldCheck, ShieldX, Users, WifiOff } from 'lucide-react'
import { fmtBytes, type StreamCheck } from '../api'

const VERDICT = {
  ESTAVEL: { label: 'Estável', icon: ShieldCheck, cls: 'border-emerald-500/40 bg-emerald-500/10 text-emerald-300' },
  ATENCAO: { label: 'Com ressalvas', icon: ShieldAlert, cls: 'border-amber-500/40 bg-amber-500/10 text-amber-300' },
  INSTAVEL: { label: 'Instável', icon: ShieldX, cls: 'border-red-500/40 bg-red-500/10 text-red-300' },
  OFFLINE: { label: 'Fora do ar', icon: WifiOff, cls: 'border-red-500/40 bg-red-500/10 text-red-300' },
} as const

const TIER = {
  ALTA: { label: 'Alta', cls: 'text-emerald-300' },
  BOA: { label: 'Boa', cls: 'text-lime-300' },
  MEDIA: { label: 'Média', cls: 'text-amber-300' },
  BAIXA: { label: 'Baixa', cls: 'text-red-300' },
} as const

const mbps = (v?: number) => (v == null ? '—' : v.toFixed(1).replace('.', ',') + ' Mb/s')

/** Selo curto da estabilidade da fonte (cabeçalho do player, listas). */
export function StabilityBadge({ check }: { check: StreamCheck }) {
  const v = VERDICT[check.verdict]
  const Icon = v.icon
  return (
    <span title={[check.headline, ...check.issues].join('\n')}
      className={`ml-2 inline-flex items-center gap-1 rounded border px-1.5 py-px align-middle text-[11px] font-bold ${v.cls}`}>
      <Icon size={12} />{v.label}{check.resolution ? ` · ${check.resolution}` : ''}
    </span>
  )
}

function Metric({ icon: Icon, label, value, hint }: { icon: typeof Clock; label: string; value: string; hint?: string }) {
  return (
    <div className="rounded-xl bg-surface2/60 px-3 py-2" title={hint}>
      <div className="flex items-center gap-1.5 text-[10px] uppercase tracking-wider text-zinc-500"><Icon size={12} />{label}</div>
      <div className="mt-0.5 text-sm font-semibold">{value}</div>
    </div>
  )
}

/** Velocidade medida contra a que o vídeo precisa; a marca no meio é o mínimo para não travar. */
function SpeedBar({ have, need }: { have: number; need: number }) {
  const ratio = have / need
  const pct = Math.min(100, (ratio / 2) * 100)
  const color = ratio >= 1.5 ? 'bg-emerald-400' : ratio >= 1 ? 'bg-amber-400' : 'bg-red-400'
  return (
    <div className="mt-3">
      <div className="relative h-2.5 overflow-hidden rounded-full bg-surface2">
        <div className={`h-full rounded-full ${color} transition-[width] duration-700`} style={{ width: `${pct}%` }} />
        <div className="absolute inset-y-0 left-1/2 w-0.5 bg-white/70" title="Mínimo para não travar" />
      </div>
      <div className="mt-1 flex justify-between text-[11px] text-zinc-400">
        <span>Velocidade da fonte: <b className="text-zinc-200">{mbps(have)}</b></span>
        <span>O vídeo precisa de ~{mbps(need)}</span>
      </div>
    </div>
  )
}

/** Resultado completo da verificação: estabilidade da fonte e qualidade do vídeo. */
export function CheckPanel({ check }: { check: StreamCheck }) {
  const v = VERDICT[check.verdict]
  const Icon = v.icon
  const tier = check.tier ? TIER[check.tier] : undefined
  const res = check.resolution ?? check.claimedResolution
  return (
    <div className="space-y-4">
      <div className={`rounded-xl border p-4 ${v.cls}`}>
        <div className="flex items-center gap-2 text-base font-bold"><Icon size={20} />{check.headline}</div>
        {check.issues.length > 0 ? (
          <ul className="mt-2 space-y-1 text-sm text-zinc-200">
            {check.issues.map((i) => <li key={i} className="flex gap-2"><AlertTriangle size={14} className="mt-0.5 shrink-0 opacity-80" />{i}</li>)}
          </ul>
        ) : check.verdict === 'ESTAVEL' && (
          <p className="mt-1 flex items-center gap-2 text-sm text-zinc-200"><CheckCircle2 size={14} />
            {check.kind === 'TORRENT' ? 'Bastante gente compartilha este torrent.' : 'Conexão rápida e constante no teste: deve tocar sem parar.'}</p>
        )}
        {check.mbps != null && check.requiredMbps != null && <SpeedBar have={check.mbps} need={check.requiredMbps} />}
      </div>

      {check.kind === 'HTTP' && check.verdict !== 'OFFLINE' && (
        <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
          <Metric icon={Gauge} label="Velocidade" value={mbps(check.mbps)} />
          <Metric icon={Clock} label="Resposta" value={check.ttfbMs == null ? '—' : `${(check.ttfbMs / 1000).toFixed(1).replace('.', ',')} s`} hint="Tempo até a fonte começar a enviar o vídeo" />
          <Metric icon={Move} label="Pular trechos" value={check.seekable == null ? '—' : check.seekable ? 'Sim' : 'Não'} />
          <Metric icon={Activity} label="Paradas no teste" value={check.stalls == null ? '—' : String(check.stalls)} />
        </div>
      )}
      {check.kind === 'TORRENT' && (
        <div className="grid grid-cols-2 gap-2">
          <Metric icon={Users} label="Seeders" value={check.seeders == null ? 'não informado' : String(check.seeders)} />
          <Metric icon={Gauge} label="Tamanho" value={check.sizeBytes ? fmtBytes(check.sizeBytes) : '—'} />
        </div>
      )}

      {(res || check.videoCodec) && (
        <div className="rounded-xl border border-line bg-surface/50 p-4">
          <div className="mb-2 flex flex-wrap items-center gap-2">
            <MonitorPlay size={16} className="text-accent-400" />
            <span className="text-sm font-semibold">Qualidade do vídeo</span>
            {tier && <span className={`text-sm font-bold ${tier.cls}`}>{tier.label}</span>}
          </div>
          <div className="flex flex-wrap gap-1.5 text-xs">
            {res && <span className="rounded-md bg-white/10 px-2 py-1 font-bold">{res}{check.width && check.height ? ` (${check.width}×${check.height})` : ''}</span>}
            {check.videoCodec && <span className="rounded-md bg-white/10 px-2 py-1">{check.videoCodec}</span>}
            {check.hdr && <span className="rounded-md bg-fuchsia-500/20 px-2 py-1 text-fuchsia-200">{check.hdr}</span>}
            {check.fps && <span className="rounded-md bg-white/10 px-2 py-1">{String(check.fps).replace('.', ',')} fps</span>}
            {check.bitrateMbps != null && <span className="rounded-md bg-white/10 px-2 py-1">{mbps(check.bitrateMbps)}</span>}
            {check.duration ? <span className="rounded-md bg-white/10 px-2 py-1">{Math.round(check.duration / 60)} min</span> : null}
            {check.sizeBytes && check.kind === 'HTTP' ? <span className="rounded-md bg-white/10 px-2 py-1">{fmtBytes(check.sizeBytes)}</span> : null}
          </div>
          {check.tierNote && <p className="mt-2 text-xs text-zinc-400">{check.tierNote}</p>}
          {check.audio.length > 0 && <p className="mt-2 text-xs text-zinc-400"><b className="text-zinc-300">Áudio:</b> {check.audio.join(' · ')}</p>}
          {check.subtitles.length > 0 && <p className="mt-1 text-xs text-zinc-400"><b className="text-zinc-300">Legendas no arquivo:</b> {check.subtitles.join(' · ')}</p>}
        </div>
      )}

      {check.notes.length > 0 && (
        <ul className="space-y-1 text-xs text-zinc-400">
          {check.notes.map((n) => <li key={n} className="flex gap-2"><Info size={13} className="mt-0.5 shrink-0" />{n}</li>)}
        </ul>
      )}
    </div>
  )
}
