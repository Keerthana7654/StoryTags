const algorithm = { name: 'AES-GCM', length: 256 } as const
const ivBytes = 12
const tagBits = 128
const encoder = new TextEncoder()

export function generateKey(): Promise<CryptoKey> {
  return crypto.subtle.generateKey(algorithm, true, ['encrypt', 'decrypt'])
}

function checkKey(key: CryptoKey) {
  const { name, length } = key.algorithm as AesKeyAlgorithm
  if (name !== algorithm.name || length !== algorithm.length) {
    throw new TypeError('Expected an AES-256-GCM key')
  }
}

function base64url(bytes: Uint8Array): string {
  return btoa(String.fromCharCode(...bytes))
    .replaceAll('+', '-').replaceAll('/', '_').replace(/=+$/, '')
}

/** Returns the entire hash, suitable for URL.hash. Never include it in a request. */
export async function exportKeyToFragment(key: CryptoKey): Promise<string> {
  checkKey(key)
  const raw = new Uint8Array(await crypto.subtle.exportKey('raw', key))
  try {
    return '#k=' + base64url(raw)
  } finally {
    raw.fill(0)
  }
}

export async function importKeyFromFragment(fragment: string): Promise<CryptoKey> {
  if (typeof fragment !== 'string' || !/^#k=[A-Za-z0-9_-]{43}$/.test(fragment)) {
    throw new TypeError('Invalid key fragment')
  }
  const value = fragment.slice(3)
  const binary = atob(value.replaceAll('-', '+').replaceAll('_', '/') + '=')
  const raw = Uint8Array.from(binary, char => char.charCodeAt(0))
  try {
    // atob accepts aliases with nonzero unused bits in the last character.
    if (base64url(raw) !== value) throw new TypeError('Invalid key fragment')
    return await crypto.subtle.importKey('raw', raw, algorithm, false, ['decrypt'])
  } finally {
    raw.fill(0)
  }
}

export function blobAad(tagId: string, kind: 'meta' | 'audio' | 'photo'): string {
  return tagId + ':' + kind
}

function parameters(key: CryptoKey, aad: string, iv: Uint8Array<ArrayBuffer>): AesGcmParams {
  checkKey(key)
  if (typeof aad !== 'string' || !/^[A-Za-z0-9_-]+:(meta|audio|photo)$/.test(aad)) {
    throw new TypeError('Invalid blob context')
  }
  return { name: algorithm.name, iv, additionalData: encoder.encode(aad), tagLength: tagBits }
}

/** The binary format is IV || ciphertext || authentication tag. */
export async function encryptBlob(plaintext: Blob, key: CryptoKey, aad: string): Promise<Blob> {
  const iv = crypto.getRandomValues(new Uint8Array(ivBytes))
  const params = parameters(key, aad, iv)
  const sealed = await crypto.subtle.encrypt(params, key, await plaintext.arrayBuffer())
  return new Blob([iv, sealed], { type: 'application/octet-stream' })
}

export async function decryptBlob(ciphertext: Blob, key: CryptoKey, aad: string): Promise<Blob> {
  if (ciphertext.size < ivBytes + tagBits / 8) throw new TypeError('Truncated encrypted blob')
  const frame = await ciphertext.arrayBuffer()
  const params = parameters(key, aad, new Uint8Array(frame, 0, ivBytes))
  const plaintext = await crypto.subtle.decrypt(params, key, new Uint8Array(frame, ivBytes))
  return new Blob([plaintext])
}

export function newOwnerToken() {
  return base64url(crypto.getRandomValues(new Uint8Array(32)))
}

export async function ownerDigest(token: string) {
  if (!/^[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]$/.test(token)) throw new TypeError('Invalid owner token')
  const raw = Uint8Array.from(atob(token.replaceAll('-', '+').replaceAll('_', '/') + '='), c => c.charCodeAt(0))
  try {
    return base64url(new Uint8Array(await crypto.subtle.digest('SHA-256', raw)))
  } finally {
    raw.fill(0)
  }
}
