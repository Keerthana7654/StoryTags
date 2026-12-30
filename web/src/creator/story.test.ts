import { afterEach, expect, test, vi } from 'vitest'
import { blobAad, decryptBlob, importKeyFromFragment, ownerDigest } from '../crypto'
import { maxAudio } from './recorder'
import { publication } from './story'
import t from '../i18n/en.json'

const id = 'c5921639-7014-4862-878d-48bf71636f55'
const story = {
  title: 'ಮಳೆ', note: 'بداية', prompt: 'What do you remember?', language: 'kn',
  durationMs: 521, audio: new Blob(['opaque media'], {type: 'audio/webm;codecs=opus'}),
}
afterEach(() => { vi.unstubAllGlobals() })

test('no-photo publishing encrypts the recorded MIME and saves keys before uploading', async () => {
  const storage = new Map<string, string>()
  vi.stubGlobal('localStorage', { setItem: storage.set.bind(storage), getItem: storage.get.bind(storage) })
  vi.stubGlobal('location', { origin: 'https://example.test' })
  const frames = new Map<string, Blob>()
  let digest = ''
  let credential = ''
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const headers = new Headers(init.headers)
    expect(init.referrerPolicy).toBe('no-referrer')
    expect(url).not.toMatch(/[?#]/)
    if (url.endsWith('/owners')) {
      expect(headers.has('Authorization')).toBe(false)
      const fields = JSON.parse(String(init.body))
      expect(Object.keys(fields)).toEqual(['ownerDigest'])
      digest = fields.ownerDigest
      return new Response(null, {status: 201})
    }
    credential = headers.get('Authorization')!.slice(7)
    if (url.endsWith('/tags')) {
      expect(JSON.parse(String(init.body))).toEqual({ photo: false })
      return Response.json({ id, state: 'DRAFT' }, {status: 201})
    }
    expect(storage.has('storytags.key.' + id)).toBe(true)
    expect(headers.get('Content-Type')).toBe('application/octet-stream')
    frames.set(url.split('/').pop()!, init.body as Blob)
    return new Response(null, { status: 204, headers: { 'StoryTags-State': frames.size === 2 ? 'PUBLISHED' : 'DRAFT' } })
  })
  const link = new URL(await publication(story)(vi.fn()))
  expect(digest === await ownerDigest(credential)).toBe(true)
  expect(link.hash === storage.get('storytags.key.' + id)).toBe(true)
  expect([...frames.keys()]).toEqual(['audio', 'meta'])
  const key = await importKeyFromFragment(link.hash)
  const meta = JSON.parse(await (await decryptBlob(frames.get('meta')!, key, blobAad(id, 'meta'))).text())
  expect(meta).toEqual({
    title: story.title, note: story.note, prompt: story.prompt, language: story.language,
    durationMs: story.durationMs, audioType: story.audio.type,
  })
  expect(await (await decryptBlob(frames.get('audio')!, key, blobAad(id, 'audio'))).text()).toBe('opaque media')
})

test('size limits include the IV and authentication tag before requesting a draft', async () => {
  const send = vi.fn()
  vi.stubGlobal('fetch', send)
  const audio = new Blob([new Uint8Array(maxAudio + 1)])
  await expect(publication({ ...story, audio })(vi.fn())).rejects.toThrow(t.oversize)
  expect(send).not.toHaveBeenCalled()
})

test('storage refusal prevents an unmanageable upload', async () => {
  const send = vi.fn()
  vi.stubGlobal('fetch', send)
  vi.stubGlobal('localStorage', { getItem() { throw new Error() } })
  await expect(publication(story)(vi.fn())).rejects.toThrow(t.storage)
  expect(send).not.toHaveBeenCalled()
})
