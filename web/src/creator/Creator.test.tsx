// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, test, vi } from 'vitest'
import { App } from '../App'
import { languageCode, options } from './Details'
import { questions } from './Record'
import { capture, maxMs, pickType, type Take } from './recorder'

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

test('complete language search, custom labels and English fallback', () => {
  expect(options).toHaveLength(184)
  expect(languageCode('ಕನ್ನಡ')).toBe('kn')
  expect(languageCode('Arabic')).toBe('ar')
  expect(languageCode('Tulu')).toBe('Tulu')
  expect(questions('ar')[0]).toContain('ذكرى')
  expect(questions('zu')).toEqual(questions('en'))
  expect(questions('constructor')).toEqual(questions('en'))
})

test('details survive navigation and consent gates a nonempty custom question', () => {
  vi.spyOn(window, 'scrollTo').mockImplementation(() => {})
  render(<App/>)
  const title = 'أغنية جدتي'
  fireEvent.change(screen.getByLabelText('Story title'), { target: { value: title } })
  fireEvent.change(screen.getByLabelText('Story language'), { target: { value: 'kn' } })
  fireEvent.click(screen.getByRole('button', { name: 'Continue' }))
  expect(screen.getByText(questions('kn')[0])).toBeTruthy()
  const start = screen.getByRole('button', { name: 'Start recording' }) as HTMLButtonElement
  expect(start.disabled).toBe(true)
  fireEvent.click(screen.getByLabelText('Write my own'))
  fireEvent.click(screen.getByRole('checkbox'))
  expect(start.disabled).toBe(true)
  fireEvent.change(screen.getByLabelText('My question'), { target: { value: 'من غناها؟' } })
  expect(start.disabled).toBe(false)
  fireEvent.click(screen.getByRole('button', { name: 'Back' }))
  expect(screen.getByDisplayValue(title)).toBeTruthy()
})

test('picks a supported format or lets the recorder negotiate', () => {
  expect(pickType(() => true)).toBe('audio/webm;codecs=opus')
  expect(pickType(type => type.startsWith('audio/mp4'))).toBe('audio/mp4;codecs=mp4a.40.2')
  expect(pickType(type => type === 'audio/webm')).toBe('audio/webm')
  expect(pickType(() => false)).toBeUndefined()
})

function setup() {
  vi.useFakeTimers()
  vi.spyOn(document, 'hidden', 'get').mockReturnValue(false)
  const track = Object.assign(new EventTarget(), { stop: vi.fn(), muted: false })
  const stream = { getTracks: () => [track], getAudioTracks: () => [track] } as unknown as MediaStream
  const release = vi.fn().mockResolvedValue(undefined)
  const request = vi.fn().mockResolvedValue({ release })
  Object.defineProperty(navigator, 'wakeLock', { configurable: true, value: { request } })
  class Recorder {
    static isTypeSupported() { return true }
    mimeType = 'audio/webm'
    state = 'inactive'
    ondataavailable = (_event: { data: Blob }) => { void _event }
    onstop = () => {}
    start() { this.state = 'recording'; this.chunk('one') }
    pause() { this.state = 'paused' }
    resume() { this.state = 'recording'; this.chunk('two') }
    chunk(text: string) { this.ondataavailable({data: new Blob([text], { type: 'audio/webm' })}) }
    stop() { this.state = 'inactive'; this.chunk('last'); this.onstop() }
  }
  vi.stubGlobal('MediaRecorder', Recorder)
  const done = vi.fn<(take: Take) => void>()
  const update = vi.fn()
  const session = capture(stream, update, done)
  return { session, track, release, request, done, update }
}

test('ten active minutes exclude paused time and release the wake lock', async () => {
  const { session, track, release, request, done } = setup()
  await vi.advanceTimersByTimeAsync(1000)
  expect(request).toHaveBeenCalledWith('screen')
  session.pause()
  await vi.advanceTimersByTimeAsync(8000)
  expect(release).toHaveBeenCalledOnce()
  session.resume()
  await vi.advanceTimersByTimeAsync(maxMs - 1001)
  expect(done).not.toHaveBeenCalled()
  await vi.advanceTimersByTimeAsync(1)
  expect(done).toHaveBeenCalledOnce()
  const take = done.mock.calls[0][0]
  expect(take.durationMs).toBe(maxMs)
  expect(take.audio.size).toBe(10)
  expect(take.audio.type).toBe('audio/webm')
  expect(track.stop).toHaveBeenCalledOnce()
  expect(release).toHaveBeenCalledTimes(2)
})

test('mute pauses and disconnection preserves the first chunk and final data', () => {
  const { track, update, done } = setup()
  track.dispatchEvent(new Event('mute'))
  expect(update.mock.lastCall?.[0].paused).toBe(true)
  track.dispatchEvent(new Event('ended'))
  expect(done.mock.calls[0][0].audio.size).toBe(7)
  expect(done.mock.calls[0][0].notice).toContain('disconnected')
})
