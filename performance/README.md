# k6 성능 테스트

k6를 사용하여 인증 읽기 API의 응답 시간과 처리량을 측정하고, 동일한 조건에서 변경 전후의 성능을 비교합니다.

> 현재 확정 결과는 2026-10-20에 측정한 Legacy WAR 기준선입니다. Spring Boot 전환 후 결과는 아직 측정하지 않았습니다.

성능 테스트는 운영 DB가 아닌 격리된 로컬 MySQL에서만 실행합니다.

## 측정 조건

### 고정 데이터

다음은 성능 계정 20개 전체의 데이터 건수입니다.

| 데이터 | 건수 |
| --- | ---: |
| 활성 성능 계정 | 20 |
| 활성 보유 카드 / 대표 카드 | 100 / 20 |
| 활성 알림 | 700 |
| 읽음 / 안 읽음 활성 알림 | 300 / 400 |
| 삭제 알림 | 100 |

### 부하 시나리오

| 단계 | VU | 시간 | 결과 집계 |
| --- | ---: | ---: | --- |
| Warm-up | 0 → 10 | 60초 | 제외 |
| Baseline | 10 고정 | 5분 | 포함 |
| Cool-down | 10 → 0 | 30초 | 제외 |

| Endpoint | 요청 비율 |
| --- | ---: |
| `members_me` | 15% |
| `user_cards_list` | 30% |
| `user_cards_detail` | 25% |
| `notifications_list` | 30% |

- 각 반복은 요청 하나를 선택한 뒤 0.5~1.5초 대기합니다.
- 알림 목록은 page 0/1/2를 80%/15%/5%로 선택하며 size는 10입니다.
- Setup에서 20개 계정에 로그인하고 활성 카드 ID를 조회합니다. Setup, Warm-up, Cool-down은 결과 집계에서 제외합니다.
- Baseline checks 100%, `http_req_failed` 1% 미만인 회차만 유효합니다.
- Access Token은 재발급하지 않습니다. 전체 부하 시간이 10분 이상이거나 Setup 후 Token의 남은 수명이 부족하면 측정을 중단합니다.

기준선과 비교할 때는 동일한 하드웨어, 데이터와 Seed, 부하 시나리오, k6 버전 및 3회 중앙값 산정 절차를 유지합니다. 변경된 JDK·JVM·프레임워크 환경은 결과와 함께 기록하며, 성능 차이를 특정 기술의 영향으로 단정하지 않습니다.

## 측정 방법

모든 명령은 저장소 루트에서 실행합니다.

### 1. 실행 준비

- PowerShell, Docker CLI, k6 2.2.0
- 실행 가능한 Spring Boot Backend
- Docker MySQL 8.0 및 Redis 7.2

Backend 빌드 및 인프라 구성은 [Backend 실행 가이드](../backend/README.md)를 참고합니다.

