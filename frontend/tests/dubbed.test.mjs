import assert from 'node:assert/strict'
import { test } from 'node:test'
import { isDubbedFile, libraryMatches } from '../src/lib/dubbed.ts'

const file = (name, group, season, episode) => ({ id: name, name, group, kind: 'ANIME', sizeBytes: 1, season, episode, location: '', relativePath: '', modified: '' })

test('acha o episódio na biblioteca pelo título, temporada e número', () => {
  const files = [
    file('Black.Clover.S02E12.1080p.mkv', 'Black Clover (2017)', 2, 12), file('Black Clover - S01E12.mkv', 'Black Clover', 1, 12),
    file('Black Clover - S02E12 [1080p] [Dublado].mkv', 'Black Clover', 2, 12), file('Blackout - S02E12.mkv', 'Blackout', 2, 12), file('Black Clover - 012.mkv', 'Black Clover', null, 12),
  ]
  assert.deepEqual(libraryMatches(files, ['Black Clover'], 2, 12).map((f) => f.name), ['Black.Clover.S02E12.1080p.mkv', 'Black Clover - 012.mkv'])
  assert.deepEqual(libraryMatches(files, [''], 2, 12), [])
  assert.ok(isDubbedFile('X [Dublado].mkv') && !isDubbedFile('X Dublado.mkv'))
})
