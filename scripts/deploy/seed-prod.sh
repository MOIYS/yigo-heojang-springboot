#!/bin/sh
set -eu

cd "$(dirname "$0")/../.."
env_file="${PROD_ENV_FILE:-.env}"

wallet_mysql() {
    docker compose --env-file "$env_file" -f docker-compose.prod.yml exec -T mysql sh -c '
        MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --protocol=TCP --host=127.0.0.1 \
            --user="$MYSQL_USER" --database=wallet --default-character-set=utf8mb4 \
            --batch --skip-column-names --skip-reconnect
    '
}

exec 9>.env.seed-prod.lock
if ! flock -n 9; then
    echo 'Could not acquire the production seed lock.' >&2
    exit 1
fi

# All tables written by the four seed files, plus member for the initial deployment check.
seed_tables='term term_version category point_provider point_usage_place
merchant card_company card_bin card card_annual_fee performance_tier card_performance_grace
performance_exclusion card_benefit_exclusion benefit benefit_tier_limit benefit_exclusion
merchant_alias card_alias mock_card member'

empty_check() {
    for table in $seed_tables; do
        printf "SELECT '%s' FROM DUAL WHERE EXISTS (SELECT 1 FROM %s);\n" "$table" "$table"
    done
}

if ! populated=$(empty_check | wallet_mysql); then
    echo 'Could not verify that wallet is ready for initial seeding.' >&2
    exit 1
fi
if [ -n "$populated" ]; then
    printf 'Refusing to seed wallet because these tables contain rows:\n%s\n' "$populated" >&2
    exit 1
fi

for file in \
    90_seed_reference_data.sql \
    91_seed_card_benefit.sql \
    93_seed_mock_card.sql \
    94_seed_membership_usage_place.sql
do
    printf 'Loading %s\n' "$file"
    if ! wallet_mysql < "backend/db/$file" >/dev/null; then
        printf 'Seed failed: %s. Earlier statements may have committed.\n' "$file" >&2
        echo 'Preserve this volume and verify the corrected seed on a fresh empty volume.' >&2
        exit 1
    fi
done

printf 'table\trows\n'
wallet_mysql <<'SQL'
SELECT 'term', COUNT(*) FROM term
UNION ALL SELECT 'card', COUNT(*) FROM card
UNION ALL SELECT 'benefit', COUNT(*) FROM benefit
UNION ALL SELECT 'mock_card', COUNT(*) FROM mock_card
UNION ALL SELECT 'point_usage_place', COUNT(*) FROM point_usage_place
UNION ALL SELECT 'member', COUNT(*) FROM member;
SQL
