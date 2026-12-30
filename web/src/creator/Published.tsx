import { useEffect, useRef, useState } from 'react'
import t from '../i18n/en.json'
import { Icon } from './Design'
import { useBlobUrl } from './media'

async function stickers(link: string, title: string) {
  const QRCode = (await import('qrcode')).default
  const qr = await QRCode.toDataURL(link, { width: 768, margin: 4, errorCorrectionLevel: 'M' })
  const image = new Image()
  image.src = qr
  await image.decode()
  const canvas = document.createElement('canvas')
  canvas.width = 840
  canvas.height = 960
  const ctx = canvas.getContext('2d')
  if (!ctx) throw new Error()
  ctx.fillStyle = 'white'
  ctx.fillRect(0, 0, canvas.width, canvas.height)
  ctx.strokeStyle = '#788375'
  ctx.lineWidth = 2
  ctx.strokeRect(1, 1, canvas.width - 2, canvas.height - 2)
  ctx.drawImage(image, 36, 12)
  ctx.fillStyle = '#183f34'
  ctx.textAlign = 'center'
  ctx.font = 'bold 52px Georgia, serif'
  canvas.dir = 'auto'
  canvas.textContent = title
  ctx.fillText(title, 420, 820, 760)
  ctx.font = '38px sans-serif'
  ctx.fillText(t.scan, 420, 900)
  const { PDFDocument, PageSizes } = await import('pdf-lib')
  const pdf = await PDFDocument.create()
  const page = pdf.addPage(PageSizes.A4)
  const sticker = await pdf.embedPng(canvas.toDataURL())
  for (const x of [52, 333]) {
    for (const y of [42, 300, 558]) {
      page.drawImage(sticker, { x, y, width: 210, height: 240 })
    }
  }
  return { qr, pdf: new Blob([new Uint8Array(await pdf.save())], {type: 'application/pdf'}) }
}

export function Published({ title, link }: { title: string; link: string }) {
  const [art, setArt] = useState<Awaited<ReturnType<typeof stickers>>>()
  const [failed, setFailed] = useState(false)
  const [status, setStatus] = useState('')
  const share = useRef<HTMLTextAreaElement>(null)
  const url = useBlobUrl(art?.pdf)
  useEffect(() => {
    let active = true
    stickers(link, title).then(data => { if (active) setArt(data) }, () => { if (active) setFailed(true) })
    return () => { active = false }
  }, [link, title])
  async function copy() {
    try {
      await navigator.clipboard.writeText(link)
      setStatus(t.copied)
    } catch {
      share.current?.select()
      setStatus(t.manual)
    }
  }
  return <div className="split published">
    <div>
      <p className="eyebrow"><Icon name="check"/>{t.published}</p>
      <h2>{t.ready}</h2><p className="intro">{t.shareHint}</p>
      <label>{t.link}<textarea dir="ltr" readOnly ref={share} value={link} spellCheck={false} rows={3}/></label>
      <div className="row">
        <button className="secondary" onClick={copy}>{t.copy}</button>
        {typeof navigator.share === 'function' &&
          <button className="secondary" onClick={() => navigator.share({url: link}).catch(error => {
            if (error.name !== 'AbortError') setStatus(t.manual)
          })}>{t.share}</button>}
      </div>
      <p role="status">{status}</p>
      <p className="notice"><Icon name="lock"/>{t.trust}</p>
      {url && <div className="row">
        <a className="primary" href={url} download="StoryTags.pdf"><Icon name="download"/>{t.download}</a>
        <button className="secondary" onClick={() => window.print()}><Icon name="print"/>{t.print}</button>
      </div>}
      <div className="actions"><a href={link}>{t.open}<Icon name="next"/></a><a href="/">{t.again}</a></div>
    </div>
    <div className="paper">
      {art ? Array.from({length: 6}, (_, i) =>
        <figure className="sticker" key={i}>
          <img src={art.qr} alt={t.qrAlt}/><figcaption dir="auto">{title}</figcaption>
          <p>{t.scan}</p>
        </figure>) : <p role={failed ? 'alert' : 'status'}>{failed ? t.artError : t.artLoading}</p>}
    </div>
  </div>
}
