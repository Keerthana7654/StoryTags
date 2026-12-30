import t from '../i18n/en.json'

export const maxMs = 600_000
export const maxAudio = 10 * 1024 * 1024 - 28
export type Take = { audio: Blob; durationMs: number; notice: string }
export type Live = { elapsed: number; paused: boolean; level?: number; notice: string; stopping: boolean }

export function formatTime(ms: number) {
  return [Math.floor(ms / 60000), Math.floor(ms / 1000) % 60].map(n => String(n).padStart(2, '0')).join(':')
}

export function pickType(supported: (type: string) => boolean) {
  return ['audio/mp4;codecs=mp4a.40.2', 'audio/webm;codecs=opus', 'audio/mp4', 'audio/webm',
    'audio/ogg;codecs=opus', 'audio/ogg'].find(supported)
}

function recorderFor(stream: MediaStream) {
  const mimeType = pickType(type => MediaRecorder.isTypeSupported?.(type))
  try {
    return new MediaRecorder(stream, { mimeType, audioBitsPerSecond: 96000 })
  } catch {
    return new MediaRecorder(stream, { audioBitsPerSecond: 96000 })
  }
}

function meter(stream: MediaStream) {
  if (!window.AudioContext) return
  let context: AudioContext | undefined
  try {
    context = new AudioContext()
    const analyser = context.createAnalyser()
    analyser.fftSize = 1024
    context.createMediaStreamSource(stream).connect(analyser)
    const samples = new Float32Array(analyser.fftSize)
    const audio = context
    void audio.resume().catch(() => {})
    return {
      read() {
        if (audio.state !== 'running') return
        analyser.getFloatTimeDomainData(samples)
        const rms = Math.sqrt(samples.reduce((sum, v) => sum + v * v, 0) / samples.length)
        return Math.min(1, rms * 5)
      },
      close() { void audio.close().catch(() => {}) },
    }
  } catch {
    void context?.close().catch(() => {})
  }
}

// Each take owns its tracks, timers and chunks, including the final dataavailable event.
export function capture(stream: MediaStream, update: (s: Live) => void, done: (take: Take) => void) {
  const recorder = recorderFor(stream)
  const track = stream.getAudioTracks()[0]
  const chunks: Blob[] = []
  let bytes = 0
  let elapsed = 0
  let start = performance.now()
  let paused = false
  let stopping = false
  let disposed = false
  let notice = ''
  let deadline = 0
  let interval = 0
  let lock: WakeLockSentinel | undefined
  let locked = false
  const levels = meter(stream)
  const activeMs = () => Math.min(maxMs, elapsed + (paused || stopping ? 0 : performance.now() - start))
  function render() {
    update({ elapsed: activeMs(), paused, stopping, notice, level: paused ? 0 : levels?.read() })
  }
  function release() {
    void lock?.release().catch(() => {})
    lock = undefined
  }
  async function stayAwake() {
    if (!navigator.wakeLock || locked || (lock && !lock.released)) return
    locked = true
    try {
      lock = await navigator.wakeLock.request('screen')
      if (disposed || paused || stopping) release()
    } catch {
      // Power saving or a background tab may prevent a lock. Keep the warning visible.
    } finally {
      locked = false
    }
  }
  function schedule() {
    deadline = window.setTimeout(() => finish(t.limit), maxMs - elapsed)
    void stayAwake()
  }
  function finish(reason = '') {
    if (stopping || disposed) return
    elapsed = activeMs()
    stopping = true
    notice = reason
    clearTimeout(deadline)
    if (recorder.state !== 'inactive') recorder.stop()
    render()
  }
  function pause(reason = '') {
    if (disposed || stopping || paused || recorder.state !== 'recording') return
    elapsed = activeMs()
    if (elapsed >= maxMs) return finish(t.limit)
    recorder.pause()
    paused = true
    notice = reason
    clearTimeout(deadline)
    release()
    render()
  }
  function resume() {
    if (stopping || !paused || recorder.state !== 'paused') return
    if (track.muted || document.hidden) {
      notice = t.muted
      return render()
    }
    recorder.resume()
    paused = false
    notice = ''
    start = performance.now()
    schedule()
    render()
  }
  const interrupt = () => pause(t.interrupted)
  const ended = () => finish(t.ended)
  function visibility() {
    if (document.hidden) interrupt()
    else if (!paused && !stopping) void stayAwake()
  }
  function dispose() {
    if (disposed) return
    disposed = true
    clearTimeout(deadline)
    clearInterval(interval)
    document.removeEventListener('visibilitychange', visibility)
    track.removeEventListener('mute', interrupt)
    track.removeEventListener('ended', ended)
    if (recorder.state !== 'inactive') recorder.stop()
    stream.getTracks().forEach(item => item.stop())
    levels?.close()
    release()
  }
  recorder.ondataavailable = ({ data }) => {
    if (disposed || !data.size) return
    chunks.push(data)
    bytes += data.size
    if (bytes >= maxAudio - 128 * 1024) finish(t.sizeStop)
  }
  recorder.onerror = ended
  recorder.onstop = () => {
    if (disposed) return
    const durationMs = Math.round(activeMs())
    const type = chunks[0]?.type || recorder.mimeType
    const audio = new Blob(chunks, { type })
    dispose()
    done({ audio, durationMs, notice: stopping ? notice : t.ended })
  }
  try {
    recorder.start(1000)
    start = performance.now()
    track.addEventListener('mute', interrupt)
    track.addEventListener('ended', ended)
    document.addEventListener('visibilitychange', visibility)
    schedule()
    interval = window.setInterval(() => {
      if (activeMs() >= maxMs) finish(t.limit)
      else if (!paused && !stopping) render()
    }, 100)
    if (track.readyState === 'ended') ended()
    else if (document.hidden || track.muted) interrupt()
    render()
  } catch (error) {
    dispose()
    throw error
  }
  return { pause, resume, finish, dispose }
}
