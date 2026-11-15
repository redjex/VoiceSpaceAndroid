import test from 'node:test';
import assert from 'node:assert/strict';
import { once } from 'node:events';
import { generateKeyPair, exportJWK, createLocalJWKSet, SignJWT } from 'jose';
import { createAuthServer, hash, random, verifyIdentity } from '../src/auth.js';

const { privateKey, publicKey } = await generateKeyPair('RS256');
const jwk = { ...await exportJWK(publicKey), kid: 'test', alg: 'RS256' };
const keys = createLocalJWKSet({ keys: [jwk] });
const sign = (claims = {}, issuer = 'https://accounts.google.com', audience = 'google-client') =>
  new SignJWT({ sub: 'subject-1', name: 'Test User', ...claims })
    .setProtectedHeader({ alg: 'RS256', kid: 'test' }).setIssuer(issuer).setAudience(audience)
    .setIssuedAt().setExpirationTime('5m').sign(privateKey);

async function setup(t, overrides = {}) {
  let nonce, tokenBody, tokenHeaders;
  const server = createAuthServer({ origin: 'https://auth.example.com',
    credentials: { google: { clientId: 'google-client', clientSecret: 'secret' },
      telegram: { clientId: 'telegram-client', clientSecret: 'telegram-secret' } },
    keySets: { google: keys, telegram: keys },
    fetcher: async (url, options) => {
      tokenBody = options.body; tokenHeaders = options.headers;
      const telegram = url.includes('telegram');
      return { ok: true, json: async () => ({ id_token: await sign(
        telegram ? {} : { nonce }, telegram ? 'https://oauth.telegram.org' : 'https://accounts.google.com',
        telegram ? 'telegram-client' : 'google-client') }) };
    }, ...overrides });
  server.listen(0, '127.0.0.1'); await once(server, 'listening');
  t.after(() => new Promise(resolve => server.close(resolve)));
  const base = `http://127.0.0.1:${server.address().port}`;
  const request = (path, body, token) => fetch(base + path, { method: body === undefined ? 'GET' : 'POST',
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body) });
  const start = async (provider = 'google') => {
    const verifier = random();
    const response = await request('/auth/start', { provider, challenge: hash(verifier) });
    assert.equal(response.status, 200);
    const result = await response.json();
    nonce = new URL(result.authorizationUrl).searchParams.get('nonce');
    return { ...result, verifier };
  };
  return { request, start, getTokenBody: () => tokenBody, getTokenHeaders: () => tokenHeaders };
}

