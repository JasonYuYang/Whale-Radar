import { defineConfig, devices } from '@playwright/test';

// Set IPHONE_ENGINE=chromium where WebKit cannot be installed. CI uses WebKit, Safari's engine.
const iphone = devices['iPhone 15'];
const engine = process.env.IPHONE_ENGINE === 'chromium' ? 'chromium' : iphone.defaultBrowserType;

export default defineConfig({
  testDir: 'e2e',
  use: { baseURL: 'http://127.0.0.1:4173', serviceWorkers: 'block', locale: 'zh-TW', timezoneId: 'Asia/Taipei' },
  webServer: { command: 'node scripts/serve.js', port: 4173, reuseExistingServer: !process.env.CI },
  projects: [
    { name: 'android', use: { ...devices['Pixel 7'] } },
    { name: 'iphone', use: { ...iphone, defaultBrowserType: engine } },
  ],
});
