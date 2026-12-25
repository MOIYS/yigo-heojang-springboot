#!/usr/bin/env bash
set +x
set -euo pipefail

fail() {
    printf '%s\n' "$1" >&2
    exit 1
}

[[ $# -eq 3 ]] || fail 'Usage: update-dns.sh DOMAIN ZONE_ID CLOUDFLARE_INI'
domain=$1
zone_id=$2
credentials=$3
[[ $domain =~ ^[a-z0-9.-]+$ && $zone_id =~ ^[a-f0-9]{32}$ ]] ||
    fail 'Invalid DNS domain or zone ID.'
[[ -f $credentials && $(stat -c '%a' -- "$credentials") == 600 ]] ||
    fail 'Cloudflare credentials file must have mode 600.'
token=$(sed -nE 's/^[[:space:]]*dns_cloudflare_api_token[[:space:]]*=[[:space:]]*([A-Za-z0-9_-]+)[[:space:]]*$/\1/p' "$credentials")
[[ $token =~ ^[A-Za-z0-9_-]+$ ]] || fail 'Expected one Cloudflare API token in credentials file.'

imds=http://169.254.169.254/latest
imds_token=$(curl -q -fsS --max-time 5 --noproxy '*' -X PUT \
    -H 'X-aws-ec2-metadata-token-ttl-seconds: 60' "$imds/api/token" 2>/dev/null) ||
    fail 'IMDSv2 token request failed. DNS was not contacted.'
[[ -n $imds_token && $imds_token != *$'\n'* && $imds_token != *$'\r'* ]] ||
    fail 'Invalid IMDSv2 token. DNS was not contacted.'
ip=$(printf 'X-aws-ec2-metadata-token: %s\n' "$imds_token" |
    curl -q -fsS --max-time 5 --noproxy '*' --header @- "$imds/meta-data/public-ipv4" 2>/dev/null) ||
    fail 'Public IPv4 lookup failed. DNS was not contacted.'
octet='(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])'
[[ $ip =~ ^$octet\.$octet\.$octet\.$octet$ ]] ||
    fail 'IMDSv2 did not return a valid IPv4 address. DNS was not contacted.'

records="https://api.cloudflare.com/client/v4/zones/$zone_id/dns_records"
cloudflare() {
    printf 'Authorization: Bearer %s\n' "$token" |
        curl -q -fsS --max-time 20 --header @- --header 'Content-Type: application/json' "$@" 2>/dev/null
}

lookup=$(cloudflare --get --data-urlencode "name.exact=$domain" --data-urlencode 'type=A' "$records") ||
    fail 'Cloudflare lookup failed. No DNS update was sent.'
record=$(jq -ce --arg domain "$domain" '
    select(.success == true and (.result | length) == 1 and .result_info.total_count == 1)
    | .result[0] | select(.name == $domain and .type == "A" and .proxied == true)
    | select(.id | test("^[a-f0-9]{32}$"))
' <<<"$lookup" 2>/dev/null) || fail 'Expected one existing proxied A record. No DNS update was sent.'

if jq -e --arg ip "$ip" '.content == $ip' <<<"$record" >/dev/null; then
    printf 'DNS already points to %s (%s).\n' "$ip" "$domain"
    exit 0
fi

record_id=$(jq -r '.id' <<<"$record")
payload=$(jq -cn --arg ip "$ip" '{content: $ip, proxied: true}')
updated=$(cloudflare -X PATCH --data-binary "$payload" "$records/$record_id") ||
    fail 'DNS update could not be confirmed. Check the current record before retrying.'
jq -e --arg id "$record_id" --arg ip "$ip" '
    .success == true and .result.id == $id and .result.content == $ip and .result.proxied == true
' <<<"$updated" >/dev/null 2>&1 ||
    fail 'DNS update could not be confirmed. Check the current record before retrying.'
printf 'Updated proxied A record for %s to %s.\n' "$domain" "$ip"
