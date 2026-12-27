// Fails when the hourly data on the `live-data` branch is more than `alarmHours` old, so the daily job's failure mail reaches the owner.
//   node scripts/check-live.js [url of state.json]
import { readFileSync } from 'node:fs';

const rule = JSON.parse(readFileSync(new URL('../backtest/rule.json', import.meta.url), 'utf8'));
const url = process.argv[2] ?? 'https://raw.githubusercontent.com/JasonYuYang/Whale-Radar/live-data/state.json';
const res = await fetch(url, { signal: AbortSignal.timeout(30_000) });
if (!res.ok) { console.error(`hourly data: ${url} answered ${res.status}. The update-live job has not written anything, or the branch is gone.`); process.exit(1); }
const state = await res.json();
const hours = (Date.now() - (state.last + 1) * 3600e3) / 3600e3;
console.log(`hourly data: last hour ended ${hours.toFixed(1)} hours ago, ${state.health?.unread ?? '?'} of ${state.health?.total ?? '?'} accounts unread, status ${state.health?.status}`);
if (!(hours <= rule.health.alarmHours)) { console.error(`hourly data is more than ${rule.health.alarmHours} hours old: check the update-live workflow`); process.exit(1); }
