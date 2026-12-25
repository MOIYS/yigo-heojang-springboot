#!/usr/bin/env bash
set -euo pipefail
umask 077

lineage=${1:-${RENEWED_LINEAGE:-}}
[[ -n $lineage ]] || { echo 'Missing Certbot lineage.' >&2; exit 1; }
[[ ${lineage##*/} == yigo-prod ]] || exit 0

cd "$(dirname "$0")/../.."
tls_dir=${YIGO_TLS_DIR:-/etc/yigo/tls}
env_file=${PROD_ENV_FILE:-.env}

compose() {
    docker compose --env-file "$env_file" -f docker-compose.prod.yml "$@"
}

cert_public_key=$(openssl x509 -in "$lineage/fullchain.pem" -noout -pubkey)
private_public_key=$(openssl pkey -in "$lineage/privkey.pem" -pubout)
[[ $cert_public_key == "$private_public_key" ]] || { echo 'TLS certificate does not match its key.' >&2; exit 1; }
openssl x509 -in "$lineage/fullchain.pem" -noout -checkend 0

install -d -m 700 "$tls_dir"
exec 9>"$tls_dir/.deploy.lock"
flock 9
running=$(compose ps --status running --quiet nginx)

for file in fullchain.pem privkey.pem; do
    path="$tls_dir/$file"
    if [[ -e $path || -L $path ]]; then
        [[ $(readlink "$path") == "current/$file" ]] ||
            { echo "Unexpected TLS file layout at $path." >&2; exit 1; }
    else
        ln -s "current/$file" "$path"
    fi
done

previous=''
if [[ -L $tls_dir/current ]]; then
    previous=$(readlink "$tls_dir/current")
fi
version=$(mktemp -d "$tls_dir/cert.XXXXXXXX")
install -m 644 "$lineage/fullchain.pem" "$version/fullchain.pem"
install -m 600 "$lineage/privkey.pem" "$version/privkey.pem"
ln -s "${version##*/}" "$version/activate"
mv -Tf "$version/activate" "$tls_dir/current"

if [[ -z $running ]]; then
    echo 'TLS files installed. nginx will read them on startup.'
    exit 0
fi

if compose exec -T nginx nginx -t && compose exec -T nginx nginx -s reload; then
    echo 'TLS files installed and nginx reload requested.'
else
    if [[ -n $previous ]]; then
        ln -s "$previous" "$version/rollback"
        mv -Tf "$version/rollback" "$tls_dir/current"
    else
        rm -- "$tls_dir/current"
    fi
    echo 'nginx certificate deployment failed.' >&2
    exit 1
fi
