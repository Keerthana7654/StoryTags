import { generateKey, encryptBlob, decryptBlob, exportKeyToFragment, importKeyFromFragment,
  newOwnerToken, ownerDigest, blobAad } from '../crypto'
import { maxMs } from './recorder'
import t from '../i18n/en.json'

export type Details = { title: string; language: string; note: string; prompt: string }
export type Story = Details & { audio: Blob; durationMs: number; photo?: Blob }
type Kind = 'audio' | 'photo' | 'meta'
type Frame = [Kind, Blob]
const limits = { audio: 10 * 1024 * 1024, photo: 3 * 1024 * 1024, meta: 65536 }
export const tagId = /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/
const ownerKey = 'storytags.owner.v1'
const api = '/api/v1'
type Progress = (message: string) => void
export class StoryError extends Error {}

function store(name: string, value: string) {
  try {
    localStorage.setItem(name, value)
    if (localStorage.getItem(name) !== value) throw new Error()
  } catch {
    throw new StoryError(t.storage)
  }
}

async function request(path: string, method: string, body?: string | Blob, token?: string) {
  const headers = new Headers()
  if (token) headers.set('Authorization', 'Bearer ' + token)
  if (body) headers.set('Content-Type', typeof body === 'string' ? 'application/json' : 'application/octet-stream')
  const response = await fetch(api + path, {
    signal: typeof AbortSignal.timeout === 'function' ? AbortSignal.timeout(120_000) : undefined,
    method, headers, body, credentials: 'omit', cache: 'no-store', referrerPolicy: 'no-referrer', redirect: 'error',
  })
  if (response.status === 429) throw new StoryError(t.tooMany)
  if (response.status === 404 || response.status === 409) throw new StoryError(t.expired)
  if (!response.ok) throw new StoryError(t.failed)
  return response
}

async function owner() {
  let token
  try {
    token = localStorage.getItem(ownerKey) ?? newOwnerToken()
  } catch {
    throw new StoryError(t.storage)
  }
  store(ownerKey, token)
  const digest = await ownerDigest(token)
  await request('/owners', 'POST', JSON.stringify({ ownerDigest: digest }))
  return token
}

// Keep the original frames through a network failure, even if the last PUT committed.
export function publication(story: Story) {
  let draft: { id: string; fragment: string; frames: Frame[]; token: string } | undefined
  async function prepare(progress: Progress) {
    const { audio, photo, ...details } = story
    const meta = new Blob([JSON.stringify({ ...details, audioType: audio.type, photoType: photo?.type })])
    const parts: Frame[] = [['audio', audio]]
    if (photo) parts.push(['photo', photo])
    parts.push(['meta', meta])
    for (const [kind, blob] of parts) {
      if (!blob.size || blob.size + 28 > limits[kind]) throw new StoryError(t.oversize)
    }
    progress(t.register)
    const token = await owner()
    const res = await request('/tags', 'POST', JSON.stringify({ photo: Boolean(photo) }), token)
    const { id, state } = JSON.parse(await (await bounded(res, 2048)).text())
    if (typeof id !== 'string' || !tagId.test(id) || state !== 'DRAFT') throw new StoryError(t.failed)
    progress(t.encrypt)
    const key = await generateKey()
    const fragment = await exportKeyToFragment(key)
    store('storytags.key.' + id, fragment)
    const frames: Frame[] = []
    for (const [kind, blob] of parts) {
      frames.push([kind, await encryptBlob(blob, key, blobAad(id, kind))])
    }
    return { id, token, fragment, frames }
  }
  return async (progress: Progress) => {
    draft ??= await prepare(progress)
    const { id, frames, token, fragment } = draft
    try {
      for (const [kind, bytes] of frames) {
        progress(t.upload[kind])
        const result = await request('/tags/' + id + '/blobs/' + kind, 'PUT', bytes, token)
        if (result.status !== 204) throw new StoryError(t.failed)
        if (result.headers.get('StoryTags-State') === 'PUBLISHED') {
          return location.origin + '/t/' + id + fragment
        }
      }
      throw new StoryError(t.failed)
    } catch (error) {
      if (error instanceof StoryError && error.message === t.expired) draft = undefined
      throw error
    }
  }
}

async function bounded(response: Response, limit: number) {
  const reader = response.body?.getReader()
  if (!reader) throw new Error()
  const chunks: Uint8Array<ArrayBuffer>[] = []
  let size = 0
  for (;;) {
    const { value, done } = await reader.read()
    if (done) break
    size += value.length
    if (size > limit) {
      await reader.cancel()
      throw new Error()
    }
    chunks.push(value.slice())
  }
  return new Blob(chunks)
}

export async function openStory(id: string, hash: string): Promise<Story> {
  if (!tagId.test(id)) throw new Error()
  const key = await importKeyFromFragment(hash)
  const path = '/tags/' + id
  const manifest = JSON.parse(await (await bounded(await request(path, 'GET'), 1024)).text())
  if (manifest.v !== 1) throw new Error()
  async function read(kind: Kind) {
    const length = manifest.bytes[kind]
    if (!Number.isInteger(length) || length < 29 || length > limits[kind]) throw new Error()
    const frame = await bounded(await request(path + '/blobs/' + kind, 'GET'), length)
    if (frame.size !== length) throw new Error()
    return decryptBlob(frame, key, blobAad(id, kind))
  }
  const meta = JSON.parse(await (await read('meta')).text())
  const { title, note, language, prompt, durationMs, audioType, photoType } = meta
  if (![title, note, language, prompt, audioType].every(s => typeof s === 'string') ||
    !Number.isInteger(durationMs) || durationMs < 0 || durationMs > maxMs ||
    !!manifest.bytes.photo !== !!photoType || (photoType && photoType !== 'image/jpeg')) throw new Error()
  if (!/^audio\/(mp4|webm|ogg)(;|$)/i.test(audioType) || !new Audio().canPlayType(audioType)) {
    throw new StoryError(t.unsupported)
  }
  const audio = new Blob([await read('audio')], { type: audioType })
  const photo = photoType ? new Blob([await read('photo')], { type: photoType }) : undefined
  return { title, note, language, prompt, durationMs, audio, photo }
}
