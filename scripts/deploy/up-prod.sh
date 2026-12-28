#!/bin/sh
set -eu

cd "$(dirname "$0")/../.."
env_file="${PROD_ENV_FILE:-.env}"

compose() {
    docker compose --env-file "$env_file" -f docker-compose.prod.yml "$@"
}

images=$(compose config --images)
for component in backend frontend; do
    if ! printf '%s\n' "$images" |
        grep -Eq "^ghcr[.]io/moiys/yigo-heojang-$component:[0-9a-f]{40}$"; then
        printf '%s\n' 'IMAGE_SHA must be a full 40-character Git commit SHA.' >&2
        exit 1
    fi
done

compose up -d "$@"
