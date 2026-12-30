import { readFile } from 'node:fs/promises'
import { inflateSync } from 'node:zlib'
import { PDFDocument, PDFArray, PDFRawStream } from 'pdf-lib'
import { expect, test, type Page } from '@playwright/test'

const id = '5ac380a7-7d04-4b9c-92a0-d7e32d49981a'
const title = 'راديو جدّي ١٩٨٥'
const note = 'A family memory · ಮಳೆ'

async function fits(page: Page) {
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
}

test('record, recover, publish ciphertext, print and listen in a fresh browser', async ({ page, browser }, info) => {
  test.setTimeout(65000)
  const tap = async (name: string) => {
    const button = page.getByRole('button', { name, exact: true })
    if (info.project.use.hasTouch) await button.tap()
    else await button.click()
  }
  const base = '/api/v1'
  const frames = new Map<string, Buffer>()
  let creates = 0
  let uploads = 0
  let unsafe = false
  let failOnce = true
  let digest = ''
  const serve = async (client: Page) => {
    await client.route('**/api/v1/**', async route => {
      const request = route.request()
      const url = new URL(request.url())
      const path = url.pathname.slice(base.length)
      const body = request.postDataBuffer() ?? Buffer.alloc(0)
      const auth = request.headers().authorization
      if (url.search || url.hash || body.includes(title) || body.includes(note) || body.includes('#k=') ||
          body.includes('audioType') || body.includes('image/jpeg') || !!request.headers().referer) unsafe = true
      if (path === '/owners') {
        digest = request.postDataJSON().ownerDigest
        if (auth || !/^[\w-]{43}$/.test(digest)) unsafe = true
        return route.fulfill({ status: 201 })
      }
      if (request.method() === 'GET') {
        if (auth) unsafe = true
        if (path === '/tags/' + id) {
          const bytes = Object.fromEntries([...frames].map(([k, frame]) => [k, frame.length]))
          return route.fulfill({ json: { v: 1, bytes } })
        }
        const frame = frames.get(path.split('/').pop()!)
        return route.fulfill({ status: frame ? 200 : 404, body: frame, contentType: 'application/octet-stream' })
      }
      if (!auth?.startsWith('Bearer ') || auth.endsWith(digest)) unsafe = true
      if (path === '/tags') {
        creates++
        if (Object.keys(request.postDataJSON()).join() !== 'photo' || !request.postDataJSON().photo) unsafe = true
        return route.fulfill({ status: 201, json: { id, state: 'DRAFT' } })
      }
      if (!path.startsWith('/tags/' + id + '/blobs/') || request.method() !== 'PUT' ||
          request.headers()['content-type'] !== 'application/octet-stream' || body.length < 29) unsafe = true
      const kind = path.split('/').pop()!
      if (frames.has(kind) && !frames.get(kind)?.equals(body)) unsafe = true
      frames.set(kind, body)
      uploads++
      if (kind === 'meta' && failOnce) {
        failOnce = false
        return route.abort()
      }
      return route.fulfill({ status: 204, headers: { 'StoryTags-State': frames.size === 3 ? 'PUBLISHED' : 'DRAFT' } })
    })
  }
  await serve(page)
  await page.goto('/')
  await fits(page)
  await page.getByLabel('Story title').fill(title)
  await page.getByLabel('Story language').fill('العربية')
  await page.getByRole('button', { name: /العربية/ }).click()
  const image = await page.evaluate(() => {
    const canvas = document.createElement('canvas')
    canvas.width = 2400
    canvas.height = 1200
    return canvas.toDataURL().split(',')[1]
  })
  await expect(page.getByLabel('Take photo')).toHaveAttribute('capture', 'environment')
  await page.getByLabel(info.project.use.hasTouch ? 'Take photo' : 'Choose photo')
    .setInputFiles({ name: 'example.png', mimeType: 'image/png', buffer: Buffer.from(image, 'base64') })
  await expect(page.getByText('Remove photo')).toBeVisible()
  await tap('Continue')
  await fits(page)
  await expect(page.getByText(/ما أول ذكرى/)).toBeVisible()
  await expect(page.getByRole('button', { name: 'Start recording' })).toBeDisabled()
  await page.getByRole('checkbox').check()
  await tap('Start recording')
  await expect(page.getByRole('meter')).toBeVisible()
  await fits(page)
  await expect(page.getByText('00:01', {exact: false})).toBeVisible()
  await tap('Pause')
  await tap('Resume')
  await tap('Finish')
  await tap('Re-record')
  await page.getByRole('checkbox').check()
  await tap('Start recording')
  await expect(page.getByText('00:01', {exact: false})).toBeVisible()
  await page.evaluate(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, value: true })
    document.dispatchEvent(new Event('visibilitychange'))
    Object.defineProperty(document, 'hidden', { configurable: true, value: false })
    document.dispatchEvent(new Event('visibilitychange'))
  })
  await expect(page.getByText(/paused after an interruption/)).toBeVisible()
  await tap('Resume')
  await expect(page.getByText('00:02', {exact: false})).toBeVisible()
  await tap('Finish')
  await fits(page)
  await page.getByLabel(/Story note/).fill(note)
  expect(uploads).toBe(0)
  await tap('Publish story')
  await expect(page.getByRole('alert')).toContainText('Publishing stopped')
  await tap('Retry publishing')
  await expect(page.getByRole('heading', { name: 'Your story is ready' })).toBeVisible()
  expect(creates).toBe(1)
  expect(uploads).toBe(4)
  expect([...frames.keys()].sort()).toEqual(['audio', 'meta', 'photo'])
  await fits(page)
  await expect(page.getByRole('img', { name: 'Story QR code' })).toBeVisible()
  const file = page.waitForEvent('download')
  await page.getByRole('link', { name: 'Download PDF' }).click()
  const pdf = await file
  expect(pdf.suggestedFilename()).toBe('StoryTags.pdf')
  expect(await pdf.failure()).toBeNull()
  const sheet = await PDFDocument.load(await readFile(await pdf.path()))
  expect(sheet.getPageCount()).toBe(1)
  const contents = sheet.getPage(0).node.Contents()
  if (!(contents instanceof PDFArray)) throw new Error('Missing sticker sheet content')
  const operators = contents.asArray().map(ref => {
    const stream = sheet.context.lookup(ref)
    if (!(stream instanceof PDFRawStream)) throw new Error('Missing PDF drawing stream')
    return inflateSync(stream.getContents()).toString('ascii')
  }).join('\n')
  // A filled PDF rectangle after drawing an image would hide the QR code.
  expect(operators.match(/\bDo\b/g)).toHaveLength(6)
  expect(operators).not.toMatch(/\b(?:f|F|B|b)\*?\s/)
  await page.evaluate(() => { window.print = () => document.body.setAttribute('data-print', 'called') })
  await tap('Print stickers')
  await expect(page.locator('body')).toHaveAttribute('data-print', 'called')
  const link = new URL(await page.getByLabel('Story link').inputValue())
  expect(link.pathname).toBe('/t/' + id)
  expect(/^#k=[\w-]{43}$/.test(link.hash)).toBe(true)
  expect(link.search).toBe('')
  const viewer = await browser.newContext({
    viewport: page.viewportSize(), hasTouch: info.project.use.hasTouch, isMobile: info.project.use.isMobile,
  })
  try {
    const fresh = await viewer.newPage()
    await serve(fresh)
    // Keep key material out of navigation diagnostics on failure.
    await fresh.addInitScript(hash => history.replaceState(null, '', location.pathname + hash), link.hash)
    await fresh.goto(link.origin + link.pathname)
    await expect(fresh.getByRole('heading', { name: title })).toBeVisible()
    await expect(fresh.getByText(note)).toBeVisible()
    await expect.poll(() => fresh.locator('figure img').evaluate((el: HTMLImageElement) => el.naturalWidth)).toBe(1600)
    expect(await fresh.evaluate(() => localStorage.length)).toBe(0)
    const play = fresh.getByRole('button', { name: 'Play story' })
    if (info.project.use.hasTouch) await play.tap()
    else await play.click()
    await expect.poll(() => fresh.locator('audio').evaluate(el => (el as HTMLAudioElement).currentTime)).toBeGreaterThan(0)
    await fits(fresh)
    expect(unsafe).toBe(false)
  } finally { await viewer.close() }
})

