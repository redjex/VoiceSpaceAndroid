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

## Publish the Android speech model set

The TLS site serves static files at `https://voice.uneed.bond/models/<client-local-filename>` from `/var/www/voicespace-models/models`. It requires no Node service change. `models.manifest` lists all six client filenames, byte counts and SHA-256 digests (352,740,884 bytes total). The provisioner fetches revision-pinned ONNX exports, including the separate `model_quantized.onnx_data` file. Never replace bytes under existing names while released clients pin those hashes.

Use the site's existing authorized VPS operator access. Transfer only `provision-models.sh`, `models.manifest`, the TLS site config, and the two unmodified app notices from `app/src/main/assets/licenses/`: `gigaam-MIT.txt` and `nemotron-OpenMDW-1.1.txt`. Keep the script and manifest together. Do not sync an entire working tree or re-run `install.sh` on the live site.

Before publication, review the pinned [GigaAM export](https://huggingface.co/istupakov/gigaam-v3-onnx/tree/322c3b29492673eb7d0b434bfa9dfb8653e34d02) and [Nemotron export](https://huggingface.co/onnx-community/Nemotron-3-Diarization-ONNX/tree/353b6f8ad2cac3580e982d7fbdf0a010786b0406). MIT requires retaining the copyright and permission notice. OpenMDW-1.1 requires the agreement and applicable copyright/origin notices and leaves third-party rights clearance to the distributor. Keep notices with redistributed downloads and in the app; if distribution rights are unclear, do not publish. Each artifact response links its notice.

On the VPS, allow at least 353 MB free **in addition** to retained releases. Use a dedicated root-owned web root, readable but not writable by Nginx or the auth service. From the directory holding the deployment files:

```sh
sh provision-models.sh /path/to/copied/license-notices
```

The command stages and verifies every file before atomically switching the `models` symlink. Failed verification leaves the previous release in service. Compare `voice.uneed.bond.conf` with the live site, back up the live file, and merge the `map` and `/models/` location, preserving local settings. Run `nginx -t && systemctl reload nginx`. Restore the config backup if validation fails. To roll back models, point a temporary symlink at the previous `releases/set.*` target and `mv -Tf` it over `models` from the web root. Retain the previous release until checks pass.

```sh
base=https://voice.uneed.bond/models
curl -fsSI "$base/v3_e2e_rnnt_vocab.txt"  # 200, Content-Length: 13354, ETag, Cache-Control, Link
curl -fsS -D - -o /dev/null -r 13350- "$base/v3_e2e_rnnt_vocab.txt"  # 206, Content-Range: bytes 13350-13353/13354
curl -fsS "$base/gigaam-MIT.txt"
curl -fsS "$base/nemotron-OpenMDW-1.1.txt"
curl -fsS https://voice.uneed.bond/health
```

For an end-to-end integrity check, run in a shell with `set -e` and `models.manifest` present:

```sh
while read -r family name bytes sha; do
    case "$family" in ''|'#'*) continue;; esac
    curl -fsS "https://voice.uneed.bond/models/$name" | sha256sum | grep -q "^$sha "
done < models.manifest
```
