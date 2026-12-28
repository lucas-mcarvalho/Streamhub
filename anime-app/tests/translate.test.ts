import './setup'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { googleText, myMemoryText } from '../src/lib/anilist'

test('lê a tradução e recusa a resposta sem tradução', () => {
  assert.equal(googleText('[[["Asta é um menino. ","Asta is a boy. ",null],["Ele sonha.","He dreams.",null]],null,"en"]'), 'Asta é um menino. Ele sonha.')
  assert.throws(() => googleText('<html>Sorry...</html>'))
  assert.throws(() => googleText('[null,null,"en"]'))
  assert.throws(() => myMemoryText('{"responseData":{"translatedText":"MYMEMORY WARNING: YOU USED ALL AVAILABLE FREE TRANSLATIONS FOR TODAY."}}'), /indisponível/)
})
