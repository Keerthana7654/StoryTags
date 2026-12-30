import { useEffect, useRef, useState } from 'react'
import t from './i18n/en.json'
import { Header, Icon, Memory, Steps } from './creator/Design'
import { DetailsForm, languageName, type Info } from './creator/Details'
import { RecordStep } from './creator/Record'
import { formatTime, maxAudio, type Take } from './creator/recorder'
import { useBlobUrl } from './creator/media'
import { publication, StoryError } from './creator/story'
import { Published } from './creator/Published'
import { Viewer } from './creator/Viewer'
import './creator/story.css'

type Recording = Take & { prompt: string }
type Step = 'details' | 'record' | 'review' | 'published'

function Creator() {
  const [step, setStep] = useState<Step>('details')
  const [info, setInfo] = useState<Info>({ title: '', language: 'en' })
  const [take, setTake] = useState<Recording>()
  const [note, setNote] = useState('')
  const [progress, setProgress] = useState('')
  const [error, setError] = useState('')
  const [link, setLink] = useState('')
  const attempt = useRef<ReturnType<typeof publication> | undefined>(undefined)
  const main = useRef<HTMLDivElement>(null)
  const url = useBlobUrl(take?.audio)

  useEffect(() => {
    if (!take && step !== 'record') return
    const warn = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = true }
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [step, take])

  function go(next: Step) {
    setError('')
    setStep(next)
    main.current?.focus()
    window.scrollTo(0, 0)
  }

  async function publish() {
    if (!take || progress) return
    setError('')
    attempt.current ??= publication({ ...info, note, prompt: take.prompt, audio: take.audio, durationMs: take.durationMs })
    try {
      const result = await attempt.current(setProgress)
      setLink(result)
      attempt.current = undefined
      setTake(undefined)
      setInfo({ title: info.title, language: info.language })
      go('published')
    } catch (e) {
      setError(e instanceof StoryError ? e.message : t.failed)
    } finally {
      setProgress('')
    }
  }
  const tooLarge = take && take.audio.size > maxAudio
  return <div ref={main} tabIndex={-1}>
    {step !== 'published' && <Steps step={['details', 'record', 'review'].indexOf(step)}/>}
    {step === 'details' && <DetailsForm initial={info} edit={!!take} next={details => {
      setInfo(details)
      attempt.current = undefined
      go(take ? 'review' : 'record')
    }}/>}
    {step === 'record' && <RecordStep language={info.language} initial={take?.prompt ?? ''} previous={!!take}
      back={() => go(take ? 'review' : 'details')} save={(result, prompt) => {
        attempt.current = undefined
        setTake({ ...result, prompt })
        go('review')
      }}/>}
    {step === 'review' && take && <div className="split review">
      <div className="stack">
        <h2>{t.review}</h2>
        <h3 dir="auto">{info.title}</h3>
        <small><bdi>{languageName(info.language)}</bdi> · {formatTime(take.durationMs)}</small>
        {take.notice && <p role="status">{take.notice}</p>}
        {url && <audio controls src={url} aria-label={t.playback} onError={() => setError(t.unsupported)}/>}
        <div className="actions">
          <button disabled={!!progress} onClick={() => go('details')}>{t.edit}</button>
          <button disabled={!!progress} onClick={() => go('record')}><Icon name="mic"/>{t.rerecord}</button>
        </div>
        <label>{t.notes} <span>{t.optional}</span>
          <textarea dir="auto" rows={3} value={note} maxLength={2000} disabled={!!progress}
            onChange={e => { attempt.current = undefined; setNote(e.target.value); setError('') }}/>
        </label>
        <p className="notice"><Icon name="lock"/>{t.explain}</p>
        {(tooLarge || error) && <p role="alert">{tooLarge ? t.oversize : error}</p>}
        {(take.notice || tooLarge || error) && <a href={url} download={'StoryTags.' +
          (take.audio.type.includes('mp4') ? 'm4a' : take.audio.type.includes('ogg') ? 'ogg' : 'webm')}>{t.saveTake}</a>}
        {progress && <p role="status">{progress}</p>}
        <button className="primary" disabled={!!progress || tooLarge} onClick={publish}>
          {error ? t.retry : t.publish}<Icon name="next"/>
        </button>
      </div>
      {info.photo ? <Memory photo={info.photo} title={info.title}/> :
        <aside className="question"><p className="eyebrow"><Icon name="mic"/>{t.prompt}</p>
          <h2 dir="auto">{take.prompt || t.free}</h2></aside>}
    </div>}
    {step === 'published' && <Published title={info.title} link={link}/>}
  </div>
}

export function App() {
  const path = typeof location === 'undefined' ? '/' : location.pathname
  return <>
    <Header/>
    <main className="wrap">
      {path.startsWith('/t/') ? <Viewer id={path.slice(3)}/> : <Creator/>}
    </main>
  </>
}
