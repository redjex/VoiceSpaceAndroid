import { mkdirSync } from 'node:fs';
import { dirname } from 'node:path';
import { createAuthServer } from './auth.js';

const database = process.env.DATABASE_PATH || 'data/auth.sqlite';
mkdirSync(dirname(database), { recursive: true });
const credentials = Object.fromEntries(['google', 'telegram'].map(name => [name, {
  clientId: process.env[`${name.toUpperCase()}_CLIENT_ID`],
  clientSecret: process.env[`${name.toUpperCase()}_CLIENT_SECRET`],
}]));
const server = createAuthServer({ origin: process.env.PUBLIC_ORIGIN || 'http://localhost:8787', database, credentials });
server.listen(Number(process.env.PORT || 8787), process.env.HOST || '127.0.0.1', () => {
  console.log('VoiceSpace auth listening; /health and /auth/providers available.');
});
for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => server.close());
