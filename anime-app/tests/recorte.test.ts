import './setup'
import assert from 'node:assert/strict'
import test from 'node:test'
import { firm, judge } from '../src/recorte/rule'

const N = 100
/** Cabeça redonda sobre um corpo; {@code f} muda o valor de cada ponto. */
const figure = (o: { x?: number; top?: number; v?: number } = {}) => {
  const { x: cx = 50, top = 15, v = 1 } = o, m = new Float32Array(N * N)
  for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) if (Math.hypot(x - cx, y - top - 10) <= 10 || (y > top + 15 && Math.abs(x - cx) < 18)) m[y * N + x] = v
  return m
}

test('recorte: figura nítida sai da moldura pela cabeça', () => {
  const top = judge(figure(), N, N)
  assert.ok(top !== null && top > 0.25 && top < 0.35)
})
test('recorte: ruim não é usado', () => {
  assert.equal(judge(new Float32Array(N * N), N, N), null, 'vazio')
  assert.equal(judge(new Float32Array(N * N).fill(1), N, N), null, 'a capa inteira')
  assert.equal(judge(figure({ v: 0.6 }), N, N), null, 'incerto')
  assert.equal(judge(figure({ top: 45 }), N, N), null, 'embaixo demais para passar da moldura')
  assert.equal(judge(figure({ x: 2 }), N, N), null, 'encostado no lado')
  assert.equal(judge(figure({ top: -10 }), N, N), null, 'cabeça cortada pela borda')
})
test('recorte: pedaços soltos não servem', () => {
  const m = figure()
  for (let y = 55; y < 100; y++) for (let x = 0; x < 100; x++) if (Math.abs(x - 50) < 25) m[y * N + x] = 0
  for (let y = 60; y < 95; y++) for (let x = 0; x < 100; x++) if (x < 25 || x > 75) m[y * N + x] = 1
  assert.equal(judge(m, N, N), null)
})
test('recorte: a borda firme mantém os extremos', () => { assert.equal(firm(0.1), 0); assert.equal(firm(0.9), 1); assert.ok(firm(0.5) > 0.4 && firm(0.5) < 0.6) })
