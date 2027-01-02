#!/usr/bin/env bash
set +x
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

fail() {
    printf '%s\n' "$1" >&2
    exit 1
}

mode=${1:-}
base_month=${2:-}
if [[ $# != 2 || ! $mode =~ ^(load|verify)$ || ! $base_month =~ ^[0-9]{4}-(0[1-9]|1[0-2])$ ]]; then
    fail 'Usage: bash performance/load-scale-seed.sh {load|verify} YYYY-MM'
fi
(( 10#${base_month:0:4} >= 1001 )) || fail 'The base year must be at least 1001.'

if [[ $mode == load ]]; then
    seed_sql=performance/scale-seed.sql
    notification_batch=$(sed '1,/^-- Notification batch$/d' "$seed_sql")
    [[ $notification_batch =~ [^[:space:]] ]] \
        || fail 'Notification batch is empty. Check the marker and LF line endings in performance/scale-seed.sql.'
fi

database=${DB_NAME-wallet_perf}
[ "$database" = wallet_perf ] || fail 'DB_NAME must be exactly wallet_perf.'
db_host=${DB_HOST:-127.0.0.1}
db_port=${DB_PORT:-3306}
[[ $db_host =~ ^[a-zA-Z0-9][a-zA-Z0-9.-]*$ && $db_port =~ ^[0-9]{1,5}$ ]] \
    || fail 'Use an IPv4 address or hostname and a numeric DB_PORT.'
: "${DB_USER:?Set DB_USER to the wallet_perf database account.}"
: "${DB_PASSWORD:?Set DB_PASSWORD through the environment.}"

mysql_cmd=("${MYSQL_BIN:-mysql}" --no-defaults --protocol=TCP
    --host="$db_host" --port="$db_port" --user="$DB_USER" --database="$database"
    --default-character-set=utf8mb4 --batch --raw --skip-column-names --skip-reconnect)

# --no-defaults still reads the login path file. Redirect it to a private,
# empty directory because some MySQL 8.0 clients lack --no-login-paths.
login_directory=$(mktemp -d)
lock_pid=
cleanup() {
    if [[ -n $lock_pid ]]; then
        kill "$lock_pid" 2>/dev/null || true
    fi
    rmdir -- "$login_directory"
}
trap cleanup EXIT
export MYSQL_TEST_LOGIN_FILE="$login_directory/.mylogin.cnf"
export MYSQL_PWD=$DB_PASSWORD
[ "$("${mysql_cmd[@]}" -e 'SELECT DATABASE()')" = wallet_perf ] \
    || fail 'The connected database must be exactly wallet_perf.'

if [[ $mode == verify ]]; then
    { printf "SET @base_date = DATE('%s-01');\n" "$base_month"; cat performance/verify-scale-seed.sql; } \
        | "${mysql_cmd[@]}"
    exit
fi

hash_pattern='^\$2[aby]\$10\$[./A-Za-z0-9]{53}$'
[[ ${PERF_PASSWORD_HASH:-} =~ $hash_pattern ]] \
    || fail 'PERF_PASSWORD_HASH must be a 60-character BCrypt hash with cost 10.'
password_hash=$PERF_PASSWORD_HASH
unset PERF_PASSWORD_HASH

# Keep one connection open for the duration of the load, including Flyway.
coproc seed_lock { exec "${mysql_cmd[@]}" --unbuffered; }
lock_pid=$seed_lock_PID
printf "SELECT GET_LOCK('wallet_perf:scale-seed', 0);\n" >&"${seed_lock[1]}"
read -r -t 15 -u "${seed_lock[0]}" lock_result && [[ $lock_result == 1 ]] \
    || fail 'Could not acquire the wallet_perf seed lock.'

[[ $("${mysql_cmd[@]}" -e 'SELECT @@log_bin OR @@general_log OR @@slow_query_log') == 0 ]] \
    || fail 'Disable binary, general and slow query logging on the dedicated seed server.'

# Check every existing table with EXISTS so that even one row blocks a load.
empty_checks=$("${mysql_cmd[@]}" <<'SQL'
SELECT CONCAT('SELECT ', QUOTE(TABLE_NAME), ' FROM DUAL WHERE EXISTS (SELECT 1 FROM `',
              REPLACE(TABLE_NAME, '`', '``'), '`);')
FROM information_schema.TABLES
WHERE BINARY TABLE_SCHEMA = 'wallet_perf' AND TABLE_TYPE = 'BASE TABLE';
SQL
)
populated=$("${mysql_cmd[@]}" <<< "$empty_checks")
[[ -z $populated ]] || fail "Database already contains data in: $populated"

printf '%s\n' 'Applying Flyway V1 and V2'
FLYWAY_URL="jdbc:mysql://$db_host:$db_port/wallet_perf" \
FLYWAY_USER="$DB_USER" FLYWAY_PASSWORD="$DB_PASSWORD" \
FLYWAY_LOCATIONS="filesystem:$(pwd)/backend/src/main/resources/db/migration" \
    "${FLYWAY_BIN:-flyway}" -target=2 migrate

for seed_file in 90_seed_reference_data.sql data.sql 91_seed_card_benefit.sql 92_seed_user_data.sql; do
    printf 'Loading %s\n' "$seed_file"
    "${mysql_cmd[@]}" < "backend/db/$seed_file"
done

printf '%s\n' 'Loading scale seed and analyzing tables'
{
    printf "SET @base_date = DATE('%s-01'), @seed_hash = '%s';\n" "$base_month" "$password_hash"
    sed '/^-- Notification batch$/,$d' "$seed_sql"
    for ((offset = 0; offset < 505900; offset += 10000)); do
        printf 'SET @notification_offset = %d;\n%s\n' "$offset" "$notification_batch"
    done
    printf '%s\n' 'ANALYZE TABLE member, user_card, user_card_monthly_state, user_benefit_usage,' \
        'user_card_benefit_selection, notification;'
} | "${mysql_cmd[@]}"
