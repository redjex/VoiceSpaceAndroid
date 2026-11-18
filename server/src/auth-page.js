import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';

const logo = readFileSync(new URL('./logo.svg', import.meta.url), 'utf8');
const favicon = `data:image/svg+xml,${encodeURIComponent(logo)}`;
// WebP encoding of the app's drawable-nodpi/figma_auth_background.png.
const wave = readFileSync(new URL('./registration-wave.webp', import.meta.url)).toString('base64');
const style = `
:root{color-scheme:dark;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;background:#1d1d1d;color:#fafafa;-webkit-font-smoothing:antialiased}
*{box-sizing:border-box}body{margin:0}.shell{position:relative;isolation:isolate;overflow:hidden;display:grid;grid-template-rows:auto 1fr;min-height:100vh;min-height:100svh;padding:max(22px,env(safe-area-inset-top)) max(24px,env(safe-area-inset-right)) max(22px,env(safe-area-inset-bottom)) max(24px,env(safe-area-inset-left))}
.waves{position:absolute;z-index:-1;inset:auto 0 0;height:min(82%,740px);pointer-events:none;mask-image:linear-gradient(transparent,#000 50%)}.waves img,.waves canvas{position:absolute;width:100%;height:100%;inset:0}.waves img{display:block}.waves canvas{display:none}.moving canvas{display:block}
header{display:flex;align-items:center;gap:7px;font-weight:600;font-size:17px;letter-spacing:-.6px}header svg{width:34px;height:34px}
main{align-self:center;justify-self:center;width:min(100%,560px);padding:32px 0 clamp(72px,14vh,136px);text-align:center}
.badge{display:block;margin:0 auto 24px;width:92px;height:92px;color:#8bd4ff;overflow:visible}.failure .badge{color:#ffb0a5}.disc{fill:currentColor;fill-opacity:.055;stroke:currentColor;stroke-opacity:.16}.ring,.sign{fill:none;stroke:currentColor;stroke-width:2;stroke-linecap:round;stroke-linejoin:round}.sign{stroke-width:3.6}.ring{transform:rotate(-90deg);transform-origin:50% 50%}
.eyebrow{margin:0 0 10px;color:#c1c4cb;font-size:11px;font-weight:650;letter-spacing:1.8px;text-transform:uppercase}h1{margin:0;font-size:clamp(32px,5.5vw,54px);line-height:1.09;letter-spacing:-.045em;font-weight:640;text-wrap:balance}.description{margin:15px auto 0;max-width:34ch;font-size:clamp(16px,2vw,18px);line-height:1.5;color:#c6c8cd;text-wrap:balance}
.return{display:inline-flex;align-items:center;justify-content:center;gap:14px;min-height:50px;margin:26px 0 0;padding:12px 23px;border-radius:16px;background:#f3f5f8;color:#191b1f;font-size:15px;line-height:1.4;font-weight:650;text-decoration:none}.return:hover{background:white}.return:focus-visible{outline:3px solid #85cfff;outline-offset:5px}.return svg{width:17px;height:17px}.hint{margin:14px 0 0;color:#bec2c9;font-size:13px;line-height:1.45}
@media(min-width:700px){.shell{padding-left:max(40px,env(safe-area-inset-left));padding-top:max(28px,env(safe-area-inset-top))}}
@media(max-height:520px){main{padding:20px 0 38px}.badge{width:62px;height:62px;margin-bottom:12px}.waves{height:46%}.return{margin-top:16px}}
@media(prefers-reduced-motion:no-preference){.entered .ring,.entered .sign{stroke-dasharray:1;animation:draw .72s cubic-bezier(.3,.1,.25,1) both}.entered .sign{animation-duration:.38s;animation-delay:.36s}@keyframes draw{from{stroke-dashoffset:1}to{stroke-dashoffset:0}}}
`;

// A short travelling ripple in the original artwork. The static image underneath
// remains the baseline for reduced motion, no script and unavailable canvas.
const script = `(() => {
  const motion = matchMedia('(prefers-reduced-motion: reduce)');
  const layer = document.querySelector('.waves'), image = layer.querySelector('img');
  const canvas = layer.querySelector('canvas'), ctx = canvas.getContext('2d');
  let frame = 0, elapsed = 0, previous = 0;
  const duration = 4800;
  function paint(now) {
    elapsed += previous ? now - previous : 0;
    previous = now;
    if (elapsed >= duration) { layer.classList.remove('moving'); return; }
    const w = Math.min(1800, Math.ceil(layer.clientWidth * devicePixelRatio));
    const h = Math.min(1100, Math.ceil(layer.clientHeight * devicePixelRatio));
    if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
    const t = elapsed / duration, amp = .05 * Math.sin(Math.PI*t)**2;
    for (let i = 0; i < 80; i++) {
      const x = Math.round(i*w/80), end = Math.round((i+1)*w/80);
      const dy = h*amp*Math.sin(i/80*8-t*10);
      ctx.drawImage(image, i*image.naturalWidth/80,0,image.naturalWidth/80,image.naturalHeight,x,dy,end-x,h-dy);
    }
    layer.classList.add('moving'); frame = requestAnimationFrame(paint);
  }
  function sync() {
    cancelAnimationFrame(frame); previous = 0;
    if (motion.matches || document.hidden) { layer.classList.remove('moving'); return; }
    document.documentElement.classList.add('entered');
    if (ctx && image.naturalWidth && elapsed < duration) frame = requestAnimationFrame(paint);
  }
  image.addEventListener('load',sync); document.addEventListener('visibilitychange',sync);
  motion.addEventListener('change',sync); sync();
})();`;
const hash = text => createHash('sha256').update(text).digest('base64');
export const authPageStyleHash = hash(style);
export const authPageScriptHash = hash(script);

// Only server-verified state and allowlisted provider text reach the document.
export function authPage(success, provider = 'telegram') {
  const title = success ? 'Вход подтверждён' : 'Не удалось войти';
  return `<!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover"><meta name="color-scheme" content="dark">
<title>${title} · VoiceSpace</title><link rel="icon" href="${favicon}"><style>${style}</style></head>
<body><div class="shell ${success ? 'success' : 'failure'}"><div class="waves" aria-hidden="true"><img alt="" src="data:image/webp;base64,${wave}"><canvas></canvas></div>
<header><span aria-hidden="true">${logo}</span>VoiceSpace</header><main aria-labelledby="result-title">
<svg class="badge" aria-hidden="true" viewBox="0 0 96 96"><circle class="disc" cx="48" cy="48" r="46"/><circle class="ring" cx="48" cy="48" r="37" pathLength="1"/><path class="sign" pathLength="1" d="${success ? 'M32 48l11 11 22-24' : 'M37 37l22 22m0-22L37 59'}"/></svg>
<p class="eyebrow">Вход через ${provider === 'google' ? 'Google' : 'Telegram'}</p><h1 id="result-title">${title}</h1>
<p class="description">${success ? 'Вернитесь в приложение, чтобы продолжить.' : 'Вернитесь в приложение и попробуйте войти ещё раз.'}</p>
<a class="return" href="voicespace://auth/return">Открыть VoiceSpace<svg aria-hidden="true" viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"><path d="M3 10h13m-6-6 6 6-6 6"/></svg></a>
<p class="hint">Эту вкладку можно закрыть.</p></main></div><script>${script}</script></body></html>`;
}
