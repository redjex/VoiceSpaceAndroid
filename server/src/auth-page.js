import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';

// Official Telegram asset and VoiceSpace's original vector, bundled locally.
const logo = readFileSync(new URL('./logo.svg', import.meta.url), 'utf8');
const favicon = `data:image/svg+xml,${encodeURIComponent(logo)}`;
const telegram = readFileSync(new URL('./telegram.svg', import.meta.url), 'utf8');
const google = `<svg viewBox="0 0 48 48" xmlns="http://www.w3.org/2000/svg"><path fill="#4285F4" d="M43.61 24.46c0-1.36-.12-2.66-.35-3.92H24v7.43h11a9.4 9.4 0 0 1-4.08 6.18v5.14h6.61c3.87-3.56 6.08-8.8 6.08-14.83Z"/><path fill="#34A853" d="M24 44c5.51 0 10.13-1.83 13.53-4.71l-6.61-5.14c-1.83 1.23-4.17 1.97-6.92 1.97-5.32 0-9.83-3.59-11.44-8.42H5.74v5.3A20 20 0 0 0 24 44Z"/><path fill="#FBBC05" d="M12.56 27.7A12 12 0 0 1 11.93 24c0-1.28.22-2.53.63-3.7V15H5.74A20 20 0 0 0 4 24c0 3.23.77 6.29 1.74 9l6.82-5.3Z"/><path fill="#EA4335" d="M24 11.88c3 0 5.69 1.03 7.81 3.05l5.86-5.86A19.6 19.6 0 0 0 24 4 20 20 0 0 0 5.74 15l6.82 5.3c1.61-4.83 6.12-8.42 11.44-8.42Z"/></svg>`;

const style = `
:root{color-scheme:dark;font-family:Inter,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;background:#1d1d1d;color:#f3f3f3;font-synthesis:none;-webkit-font-smoothing:antialiased}
*{box-sizing:border-box}
body{margin:0;min-width:240px}
.shell{min-height:100vh;min-height:100svh;display:grid;grid-template-rows:auto 1fr auto;padding:28px max(24px,env(safe-area-inset-right)) max(24px,env(safe-area-inset-bottom)) max(24px,env(safe-area-inset-left))}
.brand{display:flex;align-items:center;gap:8px;font-size:14px;font-weight:500;letter-spacing:-.3px;color:#a9a9a9}
.brand svg{display:block;width:36px;height:36px;flex:none}
main{width:100%;max-width:360px;justify-self:center;align-self:center;text-align:center;padding:48px 0 64px}
.sequence{position:relative;width:200px;height:100px;margin:0 auto 28px;isolation:isolate}
.filter-defs{position:absolute;width:0;height:0;overflow:hidden}
.fusion{position:absolute;inset:0;filter:url(#liquid-merge)}
.mark{display:none;position:absolute;width:72px;height:72px;top:14px;left:64px;will-change:transform,opacity}
.motion-ready .mark{display:block;animation:merge .65s linear both paused}
.mark svg{display:block;width:100%;height:100%}
.provider{--from:-52px;--end-x:-5px;--end-y:6px}
.voicespace{--from:52px;--end-x:12px;--end-y:-10px}
.provider svg{width:48px;height:48px;margin:12px}
.result{position:absolute;inset:14px 64px;width:72px;height:72px;color:#f3f3f3}
.result path{fill:none;stroke:currentColor;stroke-width:2.5;stroke-linecap:round;stroke-linejoin:round;stroke-dasharray:1;stroke-dashoffset:0}
.motion-ready .result path{animation:form-result .65s linear both paused}
.motion-ready.is-entered .mark,.motion-ready.is-entered .result path{animation-play-state:running}
.failure .result{color:#e7a4a0}
h1{font-size:26px;font-weight:500;line-height:1.25;letter-spacing:-.8px;margin:0 0 12px;text-wrap:balance}
.description{font-size:15px;line-height:1.6;color:#a6a6a6;margin:0 auto;max-width:300px;text-wrap:balance}
.return{display:flex;align-items:center;justify-content:center;width:100%;min-height:50px;margin-top:32px;padding:14px 18px;border:1px solid #e9e9e9;border-radius:10px;background:#ededed;color:#202020;text-decoration:none;font-size:14px;font-weight:600;line-height:1.5;transition:background .15s,border-color .15s}
.return:hover{background:#fff;border-color:#fff}
.return:active{background:#d6d6d6}
.return:focus-visible{outline:2px solid #3aa8fd;outline-offset:5px}
footer{text-align:center;color:#858585;font-size:12px;line-height:1.5}
@keyframes merge{0%{opacity:1;transform:translate(var(--from),0) scale(1)}35%{opacity:1;transform:translate(calc(var(--from) * .36),0) scale(.7)}70%{opacity:.55;transform:translate(var(--end-x),var(--end-y)) scale(.28)}100%{opacity:0;transform:translate(var(--end-x),var(--end-y)) scale(0)}}
@keyframes form-result{0%{opacity:0;stroke-dashoffset:1;stroke-width:10}25%{opacity:.35;stroke-dashoffset:.8;stroke-width:9}55%{opacity:1;stroke-dashoffset:.35;stroke-width:6}100%{opacity:1;stroke-dashoffset:0;stroke-width:2.5}}
@media(prefers-reduced-motion:reduce){*,*::before,*::after{animation:none!important;transition:none!important}.fusion{filter:none}.mark{display:none}.motion-ready .mark{display:none}.result{opacity:1;transform:none}.result path{opacity:1;stroke-width:2.5;stroke-dashoffset:0}}
@media(max-height:500px){.shell{padding-top:20px}main{padding:24px 0}.sequence{margin-bottom:16px}.return{margin-top:24px}}
`;

