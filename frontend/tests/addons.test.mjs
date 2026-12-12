import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

const source = await readFile(new URL('../src/lib/addons.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 } })
const { verify, parseSource, searchAddon, dimensions } = await import('data:text/javascript;base64,' + Buffer.from(outputText).toString('base64'))
const url = 'https://demo.test/addon/manifest.json'
const manifest = { name:'Demo', version:'1.0.0', id:'demo', types:['series'], resources:[{name:'stream',idPrefixes:['tt']}] }
test('rejeita link de site, HTTP, HTML, catálogo sem stream e configuração pendente', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => new Response('<html>'))
  await assert.rejects(verify('https://demo.test/'), /manifest/)
  await assert.rejects(verify('http://demo.test/manifest.json'), /HTTPS/)
  assert.equal(fetch.mock.callCount(),0)
  await assert.rejects(verify(url), /JSON/)
  fetch.mock.mockImplementation(async () => Response.json({...manifest, resources:['catalog']}))
  await assert.rejects(verify(url), /stream/)
  fetch.mock.mockImplementation(async () => Response.json({...manifest, behaviorHints:{configurationRequired:true}}))
  await assert.rejects(verify(url), /Configure/)
})
test('instala via stremio e usa o número real da temporada e o cache', async t => {
  const calls = []
  t.mock.method(globalThis, 'fetch', async (u, options) => {
    assert.equal(options.credentials,'omit')
    calls.push(u)
    if (u === url) return Response.json(manifest)
    if (u.includes('ani.zip')) return Response.json({ mappings:{imdb_id:'tt123'},episodes:{1:{seasonNumber:2,episodeNumber:3}} })
    return Response.json({streams:[{title:'1080p',url:'https://media.test/a.m3u8'}]})
  })
  const addon = await verify(url.replace('https:', 'stremio:'))
  const results = await Promise.all([1,2].map(() => searchAddon(addon,'101',1,false)))
  assert.equal(results[0][0].quality,1080)
  assert.equal(calls[2],'https://demo.test/addon/stream/series/tt123:2:3.json')
  await searchAddon(addon,'101',1,false)
  assert.equal(calls.length,3)
})
test('preserva arquivo zero e rejeita fontes inválidas', () => {
  const infoHash = 'a'.repeat(40)
  const r = parseSource({infoHash,fileIdx:0,name:'4K'},'Demo',3).release
  assert.equal(r.fileIdx,0)
  assert.equal(r.episode,3)
  assert.equal(r.resolution,'2160p')
  assert.equal(parseSource({infoHash,fileIdx:-1},'Demo'), undefined)
  assert.equal(parseSource({url:'javascript:void(0)'},'Demo'),undefined)
})
test('usa dimensões reais e acompanha trocas de resolução', () => {
  assert.match(dimensions(1280,720,1080), /anunciado 1080p/)
  assert.match(dimensions(1920,1080,1080), /confere/)
  assert.equal(dimensions(640,360,0),'640 × 360')
})

test('inclui o preset em perfis antigos e respeita remoção e desativação', async t => {
  const {installed, save, animePreset, preference} = await import('data:text/javascript;base64,' + Buffer.from(outputText).toString('base64'))
  const data = new Map([['streamhub.addons.v1', JSON.stringify([{url:'https://other.test/manifest.json'}])]])
  globalThis.localStorage = {getItem:k=>data.get(k), setItem:(k,v)=>data.set(k,v)}
  t.after(()=>{delete globalThis.localStorage})
  assert.equal(installed().length,2)
  save([{...animePreset,enabled:false}])
  assert.equal(installed()[0].enabled,false)
  save([])
  assert.deepEqual(installed(),[])
  assert.equal(preference({label:'Multi Subs / 🇵🇹',quality:1080}),5)
  assert.equal(preference({label:'Legenda PT-BR',quality:1080}),6)
})

test('busca PT-BR antes de PT genérico e filtra episódio incorreto', async t => {
  const {externalList} = await import('data:text/javascript;base64,' + Buffer.from(outputText).toString('base64'))
  const url = 'https://subs5.strem.io/file'
  t.mock.method(globalThis, 'fetch', async u => {
    if (u.includes('ani.zip')) return Response.json({mappings:{imdb_id:'tt555'},episodes:{8:{seasonNumber:2,episodeNumber:8}}})
    assert.equal(u,'https://opensubtitles-v3.strem.io/subtitles/series/tt555:2:8.json')
    return Response.json({subtitles:[
      {lang:'por',url}, {lang:'pob',url,episode:8}, {lang:'pob',url,episode:9},
      {lang:'eng',url}, {lang:'pob',url:'https://example.org/test'},
    ]})
  })
  assert.deepEqual((await externalList({anime:'222',ep:8,movie:false})).map(s=>s.br),[true,false])
})

test('mantém apenas rastreadores públicos conhecidos informados pelo addon', () => {
  const source = parseSource({infoHash:'a'.repeat(40),sources:['tracker:udp://tracker.opentrackr.org:1337/announce','tracker:https://example.org/']}, 'Demo')
  assert.match(source.release.magnetUrl,/opentrackr/)
  assert.doesNotMatch(source.release.magnetUrl,/example.org/)
})
