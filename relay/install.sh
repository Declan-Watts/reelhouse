#!/usr/bin/env bash
# Installs or updates the Reelhouse downloads relay on the Plex box. Run as root from this folder:
#   sudo ./install.sh [path-to-plex-setup]
# Reads the Radarr, Sonarr and Overseerr API keys from their config files into a root-only env file.
# It never prints a key.
set -euo pipefail
umask 077

here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
# Default: ~/plex-setup of the user who ran sudo.
setup_dir=${1:-$(getent passwd "${SUDO_USER:-root}" | cut -d: -f6)/plex-setup}
env_dir=/etc/reelhouse-relay
env_file=$env_dir/relay.env

fail() { printf 'install: %s\n' "$*" >&2; exit 1; }

[[ $EUID -eq 0 ]] || fail 'run with sudo'
command -v docker >/dev/null || fail 'docker not found'
command -v jq >/dev/null || fail 'jq not found'

arr_key() {
  sed -n 's:.*<ApiKey>\([^<]*\)</ApiKey>.*:\1:p' "$1" | head -n 1
}

radarr_key=$(arr_key "$setup_dir/radarr_config/config.xml")
sonarr_key=$(arr_key "$setup_dir/sonarr_config/config.xml")
overseerr_key=$(jq -r '.main.apiKey // empty' "$setup_dir/overseerr_config/settings.json")
machine_id=$(curl -fsS --max-time 5 http://127.0.0.1:32400/identity \
  | sed -n 's/.*machineIdentifier="\([^"]*\)".*/\1/p' | head -n 1)

for name in radarr_key sonarr_key overseerr_key machine_id; do
  [[ -n ${!name} ]] || fail "could not read $name"
  printf 'found %s\n' "$name"
done

install -d -m 700 -o root -g root "$env_dir"
tmp=$(mktemp "$env_dir/.relay.env.XXXXXX")
cat > "$tmp" <<EOF
PORT=8790
PLEX_MACHINE_ID=$machine_id
RADARR_URL=http://127.0.0.1:7878
RADARR_KEY=$radarr_key
SONARR_URL=http://127.0.0.1:8989
SONARR_KEY=$sonarr_key
OVERSEERR_URL=http://127.0.0.1:5055
OVERSEERR_KEY=$overseerr_key
EOF
chmod 600 "$tmp"
mv -f "$tmp" "$env_file"
unset radarr_key sonarr_key overseerr_key
printf 'wrote %s (root only)\n' "$env_file"

docker compose -f "$here/compose.yaml" --project-name reelhouse-relay up -d --build

for _ in $(seq 1 15); do
  if curl -fsS --max-time 2 http://127.0.0.1:8790/v1/health; then
    printf '\nrelay is up on :8790\n'
    exit 0
  fi
  sleep 1
done
docker logs --tail 20 reelhouse-relay >&2 || true
fail 'relay did not answer /v1/health within 15 s'
