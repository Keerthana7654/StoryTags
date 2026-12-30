import { useState } from 'react'
import languages from '../content/languages.json'
import t from '../i18n/en.json'
import { Icon, Memory } from './Design'
import { photoFrom } from './media'

const names = typeof Intl.DisplayNames === 'function' ? new Intl.DisplayNames(['en'], { type: 'language' }) : null
export const options = Object.entries(languages).map(([code, { native, english }]) => {
  const name = names?.of(code) || english
  const label = [name, native, code].filter((v, i, list) => list.indexOf(v) === i).join(' · ')
  return { code, label, terms: [name, native, code, english].map(s => s.toLowerCase()) }
}).sort((a, b) => a.label.localeCompare(b.label, 'en'))

export const languageName = (code: string) => options.find(item => item.code === code)?.label ?? code
export function languageCode(text: string) {
  const term = text.trim().toLowerCase()
  return options.find(item => item.label.toLowerCase() === term || item.terms.includes(term))?.code ?? text.trim()
}

function Language({ value, change }: { value: string; change: (s: string) => void }) {
  const [open, setOpen] = useState(false)
  const term = value.trim().toLowerCase()
  const matches = options.filter(item => item.terms.some(name => name.includes(term)) || item.label.toLowerCase() === term)
  const listed = matches.some(item => item.label === value)
  return <div className="languages" onBlur={e => {
    if (!e.currentTarget.contains(e.relatedTarget)) setOpen(false)
  }} onKeyDown={e => { if (e.key === 'Escape') setOpen(false) }}>
    <div className="searchbox"><Icon name="search"/>
      <input type="search" id="language" dir="auto" autoComplete="off" maxLength={100}
        placeholder={t.search} aria-describedby="hint" value={value}
        onFocus={e => { e.currentTarget.select(); setOpen(true) }}
        onClick={() => setOpen(true)}
        onChange={e => { change(e.target.value); setOpen(true) }}/>
    </div>
    {open && <div className="options" onMouseDown={e => e.preventDefault()}>
      {term && !listed && languageCode(value) === value.trim() && !matches.length &&
        <button type="button" onClick={() => setOpen(false)}>{t.customLanguage} <bdi>{value}</bdi></button>}
      {(listed ? options : matches).map(item => <button type="button" key={item.code} dir="auto"
        onClick={() => { change(item.label); setOpen(false) }}>{item.label}</button>)}
    </div>}
  </div>
}

export type Info = { title: string; language: string; photo?: Blob }
export function DetailsForm({ initial, next, edit }: { initial: Info; next: (v: Info) => void; edit: boolean }) {
  const [title, setTitle] = useState(initial.title)
  const [language, setLanguage] = useState(languageName(initial.language))
  const [photo, setPhoto] = useState(initial.photo)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function prepare(file: File) {
    setBusy(true)
    setError('')
    try { setPhoto(await photoFrom(file)) }
    catch { setError(t.badPhoto) }
    finally { setBusy(false) }
  }

  return <div className="split details">
    <div>
      <h2>{edit ? t.edit : t.start}</h2>
      <p className="intro">{t.intro}</p>
      <form className="stack" onSubmit={e => {
        e.preventDefault()
        if (busy) return
        if (!title.trim() || !language.trim()) return setError(t.required)
        next({ title: title.trim(), language: languageCode(language), photo })
      }}>
        <label htmlFor="title">{t.title}</label>
        <input type="text" id="title" placeholder={t.titleExample} value={title} dir="auto" maxLength={160}
          onChange={e => setTitle(e.target.value)} required/>
        <label htmlFor="language">{t.language}</label>
        <Language value={language} change={setLanguage}/>
        <small id="hint">{t.hint}</small>
        <fieldset><legend>{t.photo} <span>{t.optional}</span></legend>
          <div className="row">
            {(['camera', 'photo'] as const).map(kind =>
              <label className="file secondary" key={kind}><Icon name={kind}/>{kind === 'camera' ? t.take : t.choose}
                <input type="file" accept="image/*" capture={kind === 'camera' ? 'environment' : undefined}
                  disabled={busy} onChange={e => {
                    const file = e.target.files?.[0]
                    if (file) void prepare(file)
                    e.target.value = ''
                  }}/>
              </label>)}
          </div>
          {busy && <p role="status">{t.resize}</p>}
          {photo && <button type="button" className="remove" onClick={() => setPhoto(undefined)} disabled={busy}>{t.remove}</button>}
        </fieldset>
        {error && <p role="alert">{error}</p>}
        <button className="primary" disabled={busy}>{t.next}<Icon name="next"/></button>
      </form>
    </div>
    <Memory photo={photo} title={title}/>
  </div>
}