test('microphone denial keeps the chosen question and allows retry', async ({ page }) => {
  await page.addInitScript(() => {
    navigator.mediaDevices.getUserMedia = async () => { throw new DOMException('', 'NotAllowedError') }
  })
  await page.goto('/')
  await page.getByLabel('Story title').fill('A story')
  await page.getByRole('button', { name: 'Continue' }).click()
  await page.getByLabel('Write my own').check()
  await page.getByLabel('My question').fill('كيف كانت طفولتك؟')
  await page.getByRole('checkbox').check()
  await page.getByRole('button', { name: 'Start recording' }).click()
  await expect(page.getByRole('alert')).toContainText('Allow microphone access')
  await expect(page.getByLabel('My question')).toHaveValue('كيف كانت طفولتك؟')
  await expect(page.getByRole('button', { name: 'Start recording' })).toBeEnabled()
  await page.evaluate(() => { document.documentElement.style.fontSize = '200%' })
  await fits(page)
})

if (process.env.STORYTAGS_LIVE_API === '1') {
  test('publish without a photo through Spring Boot and play from PostgreSQL-backed data', async ({ page, browser }, info) => {
    test.setTimeout(65000)
    await page.goto('/')
    await page.getByLabel('Story title').fill('A live test story')
    await page.getByRole('button', { name: 'Continue' }).click()
    await page.getByLabel('No prompt').check()
    await page.getByRole('checkbox').check()
    await page.getByRole('button', { name: 'Start recording' }).click()
    await expect(page.getByText('00:02', { exact: false })).toBeVisible({ timeout: 12000 })
    await page.getByRole('button', { name: 'Finish' }).click()
    await page.getByRole('button', { name: 'Publish story' }).click()
    await expect(page.getByRole('heading', { name: 'Your story is ready' })).toBeVisible({ timeout: 15000 })
    const link = new URL(await page.getByLabel('Story link').inputValue())
    const reader = await browser.newContext({
      viewport: page.viewportSize(), hasTouch: info.project.use.hasTouch, isMobile: info.project.use.isMobile,
    })
    try {
      const fresh = await reader.newPage()
      await fresh.addInitScript(hash => history.replaceState(null, '', location.pathname + hash), link.hash)
      await fresh.goto(link.origin + link.pathname)
      await expect(fresh.getByRole('heading', { name: 'A live test story' })).toBeVisible()
      const play = fresh.getByRole('button', { name: 'Play story' })
      if (info.project.use.hasTouch) await play.tap()
      else await play.click()
      await expect.poll(() => fresh.locator('audio').evaluate(el => (el as HTMLAudioElement).currentTime)).toBeGreaterThan(0)
    } finally { await reader.close() }
  })
}
