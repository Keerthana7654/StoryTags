import { useEffect, useState } from 'react'

export function useBlobUrl(blob?: Blob) {
  const [url, setUrl] = useState('')
  useEffect(() => {
    if (!blob) return
    const next = URL.createObjectURL(blob)
    setUrl(next)
    return () => URL.revokeObjectURL(next)
  }, [blob])
  return blob ? url : ''
}

export async function photoFrom(file: File) {
  if (!/^image\/(jpeg|png|webp|heic|heif|avif|gif)$/i.test(file.type) || file.size > 32 * 1024 * 1024) {
    throw new Error()
  }
  const url = URL.createObjectURL(file)
  try {
    const image = new Image()
    image.src = url
    await image.decode()
    const ratio = Math.min(1, 1600 / Math.max(image.naturalWidth, image.naturalHeight))
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.round(image.naturalWidth * ratio))
    canvas.height = Math.max(1, Math.round(image.naturalHeight * ratio))
    const ctx = canvas.getContext('2d', { alpha: false })
    if (!ctx) throw new Error()
    ctx.fillStyle = 'white'
    ctx.fillRect(0, 0, canvas.width, canvas.height)
    ctx.drawImage(image, 0, 0, canvas.width, canvas.height)
    for (const quality of [0.88, 0.75, 0.6]) {
      const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/jpeg', quality))
      if (blob && blob.size && blob.type === 'image/jpeg' && blob.size + 28 <= 3 * 1024 * 1024) return blob
    }
    throw new Error()
  } finally {
    URL.revokeObjectURL(url)
  }
}