먼저 [Backend의 DB 초기화 절차](../backend/README.md#flyway)에 따라 `wallet`, `wallet_test`, `wallet_perf`를 생성합니다. Flyway는 일반 Backend 기동 시 `wallet`, Maven 통합 테스트 기동 시 기본 `wallet_test`, 아래의 성능 측정용 Backend 기동 시 `wallet_perf`에 V1을 적용합니다.

### 2. 환경변수 설정

| 환경변수 | 기본값 | 설명 |
| --- | --- | --- |
| `DB_USER` | 필수 입력 | MySQL 계정 |
| `DB_PASSWORD` | 필수 입력 | MySQL 비밀번호 |
| `PERF_PASSWORD_HASH` | 필수 입력 | 성능 계정의 BCrypt Hash |
| `PERF_PASSWORD` | 필수 입력 | 성능 계정 로그인 비밀번호 |
| `DB_CONTAINER` | `yigo-mysql` | MySQL 컨테이너 |
| `DB_NAME` | `wallet_perf` | 초기화 및 정리 스크립트가 허용하는 유일한 DB 이름 (대소문자 구분) |
| `BASE_URL` | `http://localhost:8080` | Backend 주소 |
| `PERF_EMAILS` | 미지정 | 성능 계정 이메일 목록 (쉼표 구분) |
| `PERF_ACCOUNT_COUNT` | `20` | `PERF_EMAILS` 미지정 시 계정 수 |
| `BASELINE_VUS` | `10` | Warm-up 목표 및 Baseline VU |
| `BASELINE_DURATION` | `5m` | Baseline 시간 |

```powershell
$env:DB_USER = '<MySQL 사용자>'
$env:DB_PASSWORD = '<MySQL 비밀번호>'
$env:PERF_PASSWORD = '<성능 계정 비밀번호>'
$env:PERF_PASSWORD_HASH = '<대응하는 60자 BCrypt Hash>'
```

비밀번호는 환경변수로 전달하고 저장소에 기록하지 않습니다. 스크립트는 `.env`를 자동으로 읽지 않습니다.

기준선 비교 시 `PERF_EMAILS`는 지정하지 않고 계정 수 20개, `BASELINE_VUS=10`, `BASELINE_DURATION=5m`을 유지합니다.

### 3. 데이터 준비 및 Smoke 테스트

성능 측정 전용 PowerShell 창에서 Backend 실행 가이드에 따라 JWT와 로컬 Redis 연결을 준비합니다. 호스트에서 접속할 수 있는 `wallet_perf` JDBC URL을 `DB_URL`에 지정하고 Backend를 기동합니다. `db.properties`의 DB 계정에는 `wallet_perf` 접근 권한이 필요합니다. 아래 예제는 기본 Compose 포트를 사용합니다. Flyway 로그에서 `wallet_perf` 접속과 V1 적용을 확인합니다.

```powershell
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/wallet_perf?serverTimezone=Asia/Seoul&characterEncoding=UTF-8'
java -jar .\backend\target\yigo-heojang-backend.jar
```

> 성능 측정용 터미널에 위 `DB_URL`이 남아 있으면 `mvnw test`도 `wallet_perf`에 연결합니다. 테스트는 `DB_URL`이 설정되지 않은 별도 PowerShell 창에서 실행하거나, 현재 창에서 `Remove-Item Env:DB_URL`을 실행한 뒤 시작하세요.

다른 PowerShell 창에서 2절의 환경변수를 설정합니다. `wallet_perf`를 처음 준비할 때는 기초 시드를 다음 순서로 한 번 적재합니다. 기초 시드를 이미 적재했다면 이 단계를 건너뜁니다.

```powershell
& {
    $OutputEncoding = [System.Text.UTF8Encoding]::new($false)
    $container = if ($env:DB_CONTAINER) { $env:DB_CONTAINER } else { 'yigo-mysql' }
    $previousMySqlPassword = [Environment]::GetEnvironmentVariable('MYSQL_PWD', 'Process')
    try {
        $env:MYSQL_PWD = $env:DB_PASSWORD
        foreach ($seed in @('backend/db/90_seed_reference_data.sql', 'backend/db/data.sql', 'backend/db/91_seed_card_benefit.sql')) {
            Get-Content -Raw -Encoding utf8 -LiteralPath $seed |
                docker exec -i -e MYSQL_PWD $container mysql "-u$env:DB_USER" --default-character-set=utf8mb4 wallet_perf
            if ($LASTEXITCODE -ne 0) { throw "Seed 적재 실패 ($seed)" }
        }
    } finally {
        [Environment]::SetEnvironmentVariable('MYSQL_PWD', $previousMySqlPassword, 'Process')
    }
}
```

측정이 끝날 때까지 Backend는 `wallet_perf`에 연결된 상태여야 합니다. `BASE_URL`이 이 Backend의 주소와 일치하는지 확인합니다. 측정 실행기는 성능 데이터를 다시 초기화한 뒤 Smoke 테스트를 실행합니다.

첫 번째 성능 계정으로 로그인한 뒤 1 VU가 회원정보, 카드 목록·상세, 알림 목록을 한 번씩 조회합니다.

모든 check가 성공하고 `http_req_failed`가 0인 경우에만 본 측정으로 진행하며, 초기화 또는 Smoke 테스트 실패 시 즉시 중단합니다.

### 4. 동일 조건 3회 측정

다음 명령은 데이터 초기화, Smoke 테스트, 각 회차 직전 초기화와 3회 측정을 순서대로 실행합니다.

```powershell
.\performance\run-k6-measurement.ps1
```

결과 접두어의 기본값은 `boot4-authenticated-read`입니다. `-ResultPrefix`로 다른 안전한 파일명 접두어를 지정할 수 있습니다. 시작 전에 세 회차의 JSON·텍스트 결과를 모두 검사하며, 하나라도 있으면 어떤 단계도 실행하지 않습니다.

데이터 초기화 또는 k6 실행에 실패하면 측정을 중단합니다. 실패한 회차의 원본 결과는 보존하며, 원인을 해결한 뒤 새 접두어로 3회 측정을 다시 진행합니다.

원본 JSON·텍스트는 `performance/results/raw/`에 저장하며 Git에서 제외합니다. 유효한 세 회차의 Endpoint별 응답 시간과 전체 처리량의 중앙값 및 최소~최대 범위를 기록합니다.

### 5. 테스트 데이터 정리

데이터 초기화 및 정리는 성능 계정과 관련 데이터만 대상으로 합니다.

초기화에 실패하면 기존 성능 데이터가 삭제된 상태일 수 있으므로, 원인을 해결한 뒤 초기화를 다시 실행합니다.

측정 후 성능 데이터는 자동으로 삭제되지 않습니다.

정리할 MySQL 컨테이너와 DB 이름을 확인한 뒤 독립된 정리 스크립트를 실행합니다.

```powershell
.\performance\cleanup-perf-data.ps1
```

성공 시 `targeted_accounts=20`(고정 정리 대상 수), `remaining_accounts=0`을 반환합니다.



## 측정 결과

### Legacy WAR 기준선

2026-10-20에 동일 시나리오를 세 번 실행한 결과입니다. 괄호 안은 세 회차의 최소~최대 범위이며, VU 10은 전체 부하에 적용된 값입니다.

#### 측정 환경

| 항목 | 환경 |
| --- | --- |
| 호스트 | Windows 11 |
| CPU / 메모리 | Intel Core i5-10400F (6코어 12스레드) / 15.9 GiB |
| 실행 구성 | k6·Tomcat은 호스트, MySQL·Redis는 Docker (동일 PC) |
| Backend | Apache Tomcat 9.0.119 / Oracle OpenJDK 17 |
| JVM | G1 GC, 자동 선택 Heap 256 MiB 초기 / 4,078 MiB |
| Docker Engine | 12 CPU / 7.7 GiB |
| MySQL / Redis | MySQL 8.0.46 / `redis:7.2-alpine` |
| Redis | `redis:7.2-alpine` |
| Hikari Pool | 라이브러리 기본값 사용 |
| k6 | 2.2.0 |


MySQL과 Redis는 컨테이너별 자원 제한 없이 Docker Engine 자원을 공유했습니다.

고정 데이터 검증 및 Smoke 테스트 성공 후 측정했으며, 측정 당시 CPU·메모리 사용량은 기록하지 않았습니다.

#### Endpoint별 응답 시간 (3회 중앙값)

| Endpoint | p50 | p95 | p99 | 실패율 |
| --- | ---: | ---: | ---: | ---: |
| `members_me` | 8.05ms (7.99~8.63) | 10.56ms (10.17~10.67) | 16.36ms (12.35~17.71) | 0% |
| `user_cards_list` | 8.24ms (8.20~8.71) | 10.91ms (10.81~10.94) | 19.55ms (14.76~19.60) | 0% |
| `user_cards_detail` | 8.15ms (8.11~8.65) | 10.43ms (10.40~10.81) | 19.94ms (19.57~20.94) | 0% |
| `notifications_list` | 8.22ms (8.16~8.76) | 10.91ms (10.55~11.25) | 14.23ms (14.21~21.70) | 0% |

#### 회차별 전체 처리량

| 회차 | Baseline 요청 수 | 처리량 | 실패 요청 | Checks |
| --- | ---: | ---: | ---: | ---: |
| 1 | 2,984 | 9.95 req/s | 0 | 100% |
| 2 | 2,996 | 9.99 req/s | 0 | 100% |
| 3 | 2,943 | 9.81 req/s | 0 | 100% |
| 중앙값 | 2,984 | 9.95 req/s | 0 | 100% |

세 회차 모두 유효 측정 조건을 충족했습니다. 처리량은 10 VU와 Think time이 적용된 300초 동안의 측정값이며 서버의 최대 처리량이 아닙니다.

Endpoint별 요청 수는 회차마다 달라 개별 Endpoint 처리량은 기준값으로 사용하지 않습니다. 응답 시간은 중앙값과 범위를 함께 비교합니다.

### Spring Boot

미측정 — 동일 조건 재측정 후 결과 추가 예정입니다.
