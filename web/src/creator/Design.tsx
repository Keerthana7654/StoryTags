import radio from '../assets/radio.webp'
import t from '../i18n/en.json'
import { useBlobUrl } from './media'

const paths = {
  lock: 'M5 10h14v11H5zM8 10V7a4 4 0 1 1 8 0v3m-4 5v2',
  camera: 'M3 7h4l2-3h6l2 3h4q1 0 1 2v9q0 2-2 2H4q-2 0-2-2V9q0-2 1-2ZM16 13a4 4 0 1 1-8 0 4 4 0 1 1 8 0',
  photo: 'M5 3h14q2 0 2 2v14q0 2-2 2H5q-2 0-2-2V5q0-2 2-2ZM3 17l5-5 4 4 4-5 5 5M11 8a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
  search: 'M17 10A7 7 0 1 1 3 10a7 7 0 1 1 14 0Zm-2 5 6 6',
  next: 'M4 12h16m-7-7 7 7-7 7',
  mic: 'M9 5a3 3 0 1 1 6 0v6a3 3 0 1 1-6 0ZM5 10v1a7 7 0 0 0 14 0v-1m-7 8v4m-3 0h6',
  sun: 'M18 12a6 6 0 1 1-12 0 6 6 0 1 1 12 0M12 1v2m0 18v2M1 12h2m18 0h2M4 4l2 2m12 12 2 2M4 20l2-2M18 6l2-2',
  heart: 'M12 21 3 12C-2 4 8 0 12 7c4-7 14-3 9 5Z',
  house: 'M2 11 12 3l10 8M5 9v12h14V9M10 21v-7h4v7',
  pause: 'M7 5v14M17 5v14',
  stop: 'M5 5h14v14H5z',
  play: 'M6 4l13 8-13 8Z',
  print: 'M6 8V3h12v5M6 17H3V8h18v9h-3M6 14h12v7H6zM17 11h1',
  download: 'M12 3v12m-5-5 5 5 5-5M4 15v5h16v-5',
  check: 'm4 12 5 5L20 6',
}

export function Icon({ name }: { name: keyof typeof paths }) {
  return <svg viewBox="0 0 24 24" className={'icon ' + name} aria-hidden="true"><path d={paths[name]} /></svg>
}

export function Header() {
  return <header><div className="wrap">
    <div className="brand">
      <svg width="39" height="42" viewBox="0 0 42 46" aria-hidden="true">
        <g transform="rotate(-13 21 23)"><path fill="#ad4827" d="M5 16 17 4q4-4 8 0l12 12v23q0 4-5 4H10q-5 0-5-4Z"/>
          <circle fill="#fff8ea" cx="21" cy="11" r="2.4"/>
          <path d="M11 26v3m5-7v11m5-15v18m5-13v9m5-6v3" fill="none" stroke="#fff8ea" strokeWidth="2.4" strokeLinecap="round"/>
        </g>
      </svg><h1>{t.appName}</h1>
    </div>
    <small className="seal"><Icon name="lock"/>{t.private}</small>
  </div></header>
}

export function Steps({ step }: { step: number }) {
  return <ol className="steps" aria-label={t.create}>{t.steps.map((name, i) =>
    <li key={name} aria-current={i === step ? 'step' : undefined} className={i < step ? 'done' : ''}>
      <span>{i < step ? <Icon name="check"/> : i + 1}</span>{name}
    </li>)}</ol>
}

export function Memory({ photo, title }: {photo?: Blob; title: string}) {
  const url = useBlobUrl(photo)
  return <figure className={'memory' + (photo ? '' : ' sample')}>
    <img src={url || radio} alt={photo ? t.photoAlt : t.exampleAlt}/>
    <figcaption dir="auto">{photo ? title || t.photo : t.example}</figcaption>
  </figure>
}
