# VoiceSpace VPS

Host: `root@2.26.99.69`, public origin: `https://voice.uneed.bond`.

- Application: `/opt/voicespace-auth`
- Provider secrets: `/opt/voicespace-auth/.env` (`root:voicespace`, mode `640`)
- Persistent SQLite: `/var/lib/voicespace-auth/auth.sqlite`
- Isolated Node.js 24: `/opt/voicespace-node`
- Service: `voicespace-auth.service`, runs as `voicespace`, listens only on `127.0.0.1:8787`
- Nginx site: `/etc/nginx/sites-available/voice.uneed.bond`
- Let's Encrypt certificate: `/etc/letsencrypt/live/voice.uneed.bond`, automatic renewal enabled
- Renewal reload hook: `/etc/letsencrypt/renewal-hooks/deploy/voicespace-nginx.sh`

Edit secrets directly on VPS with `nano /opt/voicespace-auth/.env`, then run `systemctl restart voicespace-auth`.
Do not copy the local `.env` over production after editing it remotely; explicitly reconcile credentials first.
Never copy local development SQLite data to production.

Checks:

```sh
systemctl status voicespace-auth --no-pager
curl -f https://voice.uneed.bond/health
curl -f https://voice.uneed.bond/auth/providers
```

OAuth redirects:

- Google: `https://voice.uneed.bond/auth/google/callback`
- Telegram: `https://voice.uneed.bond/auth/telegram/callback`

Server `.env` must retain `DATABASE_PATH=/var/lib/voicespace-auth/auth.sqlite`, `HOST=127.0.0.1`, `PORT=8787`.
Initial install script is for a **new site**, not unattended redeployment.
Certificate registration has no email; add an operator email with Certbot if desired.
Google credentials were configured at deployment; Telegram credentials were empty.
An actual user login is still required to validate Google Console consent/client settings.
