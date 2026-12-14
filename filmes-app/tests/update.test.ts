import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { compareVersions, pickRelease, versionOf } from '../src/lib/update'

const rel = (tag: string, assets: string[], over = {}) => ({
  tag_name: tag, html_url: 'https://github.com/x/' + tag, draft: false, prerelease: false, published_at: '2026-12-13T00:00:00Z', body: 'notas',
  assets: assets.map((name) => ({ name, browser_download_url: 'https://dl.test/' + name, size: 1000, digest: 'sha256:abc' })), ...over,
})

test('lê e compara versões das tags (inclusive "v.0.4.0")', () => {
  assert.deepEqual(versionOf('v.0.4.0'), [0, 4, 0])
  assert.deepEqual(versionOf('0.7'), [0, 7, 0])
  assert.ok(compareVersions('v0.7.0', '0.6.0') > 0)
  assert.ok(compareVersions('0.7.0', '0.7.0') === 0)
  assert.ok(compareVersions('0.10.0', '0.9.3') > 0)
  assert.ok(compareVersions('1.0', '0.7.0') > 0)
})

test('escolhe a release mais nova que tem o APK do app', () => {
  const r = pickRelease([
    rel('v0.8.0', ['streamhub-server.zip']),
    rel('v0.9.0-beta', ['StreamHub-Filmes-v0.9.0.apk'], { prerelease: true }),
    rel('v0.7.0', ['StreamHub-Filmes-v0.7.0.apk']),
    rel('v0.6.0', ['StreamHub-Filmes-v0.6.0.apk']),
  ])!
  assert.equal(r.version, '0.7.0')
  assert.equal(r.url, 'https://dl.test/StreamHub-Filmes-v0.7.0.apk')
  assert.equal(r.sha256, 'abc')
  assert.equal(pickRelease([rel('v0.5.0', ['x.zip'])]), null)
})
