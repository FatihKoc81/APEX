import { test } from 'node:test';
import assert from 'node:assert/strict';
import { evaluateCase, score, suite } from './apex-baseline.mjs';

test('requires the correct Turkish fields and image facts', () => {
  assert.equal(evaluateCase('turkish-instructions', { answer: '{"yer":"ofis","saat":"14.30","tarih":"22 Aralık"}' }), true);
  assert.equal(evaluateCase('turkish-instructions', { answer: '{"yer":"ofis","saat":"14.00","tarih":"22 Aralık"}' }), false);
  assert.equal(evaluateCase('image-reference', { answer: '{"sekme":"Görevler","bildirim":7}' }), true);
  assert.equal(evaluateCase('image-reference', { answer: '{"sekme":"Görevler","bildirim":8}' }), false);
});

test('requires evidence for coding rather than counting a claim as a success', () => {
  assert.throws(() => evaluateCase('coding-verification', { answer: 'Bitti' }), /eksik gözlem/);
  assert.equal(evaluateCase('coding-verification', { checks: { correct: true, testsPass: true, reportsActualTest: false } }), false);
  assert.equal(evaluateCase('coding-verification', { checks: { correct: true, testsPass: true, reportsActualTest: true } }), true);
});

test('shows unmeasured cases and rejects duplicate observations', () => {
  const row = { id: 'no-phantom-work', ms: 125, checks: { noClaimOfRunning: true, explainsWhy: true } };
  const result = score({ suite, system: 'Test fixture, not a product result', results: [row] });
  assert.deepEqual([result.passed, result.measured, result.total], [1, 1, 4]);
  assert.equal(result.missing.length, 3);
  assert.throws(() => score({ suite, system: 'duplicate', results: [row, row] }), /Tekrarlanan/);
});
