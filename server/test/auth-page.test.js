import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { authPage, authPageStyleHash, authPageScriptHash } from '../src/auth-page.js';

test('Telegram confirmation merges local logos into the verified success symbol', () => {
  const html = authPage(true, 'telegram');
  assert.match(html, /class="shell success"/);
  assert.match(html, /telegram-gradient/);
  assert.match(html, /paint0_linear_2887_4784/);
  assert.match(html, /filter id="liquid-merge"/);
  assert.match(html, /feGaussianBlur/);
  assert.match(html, /feColorMatrix/);
  assert.match(html, /class="fusion"/);
  assert.match(html, /d="M23 36l9 9 18-19"/);
  assert.match(html, /href="voicespace:\/\/auth\/return">Вернуться в приложение/);
  assert.equal((html.match(/<a /g) ?? []).length, 1);
  assert.doesNotMatch(html, /<script src|<img|<iframe|aurora|confetti/);
});

test('Entrance waits for a visible tab and runs only once, with a CSP-authorized script', () => {
  const html = authPage(true);
  const js = /<script>([\s\S]*?)<\/script>/.exec(html)[1];
  assert.equal(createHash('sha256').update(js).digest('base64'), authPageScriptHash);
  assert.match(js, /document.visibilityState !== 'visible'/);
  assert.match(js, /if \(started/);
  assert.match(js, /requestAnimationFrame/);
  assert.match(html, /begin="indefinite"/);
  assert.match(html, /animation-play-state:running/);
});

test('Failure uses a cross, and Google never shows Telegram branding', () => {
  for (const provider of ['google', 'telegram']) {
    const html = authPage(false, provider);
    assert.match(html, /class="shell failure"/);
    assert.match(html, /Вход не выполнен/);
    assert.match(html, /d="M26 26l20 20M46 26L26 46"/);
    assert.match(html, /Вернуться в приложение/);
  }
  assert.doesNotMatch(authPage(true, 'google'), /telegram-gradient/);
});

test('CSS matches CSP hash and includes a motion-free final state', () => {
  const html = authPage(true);
  const css = /<style>([\s\S]*?)<\/style>/.exec(html)[1];
  assert.equal(createHash('sha256').update(css).digest('base64'), authPageStyleHash);
  assert.match(css, /prefers-reduced-motion:reduce/);
  assert.match(css, /\.mark\{display:none\}/);
  assert.match(css, /\.fusion\{filter:none\}/);
  assert.match(css, /form-result \.65s linear both/);
  assert.match(css, /merge \.65s linear both/);
  assert.doesNotMatch(css, /liquefy|fusion-out|animation:resolve|animation:draw|\.mark::after/);
  assert.match(css, /focus-visible/);
  assert.match(html, /aria-hidden="true"/);
  assert.match(html, /aria-labelledby="result-title"/);
});
