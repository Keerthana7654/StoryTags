import { useEffect, useRef, useState } from 'react'
import t from '../i18n/en.json'
import { Icon, Memory } from './Design'
import { useBlobUrl } from './media'
import { openStory, StoryError, type Story } from './story'

export function Viewer({ id }: { id: string }) {
  const [story, setStory] = useState<Story>()
  const [error, setError] = useState('')
  const [playing, setPlaying] = useState(false)
  const [ended, setEnded] = useState(false)
  const audio = useRef<HTMLAudioElement>(null)
  const url = useBlobUrl(story?.audio)
  useEffect(() => {
    let active = true
    openStory(id, location.hash).then(data => { if (active) setStory(data) }, e => {
      if (active) setError(e instanceof StoryError && e.message === t.unsupported ? t.unsupported : t.badLink)
    })
    return () => { active = false }
  }, [id])
  if (error) return <p role="alert">{error}</p>
  if (!story || !url) return <p role="status">{t.loading}</p>
  return <div className={'viewer ' + (story.photo ? 'split' : '')}>
    {story.photo && <Memory photo={story.photo} title={story.title}/>}
    <div className="stack">
      <h2 dir="auto">{story.title}</h2><p dir="auto">{story.note}</p>
      <audio src={url} ref={audio} onError={() => setError(t.unsupported)}
        onPlay={() => setPlaying(true)} onPause={() => setPlaying(false)} onEnded={() => setEnded(true)}/>
      <button className="primary" onClick={() => {
        if (playing) audio.current?.pause()
        else void audio.current?.play().catch(() => setError(t.unsupported))
      }}><Icon name={playing ? 'pause' : 'play'}/>{playing ? t.pause : ended ? t.replay : t.play}</button>
    </div>
  </div>
}
