import { createServer } from 'node:http';
import { randomBytes, createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { createRemoteJWKSet, jwtVerify } from 'jose';
import { authPage, authPageStyleHash, authPageScriptHash } from './auth-page.js';

export const random = () => randomBytes(32).toString('base64url');
export const hash = value => createHash('sha256').update(value).digest('base64url');
const now = () => Math.floor(Date.now() / 1000);
const fail = (status, code) => Object.assign(new Error(code), { status, code });
const valid = value => typeof value === 'string' && /^[A-Za-z0-9_-]{43}$/.test(value);
// Optional profile metadata from a verified identity; never fetch provider URLs on the server.
const avatarUrl = value => {
  if (typeof value !== 'string' || value.length > 4096) return null;
  try {
    const url = new URL(value);
    if (url.protocol !== 'https:' || !url.hostname || url.username || url.password || url.port) return null;
    return url.href;
  } catch { return null; }
};
export const providers = {
  google: {
    authorization: 'https://accounts.google.com/o/oauth2/v2/auth',
    token: 'https://oauth2.googleapis.com/token',
    jwks: 'https://www.googleapis.com/oauth2/v3/certs',
    issuer: ['https://accounts.google.com', 'accounts.google.com'],
    scope: 'openid profile',
  },
  telegram: {
    authorization: 'https://oauth.telegram.org/auth',
    token: 'https://oauth.telegram.org/token',
    jwks: 'https://oauth.telegram.org/.well-known/jwks.json',
    issuer: 'https://oauth.telegram.org',
    scope: 'openid profile',
  },
};

export async function verifyIdentity(token, provider, clientId, nonce, keys) {
  const { payload } = await jwtVerify(token, keys, {
    issuer: providers[provider].issuer, audience: clientId, algorithms: ['RS256'],
    requiredClaims: ['sub', 'iat', 'exp'], maxTokenAge: '10m', clockTolerance: 10,
  });
  if (typeof payload.sub !== 'string' || !payload.sub || payload.sub.length > 255
      || (provider === 'google' && payload.nonce !== nonce)
      || (payload.nonce !== undefined && payload.nonce !== nonce)
      || (payload.azp !== undefined && payload.azp !== clientId)
      || (Array.isArray(payload.aud) && payload.aud.length > 1 && payload.azp !== clientId)) {
    throw fail(401, 'invalid_identity');
  }
  return payload;
}

export function createAuthServer({ origin, database = ':memory:', credentials = {},
    fetcher = fetch, keySets, rateLimit = 300 }) {
  const publicUrl = new URL(origin);
  if (publicUrl.protocol !== 'https:' && !['localhost', '127.0.0.1'].includes(publicUrl.hostname)) {
    throw new Error('PUBLIC_ORIGIN must use HTTPS (localhost excepted)');
  }
  if (publicUrl.pathname !== '/' || publicUrl.search || publicUrl.hash || publicUrl.username || publicUrl.password) {
    throw new Error('PUBLIC_ORIGIN must be an origin without a path or credentials');
  }
  origin = publicUrl.origin;
  const db = new DatabaseSync(database);
  db.exec(`PRAGMA journal_mode=WAL;
    CREATE TABLE IF NOT EXISTS users(id TEXT PRIMARY KEY, provider TEXT NOT NULL,
      subject TEXT NOT NULL, name TEXT NOT NULL, UNIQUE(provider, subject));
    CREATE TABLE IF NOT EXISTS sessions(digest TEXT PRIMARY KEY, user_id TEXT NOT NULL, expires INTEGER NOT NULL);`);
  // Additive migration: existing users/sessions remain valid, with no photo until next login.
  if (!db.prepare('PRAGMA table_info(users)').all().some(column => column.name === 'avatar_url')) {
    db.exec('ALTER TABLE users ADD COLUMN avatar_url TEXT');
  }
  const pending = new Map();
  const rates = new Map();
  const keys = keySets ?? Object.fromEntries(Object.entries(providers)
    .map(([name, p]) => [name, createRemoteJWKSet(new URL(p.jwks))]));
  const configured = name => Boolean(credentials[name]?.clientId && credentials[name]?.clientSecret);
  const redirect = name => `${origin}/auth/${name}/callback`;
  const send = (res, status, body, html = false) => {
    res.writeHead(status, { 'Content-Type': html ? 'text/html; charset=utf-8' : 'application/json',
      'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer',
      'X-Content-Type-Options': 'nosniff', 'Content-Security-Policy': "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'" +
        (html ? `; img-src data:; style-src 'sha256-${authPageStyleHash}'; script-src 'sha256-${authPageScriptHash}'` : '') });
    res.end(html ? body : JSON.stringify(body));
  };
  const read = async req => {
    if (!req.headers['content-type']?.startsWith('application/json')) throw fail(415, 'json_required');
    let body = '';
    for await (const chunk of req) {
      body += chunk;
      if (Buffer.byteLength(body) > 4096) throw fail(413, 'body_too_large');
    }
    try { return JSON.parse(body); } catch { throw fail(400, 'invalid_json'); }
  };
  const user = req => {
    const token = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(req.headers.authorization ?? '')?.[1];
    if (!token) throw fail(401, 'unauthorized');
    const result = db.prepare(`SELECT users.id, users.name, users.provider, users.avatar_url AS avatarUrl FROM sessions
      JOIN users ON users.id=sessions.user_id WHERE digest=? AND expires>?`).get(hash(token), now());
    if (!result) throw fail(401, 'unauthorized');
    return result;
  };
  const server = createServer(async (req, res) => {
    try {
      for (const [state, item] of pending) if (item.expires <= now()) pending.delete(state);
      for (const [ip, item] of rates) if (item.reset <= now()) rates.delete(ip);
      const ip = req.socket.remoteAddress; // Deliberately do not trust arbitrary X-Forwarded-For.
      const rate = rates.get(ip) ?? { count: 0, reset: now() + 60 };
      if (++rate.count > rateLimit || rates.size > 10000) throw fail(429, 'rate_limited');
      rates.set(ip, rate);
      const url = new URL(req.url, origin);
      if (req.method === 'GET' && url.pathname === '/health') return send(res, 200, { status: 'ok' });
      if (req.method === 'GET' && url.pathname === '/auth/providers') {
        return send(res, 200, { google: configured('google'), telegram: configured('telegram') });
      }
      if (req.method === 'POST' && url.pathname === '/auth/start') {
        const body = await read(req);
        const name = body?.provider;
        if (!Object.hasOwn(providers, name ?? '') || !valid(body?.challenge)) throw fail(400, 'invalid_request');
        if (!configured(name)) throw fail(503, 'provider_not_configured');
        if (pending.size >= 1000) throw fail(503, 'busy');
        const state = random(), verifier = random(), nonce = random();
        pending.set(state, { provider: name, challenge: body.challenge, verifier, nonce,
          expires: now() + 600, status: 'pending' });
        const target = new URL(providers[name].authorization);
        target.search = new URLSearchParams({ client_id: credentials[name].clientId,
          redirect_uri: redirect(name), response_type: 'code', scope: providers[name].scope,
          state, nonce, code_challenge: hash(verifier), code_challenge_method: 'S256' });
        return send(res, 200, { requestId: state, authorizationUrl: target.href, expiresIn: 600 });
      }
      const callback = /^\/auth\/(google|telegram)\/callback$/.exec(url.pathname);
      if (req.method === 'GET' && callback) {
        const state = url.searchParams.get('state');
        const item = pending.get(state);
        if (!item || item.provider !== callback[1] || item.status !== 'pending') {
          return send(res, 400, authPage(false, callback[1]), true);
        }
        item.status = 'processing'; // Consume callback before asynchronous work: rejects replay/races.
        try {
          if (url.searchParams.has('error')) throw fail(400, 'cancelled');
          const code = url.searchParams.get('code');
          if (!code || code.length > 4096) throw fail(400, 'invalid_code');
          const client = credentials[item.provider];
          const body = new URLSearchParams({ grant_type: 'authorization_code', code,
            redirect_uri: redirect(item.provider), client_id: client.clientId, code_verifier: item.verifier });
          const headers = { 'Content-Type': 'application/x-www-form-urlencoded' };
          if (item.provider === 'telegram') headers.Authorization = `Basic ${Buffer.from(`${client.clientId}:${client.clientSecret}`).toString('base64')}`;
          else body.set('client_secret', client.clientSecret);
          const response = await fetcher(providers[item.provider].token,
            { method: 'POST', headers, body, signal: AbortSignal.timeout(10000), redirect: 'error' });
          if (!response.ok) throw fail(502, 'provider_failed');
          const tokens = await response.json();
          const identity = await verifyIdentity(tokens.id_token, item.provider, client.clientId, item.nonce, keys[item.provider]);
          if (item.expires <= now() || pending.get(state) !== item) throw fail(410, 'expired');
          const name = typeof identity.name === 'string' ? identity.name.slice(0, 100) : 'VoiceSpace';
          // Both OIDC providers use picture; photo_url is a Telegram compatibility fallback.
          const picture = avatarUrl(identity.picture)
            ?? (item.provider === 'telegram' ? avatarUrl(identity.photo_url) : null);
          db.prepare(`INSERT INTO users(id,provider,subject,name,avatar_url) VALUES(?,?,?,?,?)
            ON CONFLICT(provider,subject) DO UPDATE SET name=excluded.name, avatar_url=excluded.avatar_url`)
            .run(random(), item.provider, identity.sub, name, picture);
          item.userId = db.prepare('SELECT id FROM users WHERE provider=? AND subject=?').get(item.provider, identity.sub).id;
          item.status = 'complete';
          delete item.verifier;
          return send(res, 200, authPage(true, item.provider), true);
        } catch (error) {
          item.status = 'failed';
          item.error = error.code === 'cancelled' ? 'cancelled' : 'provider_failed';
          delete item.verifier;
          return send(res, 400, authPage(false, item.provider), true);
        }
      }
      if (req.method === 'POST' && ['/auth/exchange', '/auth/cancel'].includes(url.pathname)) {
        const body = await read(req);
        if (!valid(body?.requestId) || !valid(body?.verifier)) throw fail(400, 'invalid_request');
        const item = pending.get(body.requestId);
        if (!item || hash(body.verifier) !== item.challenge) throw fail(401, 'invalid_request');
        if (url.pathname === '/auth/cancel') {
          pending.delete(body.requestId);
          return send(res, 200, { status: 'cancelled' });
        }
        if (item.status === 'failed') {
          pending.delete(body.requestId);
          throw fail(400, item.error);
        }
        if (item.status !== 'complete') return send(res, 202, { status: 'pending' });
        const token = random();
        const expires = now() + 7 * 86400;
        db.prepare('INSERT INTO sessions(digest,user_id,expires) VALUES(?,?,?)').run(hash(token), item.userId, expires);
        pending.delete(body.requestId);
        const profile = db.prepare('SELECT id, name, provider, avatar_url AS avatarUrl FROM users WHERE id=?').get(item.userId);
        return send(res, 200, { token, expiresAt: expires, user: profile });
      }
      if (req.method === 'GET' && url.pathname === '/me') return send(res, 200, { user: user(req) });
      if (req.method === 'POST' && url.pathname === '/auth/logout') {
        user(req);
        db.prepare('DELETE FROM sessions WHERE digest=?').run(hash(req.headers.authorization.slice(7)));
        return send(res, 200, { status: 'ok' });
      }
      throw fail(404, 'not_found');
    } catch (error) {
      send(res, error.status ?? 500, { error: error.status ? error.code : 'internal_error' });
    }
  });
  server.requestTimeout = 15000;
  server.headersTimeout = 10000;
  const cleanup = setInterval(() => {
    db.prepare('DELETE FROM sessions WHERE expires<=?').run(now());
    for (const [state, item] of pending) if (item.expires <= now()) pending.delete(state);
  }, 60000).unref();
  server.on('close', () => { clearInterval(cleanup); db.close(); });
  return server;
}
