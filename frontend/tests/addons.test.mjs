import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import ts from 'typescript'

const source = await readFile(new URL('../src/lib/addons.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 } })
const { dimensions, belowAdvertised, externalList } = await import('data:text/javascript;base64,' + Buffer.from(outputText).toString('base64'))
test('usa dimensões reais e acompanha trocas de resolução', () => {
  assert.match(dimensions(1280,720,1080), /menor que o anunciado 1080p/)
  assert.match(dimensions(1920,1080,1080), /confere/)
  // filme largo: 1920 × 800 ainda é 1080p
  assert.match(dimensions(1920,800,1080), /confere/)
  assert.equal(dimensions(640,360,0),'640 × 360')
  assert.equal(belowAdvertised(1280,720,1080), true)
  assert.equal(belowAdvertised(3840,1600,2160), false)
  assert.equal(belowAdvertised(1920,1080,0), false)
})

test('busca PT-BR antes de PT genérico e filtra episódio incorreto', async t => {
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

test('busca direto pelo id do IMDb, sem consultar o ani.zip', async t => {
  const calls = []
  t.mock.method(globalThis, 'fetch', async u => {
    calls.push(u)
    return Response.json({subtitles:[{lang:'pob',url:'https://subs5.strem.io/a',season:3,episode:4}]})
  })
  const list = await externalList({imdb:'tt777:3:4',movie:false})
  assert.equal(list.length,1)
  assert.deepEqual(calls,['https://opensubtitles-v3.strem.io/subtitles/series/tt777:3:4.json'])
  await externalList({imdb:'tt888',movie:true})
  assert.equal(calls[1],'https://opensubtitles-v3.strem.io/subtitles/movie/tt888.json')
})
