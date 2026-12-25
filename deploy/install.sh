#!/usr/bin/env bash
# Puts Trackyard online on a fresh Ubuntu server, and updates it when run again.
#   bash deploy/install.sh trackyard.example.com
# Before you start: point the domain to this server, and open ports 80 and 443.
set -euo pipefail
cd "$(dirname "$0")/.."

env_file=deploy/.env
domain=${1:-$(sed -n 's/^DOMAIN=//p' "$env_file" 2>/dev/null || true)}
if [[ ! $domain =~ ^[a-z0-9.-]+\.[a-z]+$ ]]; then
  echo "Usage: bash deploy/install.sh trackyard.example.com"
  exit 1
fi

if ! command -v docker >/dev/null; then
  echo "Installing Docker..."
  curl -fsSL https://get.docker.com | sudo sh
fi

# The database keeps its first password, so an update must not make a new one
password=$(sed -n 's/^DB_PASSWORD=//p' "$env_file" 2>/dev/null || true)
if [[ -z $password ]]; then
  password=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')
fi
# Other settings in this file, such as TRACKYARD_AI_KEY, stay as they are
others=$(grep -vE '^(DOMAIN|DB_PASSWORD)=' "$env_file" 2>/dev/null || true)
(umask 077 && printf 'DOMAIN=%s\nDB_PASSWORD=%s\n%s\n' "$domain" "$password" "$others" >"$env_file")

echo "Building and starting. The first time takes several minutes..."
sudo docker compose --env-file "$env_file" -f docker-compose.yml -f deploy/compose.yml \
  --profile monitoring up --build -d --remove-orphans

echo "Waiting for https://$domain ..."
for _ in $(seq 60); do
  if curl -fsS "https://$domain/readyz" >/dev/null 2>&1; then
    echo "Trackyard is online: https://$domain"
    exit 0
  fi
  sleep 5
done
echo "It isn't reachable yet. Check that $domain points to this server and that ports 80 and 443"
echo "are open, then look at: sudo docker logs trackyard-caddy-1"
exit 1
