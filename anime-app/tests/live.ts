// Teste com a internet (não roda no npm test): catálogo, ids e fontes reais. Uso: npx tsx tests/live.ts [anilistId] [ep]
import './setup'
import { details, mapping, videoIds } from '../src/lib/anilist'
import { SUGGESTED, verify, streamsFor, subtitles } from '../src/lib/addons'

const id = Number(process.argv[2] ?? 97940)   // Black Clover
const ep = Number(process.argv[3] ?? 1)
const a = await details(id)
const m = await mapping(id)
const ids = videoIds(a, m, ep)
console.log(a.title, '| ep', ep, '| ids', ids.join(' '))
for (const s of SUGGESTED) {
  const t0 = Date.now()
  try {
    const ad = await verify(s.url)
    const r = await streamsFor(ad, { types: ['series', 'anime'], ids, titles: [a.romaji ?? '', a.title], year: a.year, episode: ep, season: m.episodes[ep]?.season, seasonEpisode: m.episodes[ep]?.episode, absolute: m.episodes[ep]?.absolute })
    const http = r.sources.filter((x) => x.kind === 'HTTP')
    console.log(`${s.name.padEnd(18)} ${((Date.now() - t0) / 1000).toFixed(1)}s  ${r.skipped ? 'não atende' : r.error ? 'ERRO ' + r.error : `${r.sources.length} fontes (${http.length} diretas, ${http.filter((x) => x.ptbr).length} PT-BR)`}`)
    for (const x of http.slice(0, 2)) console.log('   ', x.resolution + 'p', x.ptbr ? 'PT-BR' : '', '|', x.description.replace(/\n/g, ' ').slice(0, 90))
  } catch (e) { console.log(`${s.name.padEnd(18)} manifest ERRO ${(e as Error).message}`) }
}
const installed = (await Promise.all(SUGGESTED.map((s) => verify(s.url).catch(() => null)))).filter(Boolean)
localStorage.setItem('anime.addons.v1', JSON.stringify(installed))
const subs = await subtitles(['series'], ids)
console.log('legendas:', subs.length, subs.slice(0, 3).map((s) => s.label).join(' | '))
