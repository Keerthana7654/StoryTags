import { expect, test } from '@playwright/test'

test('loads the shell at a direct link without horizontal scrolling', async ({ page }) => {
  await page.goto('/t/example')
  await expect(page.getByRole('heading', { name: 'StoryTags' })).toBeVisible()
  const fits = await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)
  expect(fits).toBe(true)
})
