#!/bin/sh
set -eu
cd /opt/voicespace-auth
if ! id voicespace >/dev/null 2>&1; then
    useradd --system --home /var/lib/voicespace-auth --shell /usr/sbin/nologin voicespace
fi
install -d -o voicespace -g voicespace -m 700 /var/lib/voicespace-auth
if [ ! -x /opt/voicespace-node/bin/node ]; then
    install -d -m 755 /opt/voicespace-node
    release=$(curl -fsSL https://nodejs.org/dist/latest-v24.x/SHASUMS256.txt | awk '$2 ~ /^node-v24.*-linux-x64.tar.xz$/ {print $2}')
    test -n "$release"
    curl -fsSLo /opt/voicespace-auth/node.tar.xz "https://nodejs.org/dist/latest-v24.x/$release"
    curl -fsSLo /opt/voicespace-auth/node-shasums.txt https://nodejs.org/dist/latest-v24.x/SHASUMS256.txt
    expected=$(awk -v file="$release" '$2 == file {print $1}' node-shasums.txt)
    printf '%s  node.tar.xz\n' "$expected" | sha256sum -c -
    tar -xJf node.tar.xz --strip-components=1 -C /opt/voicespace-node
fi
export PATH=/opt/voicespace-node/bin:$PATH
node --version
npm ci --omit=dev --ignore-scripts
npm test
node --input-type=module -e '
import { readFileSync, writeFileSync } from "node:fs";
import { parseEnv } from "node:util";
const file = "/opt/voicespace-auth/.env";
const env = parseEnv(readFileSync(file, "utf8"));
Object.assign(env, { PUBLIC_ORIGIN: "https://voice.uneed.bond", HOST: "127.0.0.1", PORT: "8787", DATABASE_PATH: "/var/lib/voicespace-auth/auth.sqlite" });
writeFileSync(file, Object.entries(env).map(([k,v]) => `${k}=${JSON.stringify(v)}`).join("\n")+"\n", {mode:0o600});
'
chown root:voicespace /opt/voicespace-auth /opt/voicespace-auth/.env
chmod 750 /opt/voicespace-auth
chmod 640 /opt/voicespace-auth/.env
install -m 644 deploy/voicespace-auth.service /etc/systemd/system/voicespace-auth.service
systemctl daemon-reload
systemctl enable --now voicespace-auth
install -d -m 755 /var/www/voicespace-acme
test ! -e /etc/nginx/sites-enabled/voice.uneed.bond
install -m 644 deploy/voice.uneed.bond.http.conf /etc/nginx/sites-available/voice.uneed.bond
ln -s /etc/nginx/sites-available/voice.uneed.bond /etc/nginx/sites-enabled/voice.uneed.bond
nginx -t
systemctl reload nginx
certbot certonly --webroot -w /var/www/voicespace-acme -d voice.uneed.bond --non-interactive --agree-tos --register-unsafely-without-email
install -m 644 deploy/voice.uneed.bond.conf /etc/nginx/sites-available/voice.uneed.bond
nginx -t
systemctl reload nginx
install -d -m 755 /etc/letsencrypt/renewal-hooks/deploy
install -m 755 deploy/renew-nginx.sh /etc/letsencrypt/renewal-hooks/deploy/voicespace-nginx.sh
systemctl is-active voicespace-auth
curl --fail --silent --show-error https://voice.uneed.bond/health
curl --fail --silent --show-error https://voice.uneed.bond/auth/providers
