#!/bin/sh
# Linux / GNU coreutils. Run as the owner of a trusted, dedicated web root.
set -eu
if [ "$#" -ne 1 ]; then echo 'Usage: provision-models.sh DIRECTORY_WITH_APP_LICENSE_NOTICES' >&2; exit 2; fi
notices=$(cd "$1" && pwd)
here=$(CDPATH='' cd "$(dirname "$0")" && pwd)
root=${MODEL_ROOT:-/var/www/voicespace-models}
asr=https://huggingface.co/istupakov/gigaam-v3-onnx/resolve/322c3b29492673eb7d0b434bfa9dfb8653e34d02
diar=https://huggingface.co/onnx-community/Nemotron-3-Diarization-ONNX/resolve/353b6f8ad2cac3580e982d7fbdf0a010786b0406/onnx
umask 022
mkdir -p "$root/releases"
cd "$root"
stage=$(mktemp -d releases/set.XXXXXXXX)
link=$stage.link
# Only unpublished directories may be discarded (including on signals).
cleanup() {
    rm -f "$link"
    if [ "$(readlink models || :)" != "$stage" ]; then rm -rf "$stage"; fi
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM
for notice in gigaam-MIT.txt nemotron-OpenMDW-1.1.txt; do
    test -s "$notices/$notice"
    install -m 644 "$notices/$notice" "$stage/$notice"
done
while read -r family name size digest; do
    case "$family" in ''|'#'*) continue;; asr) base=$asr;; diar) base=$diar;; *) exit 2;; esac
    curl --fail --silent --show-error --location --proto '=https' --proto-redir '=https' \
        --retry 3 --connect-timeout 20 --max-time 1800 --max-filesize "$size" \
        --output "$stage/$name" "$base/$name?download=true&request=$(date +%s)"
    test "$(stat -c %s "$stage/$name")" = "$size" || { echo "Wrong length: $name" >&2; exit 1; }
    printf '%s  %s\n' "$digest" "$stage/$name" | sha256sum --check -
done < "$here/models.manifest"
chmod 755 "$stage"
ln -s "$stage" "$link"
mv -Tf "$link" models
echo "Published $stage"