export const authPageStyleHash = createHash('sha256').update(style).digest('base64');

// Do not spend the entrance animation while the callback tab is in the background.
// Without JavaScript, the static final result remains visible.
const script = `(() => {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  const root = document.documentElement;
  root.classList.add('motion-ready');
  let started = false;
  const enter = () => {
    if (started || document.visibilityState !== 'visible') return;
    requestAnimationFrame(() => requestAnimationFrame(() => {
      if (started || document.visibilityState !== 'visible') return;
      started = true;
      root.classList.add('is-entered');
      const blur = document.querySelector('#liquid-merge animate');
      if (blur && typeof blur.beginElement === 'function') blur.beginElement();
      document.removeEventListener('visibilitychange', enter);
    }));
  };
  document.addEventListener('visibilitychange', enter);
  enter();
})();`;
export const authPageScriptHash = createHash('sha256').update(script).digest('base64');

// Result is supplied only after server verification; the animation never simulates login.
// No identity, OAuth query values or session tokens are included in HTML or links.
export function authPage(success, provider = 'telegram') {
  const providerLogo = provider === 'google' ? google : telegram;
  const result = success ? 'M23 36l9 9 18-19' : 'M26 26l20 20M46 26L26 46';
  return `<!doctype html>
<html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="color-scheme" content="dark">
<link rel="icon" type="image/svg+xml" href="${favicon}">
<title>${success ? 'Вход подтверждён' : 'Вход не выполнен'} · VoiceSpace</title>
<style>${style}</style></head><body><div class="shell ${success ? 'success' : 'failure'}">
<header class="brand"><span aria-hidden="true">${logo.replaceAll('paint0_linear_2887_4784', 'brand-gradient')}</span><span>VoiceSpace</span></header>
<main aria-labelledby="result-title">
<div class="sequence" aria-hidden="true">
<svg class="filter-defs" xmlns="http://www.w3.org/2000/svg"><defs>
<filter id="liquid-merge" x="-30%" y="-60%" width="160%" height="220%" color-interpolation-filters="sRGB">
<feGaussianBlur in="SourceGraphic" stdDeviation="0" result="soft">
<animate attributeName="stdDeviation" values="0;2.4;0" keyTimes="0;.5;1" dur=".65s" begin="indefinite" fill="freeze"/>
</feGaussianBlur>
<feColorMatrix in="soft" type="matrix" values="1 0 0 0 0  0 1 0 0 0  0 0 1 0 0  0 0 0 18 -7"/>
</filter></defs></svg>
<div class="fusion">
<div class="mark provider">${providerLogo}</div>
<div class="mark voicespace">${logo}</div>
<svg class="result" viewBox="0 0 72 72" xmlns="http://www.w3.org/2000/svg"><path pathLength="1" d="${result}"/></svg>
</div>
</div>
<h1 id="result-title">${success ? 'Вход подтверждён' : 'Вход не выполнен'}</h1>
<p class="description">${success ? 'Можно вернуться в приложение.' : 'Вернитесь в приложение и попробуйте ещё раз.'}</p>
<a class="return" href="voicespace://auth/return">Вернуться в приложение</a>
</main>
<footer>Эту вкладку можно закрыть.</footer>
</div><script>${script}</script></body></html>`;
}
