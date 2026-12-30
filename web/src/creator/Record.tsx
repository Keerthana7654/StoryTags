import { useEffect, useRef, useState } from 'react'
import prompts from '../content/prompts.json'
import t from '../i18n/en.json'
import { Icon } from './Design'
import { capture, formatTime, maxMs, type Live, type Take } from './recorder'

export function questions(language: string) {
  return Object.hasOwn(prompts, language) ? prompts[language as keyof typeof prompts].questions : prompts.en.questions
}
type Props = {
  language: string
  initial: string
  back: () => void
  previous: boolean
  save: (take: Take, prompt: string) => void
}
export function RecordStep({ language, initial, back, previous, save }: Props) {
  const cards = questions(language)
  const [choice, setChoice] = useState(initial ? cards.includes(initial) ? cards.indexOf(initial) : -1 : previous ? -2 : 0)
  const [custom, setCustom] = useState(initial && !cards.includes(initial) ? initial : '')
  const prompt = choice === -1 ? custom.trim() : cards[choice] ?? ''
  const [consent, setConsent] = useState(false)
  const [error, setError] = useState('')
  const [waiting, setWaiting] = useState(false)
  const [live, setLive] = useState<Live>()
  const session = useRef<ReturnType<typeof capture> | undefined>(undefined)
  const request = useRef(0)
  useEffect(() => () => {
    request.current++
    session.current?.dispose()
  }, [])

  async function begin() {
    if (!consent || waiting || session.current) return
    if (!navigator.mediaDevices?.getUserMedia || !window.MediaRecorder || !window.isSecureContext) {
      return setError(t.unavailable)
    }
    const current = ++request.current
    setWaiting(true)
    setError('')
    let stream: MediaStream | undefined
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: true })
      if (current !== request.current) return stream.getTracks().forEach(track => track.stop())
      session.current = capture(stream, setLive, take => {
        session.current = undefined
        if (!take.audio.size || !take.audio.type) {
          setLive(undefined)
          setError(t.empty)
        } else save(take, prompt)
      })
      window.scrollTo(0, 0)
    } catch (e) {
      stream?.getTracks().forEach(track => track.stop())
      setError(e instanceof DOMException && e.name === 'NotAllowedError' ? t.denied : t.noMic)
    } finally {
      if (request.current === current) setWaiting(false)
    }
  }

  if (live) return <div className="split studio">
    <section className="question">
      <p className="eyebrow"><Icon name="mic"/>{t.prompt}</p>
      <h2 dir="auto">{prompt || t.free}</h2>
    </section>
    <section className="recorder">
      <p className="eyebrow" role="status">{live.stopping ? t.finishing : live.paused ? t.paused : t.recording}</p>
      <div className="timer" dir="ltr">{formatTime(live.elapsed)} <small>/ {formatTime(maxMs)}</small></div>
      {live.level === undefined ? <small>{t.noMeter}</small> :
        <div role="meter" aria-label={t.meter} aria-valuemin={0} aria-valuemax={100}
          aria-valuenow={Math.round(live.level * 100)} className="meter">
          {Array.from({ length: 32 }, (_, i) => <i key={i} className={i / 32 < live.level! ? 'on' : ''}/>)}
        </div>}
      {live.notice && <p role="status" className="notice">{live.notice}</p>}
      <div className="row">
        <button className="secondary" disabled={live.stopping}
          onClick={() => live.paused ? session.current?.resume() : session.current?.pause()}>
          <Icon name={live.paused ? 'mic' : 'pause'}/>{live.paused ? t.resume : t.pause}
        </button>
        <button className="primary" disabled={live.stopping} onClick={() => session.current?.finish()}>
          <Icon name="stop"/>{t.finish}
        </button>
      </div>
      <p className="tip">{t.warning}</p>
    </section>
  </div>

  return <>
    <h2>{t.questions}</h2><p className="intro">{t.pick}</p>
    <fieldset disabled={waiting}>
      <legend className="sr">{t.prompt}</legend>
      <div className="cards">{cards.map((card, i) =>
        <label className="card" key={card}>
          <span><Icon name={(['sun', 'heart', 'house'] as const)[i]}/>
            <input type="radio" name="prompt" checked={i === choice} onChange={() => setChoice(i)}/>
          </span><bdi>{card}</bdi>
        </label>)}
      </div>
      <div className="alternatives">
        <label><input name="prompt" type="radio" checked={choice === -1} onChange={() => setChoice(-1)}/>{t.custom}</label>
        <label><input name="prompt" type="radio" checked={choice === -2} onChange={() => setChoice(-2)}/>{t.none}</label>
      </div>
      {choice === -1 && <label>{t.question}<textarea dir="auto" rows={2} maxLength={500}
        value={custom} onChange={e => setCustom(e.target.value)}/></label>}
      <div className="consent">
        <p>{t.consentNotice}</p>
        <label><input type="checkbox" checked={consent} onChange={e => setConsent(e.target.checked)}/>{t.consent}</label>
      </div>
    </fieldset>
    {error && <p role="alert">{error}</p>}
    <div className="actions">
      <button onClick={back}>{previous ? t.previous : t.back}</button>
      <button className="primary" disabled={!consent || waiting || (choice === -1 && !prompt)} onClick={begin}>
        <Icon name="mic"/>{waiting ? t.requesting : t.record}
      </button>
    </div>
  </>
}
