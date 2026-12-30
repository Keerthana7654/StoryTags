import assert from 'node:assert/strict'
import { test } from 'vitest'
import {
  newOwnerToken,
  ownerDigest,
  blobAad,
  decryptBlob,
  encryptBlob,
  exportKeyToFragment,
  generateKey,
  importKeyFromFragment,
} from './index'

const id = 'ea086d84-c70f-43c8-bfe9-280df245a998'
const aad = id + ':audio'
const sample = new Blob([new Uint8Array([0, 255, 1, 2, 128])], { type: 'audio/webm' })

test('a fresh AES-256-GCM key exports to a canonical fragment and imports for viewing', async () => {
  const key = await generateKey()
  assert.equal(key.algorithm.name, 'AES-GCM')
  assert.equal((key.algorithm as AesKeyAlgorithm).length, 256)
  const fragment = await exportKeyToFragment(key)
  assert.ok(/^#k=[A-Za-z0-9_-]{43}$/.test(fragment))
  assert.ok(fragment !== await exportKeyToFragment(await generateKey()))
  const viewer = await importKeyFromFragment(fragment)
  assert.equal(viewer.extractable, false)
  assert.deepEqual(Array.from(viewer.usages), ['decrypt'])
  const frame = await encryptBlob(sample, key, aad)
  assert.equal(frame.type, 'application/octet-stream')
  assert.equal(frame.size, 12 + sample.size + 16)
  const decoded = await decryptBlob(frame, viewer, aad)
  assert.deepEqual(await decoded.arrayBuffer(), await sample.arrayBuffer())
})

test('all three kinds bind the exact tag ID and kind to the encrypted bytes', async () => {
  const key = await generateKey()
  for (const kind of ['meta', 'audio', 'photo'] as const) {
    const context = blobAad(id, kind)
    assert.equal(context, id + ':' + kind)
    const source = new Blob(['ಕಥೆ · قصة'])
    const frame = await encryptBlob(source, key, context)
    assert.equal(await (await decryptBlob(frame, key, context)).text(), await source.text())
  }
})

test('wrong key, wrong tag ID and wrong kind each prevent decryption', async () => {
  const key = await generateKey()
  const frame = await encryptBlob(sample, key, aad)
  await assert.rejects(decryptBlob(frame, await generateKey(), aad), { name: 'OperationError' })
  await assert.rejects(decryptBlob(frame, key, 'ba086d84-c70f-43c8-bfe9-280df245a998:audio'), { name: 'OperationError' })
  await assert.rejects(decryptBlob(frame, key, id + ':photo'), { name: 'OperationError' })
})

test('tampering with the IV, ciphertext or authentication tag fails independently', async () => {
  const key = await generateKey()
  const frame = await encryptBlob(sample, key, aad)
  for (const offset of [0, 11, 12, frame.size - 1]) {
    const bytes = new Uint8Array(await frame.arrayBuffer())
    bytes[offset] ^= 1
    await assert.rejects(decryptBlob(new Blob([bytes]), key, aad), { name: 'OperationError' })
  }
  for (const length of [0, 11, 12, 27, frame.size - 1]) {
    await assert.rejects(decryptBlob(frame.slice(0, length), key, aad))
  }
})

test('each concurrent encryption prepends a different 12-byte IV', async () => {
  const key = await generateKey()
  const frames = await Promise.all(Array.from({ length: 32 }, () => encryptBlob(sample, key, aad)))
  const ivs = await Promise.all(frames.map(async frame =>
    new Uint8Array(await frame.slice(0, 12).arrayBuffer()).join(','),
  ))
  assert.equal(new Set(ivs).size, frames.length)
})

test('8 MiB of binary audio round-trips byte for byte', async () => {
  const bytes = new Uint8Array(8 * 1024 * 1024)
  for (let i = 0; i < bytes.length; i++) bytes[i] = (i * 31 + (i >>> 16)) & 255
  const key = await generateKey()
  const frame = await encryptBlob(new Blob([bytes]), key, aad)
  const result = await decryptBlob(frame, key, aad)
  assert.equal(result.size, bytes.length)
  const actual = new Uint8Array(await result.arrayBuffer())
  assert.ok(actual.every((value, i) => value === bytes[i]))
})

test('reject missing, ambiguous, padded, incorrectly sized and noncanonical fragments', async () => {
  const value = 'A'.repeat(43)
  for (const invalid of [
    '', '#k=', value, 'k=' + value, '?k=' + value, '#K=' + value,
    '#k=' + value.slice(1), '#k=' + value + 'A', '#k=' + value + '=',
    '#k=' + value + '\n', ' #k=' + value, '#k=' + value + '&k=' + value,
    '#k=' + value + '&extra=1', '#k=%41' + value.slice(3),
    '#k=+' + value.slice(1), '#k=/' + value.slice(1),
    '#k=' + value.slice(1) + 'B', // same decoded bytes, nonzero unused bits
  ]) {
    await assert.rejects(importKeyFromFragment(invalid), { message: 'Invalid key fragment' })
  }
})

test('reject missing or ambiguous associated data before encryption', async () => {
  const key = await generateKey()
  for (const invalid of ['', ':audio', id + ':', id + ':unknown', id + ':audio:meta']) {
    await assert.rejects(encryptBlob(sample, key, invalid), TypeError)
  }
})

test('independent owner tokens use canonical base64url and SHA-256 of raw bytes', async () => {
  const first = newOwnerToken()
  assert.match(first, /^[A-Za-z0-9_-]{43}$/)
  assert.notEqual(first, newOwnerToken())
  assert.equal(await ownerDigest('A'.repeat(43)), 'Zmh6rfhivXdsj8GLjp-OIAiXFIVu4jOzkCpZHQ1fKSU')
  await assert.rejects(ownerDigest('bad-token'))
})
