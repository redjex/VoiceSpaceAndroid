import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { authPage, authPageStyleHash } from '../src/auth-page.js';
import { createHash } from 'node:crypto';

test('supplied logo is transparent and preserves white-to-blue vector gradient', () => {
  const svg = readFileSync(new URL('../src/logo.svg', import.meta.url), 'utf8');
  assert.doesNotMatch(svg, /<rect\b/);
  assert.match(svg, /stop-color="white"/);
  assert.match(svg, /stop-color="#3AA8FD"/);
  assert.match(svg, /viewBox="0 0 100 100"/);
});

test('confirmation and error pages share the logo, favicon and CSP style hash', () => {
  for (const success of [true, false]) {
    const html = authPage(success);
    assert.match(html, /<header class="brand"><span aria-hidden="true"><svg/);
    assert.match(html, /id="brand-gradient"/);
    assert.match(html, /rel="icon" type="image\/svg\+xml" href="data:image\/svg\+xml,/);
    assert.equal(createHash('sha256').update(html.match(/<style>([\s\S]*?)<\/style>/)[1]).digest('base64'), authPageStyleHash);
  }
});
