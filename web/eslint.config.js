import js from '@eslint/js'
import { defineConfig, globalIgnores } from 'eslint/config'
import tseslint from 'typescript-eslint'

export default defineConfig(
  globalIgnores(['dist/**', 'coverage/**', 'playwright-report/**', 'test-results/**']),
  js.configs.recommended,
  tseslint.configs.recommended,
  {
    files: ['**/*.{js,jsx,mjs,cjs,ts,tsx,mts,cts}'],
    ignores: ['src/crypto/**'],
    rules: {
      'no-restricted-properties': ['error', {
        property: 'subtle',
        message: 'Use the WebCrypto helpers in src/crypto/.',
      }],
    },
  },
)