test('Google: pending, proof binding, verified login, single-use exchange, /me, revocation', async t => {
  const { request, start, getTokenBody } = await setup(t);
  const flow = await start();
  const url = new URL(flow.authorizationUrl);
  assert.equal(url.origin, 'https://accounts.google.com');
  assert.equal(url.searchParams.get('code_challenge_method'), 'S256');
  const proof = { requestId: flow.requestId, verifier: flow.verifier };
  assert.equal((await request('/auth/exchange', proof)).status, 202);
  assert.equal((await request('/auth/exchange', { ...proof, verifier: random() })).status, 401);
  assert.equal((await request(`/auth/telegram/callback?state=${flow.requestId}&code=x`)).status, 400);
  const confirmation = await request(`/auth/google/callback?state=${flow.requestId}&code=x`);
  assert.equal(confirmation.status, 200);
  const html = await confirmation.text();
  assert.match(html, /Вход подтверждён/);
  assert.match(html, /href="voicespace:\/\/auth\/return"/);
  assert.match(html, /name="viewport"/);
  assert.ok(!html.includes(flow.requestId));
  assert.ok(!html.includes(flow.verifier));
  assert.match(confirmation.headers.get('content-security-policy'), /style-src 'sha256-/);
  assert.match(confirmation.headers.get('content-security-policy'), /default-src 'none'/);
  assert.equal(getTokenBody().get('client_secret'), 'secret');
  assert.equal(getTokenBody().get('redirect_uri'), 'https://auth.example.com/auth/google/callback');
  assert.equal(hash(getTokenBody().get('code_verifier')), url.searchParams.get('code_challenge'));
  assert.equal((await request(`/auth/google/callback?state=${flow.requestId}&code=x`)).status, 400);
  const exchange = await request('/auth/exchange', proof);
  assert.equal(exchange.status, 200);
  const { token } = await exchange.json();
  assert.equal((await request('/auth/exchange', proof)).status, 401);
  assert.equal((await request('/me')).status, 401);
  const me = await request('/me', undefined, token);
  assert.deepEqual(Object.keys((await me.json()).user).sort(), ['id', 'name', 'provider']);
  assert.equal((await request('/auth/logout', {}, token)).status, 200);
  assert.equal((await request('/me', undefined, token)).status, 401);
});

test('Telegram: real OIDC-shaped token verification and Basic client authentication', async t => {
  const { request, start, getTokenHeaders, getTokenBody } = await setup(t);
  const flow = await start('telegram');
  assert.equal(new URL(flow.authorizationUrl).origin, 'https://oauth.telegram.org');
  const confirmation = await request(`/auth/telegram/callback?state=${flow.requestId}&code=x`);
  assert.equal(confirmation.status, 200);
  assert.match(await confirmation.text(), /telegram-gradient/);
  assert.equal(getTokenHeaders().Authorization, `Basic ${Buffer.from('telegram-client:telegram-secret').toString('base64')}`);
  assert.equal(getTokenBody().has('client_secret'), false);
  assert.equal((await request('/auth/exchange', { requestId: flow.requestId, verifier: flow.verifier })).status, 200);
});

test('provider rejection is not a login; cancellation is reported to originating device', async t => {
  const { request, start } = await setup(t);
  const flow = await start();
  const rejected = await request(`/auth/google/callback?state=${flow.requestId}&error=access_denied`);
  assert.equal(rejected.status, 400);
  assert.match(await rejected.text(), /Вход не выполнен/);
  const result = await request('/auth/exchange', { requestId: flow.requestId, verifier: flow.verifier });
  assert.equal(result.status, 400);
  assert.equal((await result.json()).error, 'cancelled');
});

test('bad provider token never creates a VoiceSpace session', async t => {
  const { request, start } = await setup(t, { fetcher: async () => ({ ok: true, json: async () => ({ id_token: 'forged' }) }) });
  const flow = await start();
  assert.equal((await request(`/auth/google/callback?state=${flow.requestId}&code=x`)).status, 400);
  const result = await request('/auth/exchange', { requestId: flow.requestId, verifier: flow.verifier });
  assert.equal(result.status, 400);
  assert.equal((await result.json()).error, 'provider_failed');
});

test('unconfigured providers fail closed, input validation and security headers', async t => {
  const { request } = await setup(t, { credentials: {} });
  const result = await request('/auth/start', { provider: 'google', challenge: hash(random()) });
  assert.equal(result.status, 503);
  assert.equal((await result.json()).error, 'provider_not_configured');
  assert.equal(result.headers.get('cache-control'), 'no-store');
  assert.equal((await request('/auth/start', { provider: '__proto__', challenge: hash(random()) })).status, 400);
  assert.equal((await request('/auth/start', { provider: 'google' })).status, 400);
  assert.equal((await request('/auth/start', null)).status, 400);
  assert.equal((await request('/auth/start', { large: 'x'.repeat(5000) })).status, 413);
});

test('rate limit is enforced', async t => {
  const { request } = await setup(t, { rateLimit: 1 });
  assert.equal((await request('/health')).status, 200);
  assert.equal((await request('/health')).status, 429);
});

test('device cancellation requires proof and invalidates callback and exchange', async t => {
  const { request, start } = await setup(t);
  const flow = await start();
  const proof = { requestId: flow.requestId, verifier: flow.verifier };
  assert.equal((await request('/auth/cancel', { ...proof, verifier: random() })).status, 401);
  assert.equal((await request('/auth/cancel', proof)).status, 200);
  assert.equal((await request(`/auth/google/callback?state=${flow.requestId}&code=x`)).status, 400);
  assert.equal((await request('/auth/exchange', proof)).status, 401);
});

test('identity verification rejects wrong nonce, issuer, audience, signature and expired JWT', async () => {
  const good = await sign({ nonce: 'expected' });
  await verifyIdentity(good, 'google', 'google-client', 'expected', keys);
  await assert.rejects(verifyIdentity(good, 'google', 'google-client', 'wrong', keys));
  await assert.rejects(verifyIdentity(good, 'google', 'wrong-client', 'expected', keys));
  await assert.rejects(verifyIdentity(await sign({ nonce: 'expected', azp: 'other-client' }), 'google', 'google-client', 'expected', keys));
  await assert.rejects(verifyIdentity(await sign({ nonce: 'expected' }, 'https://evil.example'), 'google', 'google-client', 'expected', keys));
  const forged = good.slice(0, -10) + 'aaaaaaaaaa';
  await assert.rejects(verifyIdentity(forged, 'google', 'google-client', 'expected', keys));
  const expired = await new SignJWT({ sub: 'x', nonce: 'expected' }).setProtectedHeader({ alg: 'RS256', kid: 'test' })
    .setIssuer('https://accounts.google.com').setAudience('google-client').setIssuedAt(1).setExpirationTime(2).sign(privateKey);
  await assert.rejects(verifyIdentity(expired, 'google', 'google-client', 'expected', keys));
});

test('non-localhost HTTP and origins with paths are rejected', () => {
  assert.throws(() => createAuthServer({ origin: 'http://auth.example.com' }));
  assert.throws(() => createAuthServer({ origin: 'https://auth.example.com/path' }));
});

test('expired or unknown callback shows the failure page, not raw JSON', async t => {
  const { request } = await setup(t);
  const response = await request('/auth/telegram/callback?state=expired&code=x');
  assert.equal(response.status, 400);
  assert.match(response.headers.get('content-type'), /text\/html/);
  const html = await response.text();
  assert.match(html, /class="shell failure"/);
  assert.match(html, /Вернуться в приложение/);
  assert.ok(!html.includes('expired'));
});
