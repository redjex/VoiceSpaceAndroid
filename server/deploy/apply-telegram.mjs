import { readFileSync, writeFileSync, renameSync, unlinkSync, chownSync, chmodSync, statSync } from 'node:fs';
import { parseEnv } from 'node:util';

const base = '/opt/voicespace-auth/';
const file = base + '.env';
const updateFile = base + '.telegram-update.json';
const update = JSON.parse(readFileSync(updateFile, 'utf8'));
const env = parseEnv(readFileSync(file, 'utf8'));
for (const key of ['TELEGRAM_CLIENT_ID', 'TELEGRAM_CLIENT_SECRET']) {
  if (typeof update[key] !== 'string' || !update[key].trim() || /[\r\n]/.test(update[key])) {
    throw new Error('Missing or invalid Telegram credential');
  }
  env[key] = update[key].trim();
}
const { uid, gid } = statSync(file);
const next = file + '.telegram-next';
writeFileSync(next, Object.entries(env).map(([k, v]) => `${k}=${JSON.stringify(v)}`).join('\n') + '\n', { mode: 0o600 });
chownSync(next, uid, gid);
chmodSync(next, 0o640);
renameSync(next, file);
unlinkSync(updateFile);
console.log('Telegram credentials updated; other settings preserved.');
