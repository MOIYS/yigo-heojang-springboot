# 성능 측정용 대량 데이터

전용 DB `wallet_perf`에 회원 1만 명 규모의 측정 데이터를 적재하고 검증합니다. 기준월과 비밀번호 해시가 같으면 언제 적재해도 같은 데이터가 만들어집니다.

아래는 로컬 MySQL에서 실행하는 예시입니다. 격리 EC2에서는 [임시 성능 서버 절차](../docs/performance-setup.md)를 따릅니다.

> 운영 DB에는 적재하지 않습니다. 이 규모의 성능 측정 결과는 아직 없습니다.

## 파일 구성

| 파일 | 역할 |
| --- | --- |
| `load-scale-seed.sh` | 실행 진입점. 대상 DB를 검사하고 적재(`load`)와 검증(`verify`)을 실행 |
| `scale-seed.sql` | 회원·보유카드·실적·혜택 사용량·알림 생성. 스크립트를 통해서만 실행 |
| `verify-scale-seed.sql` | 건수, 체크섬, 원본과의 차이, 배치 대상 카드 수 조회 |
| `k6/smoke.js` | 계정 하나로 로그인과 회원·카드·알림 조회 확인 |

## 데이터 규모

실제 트래픽이 아닌 부하 검증용 가정치입니다.

| 데이터 | 건수 | 산출식 |
| --- | ---: | --- |
| 활성 회원 | 10,000 | 원본 회원 1·2·3의 카드 데이터를 번갈아 복제하고, 회원은 모두 활성으로 생성 |
| 보유카드 | 53,335 | 3,334 × 7장 + 3,333 × 5장 + 3,333 × 4장 |
| 알림 | 505,900 | 100명 × 1,000건 + 9,900명 × 41건 |

- **실적과 혜택 사용량:** `92_seed_user_data.sql`의 2026-05·06 데이터를 기준월의 전월·당월로 옮겨 복제합니다. 거래와 결제는 복제하지 않습니다.
- **알림 순서:** 두 회원군의 알림을 섞어 발생 시각순으로 저장합니다. 모든 알림은 기준월 1일 이전에 생성된 것으로 기록합니다.
- **고정 시각:** 등록·수정 시각을 고정해 적재할 때마다 체크섬이 달라지지 않게 합니다.

## 사전 준비

- **MySQL:** `mysql:8.4.13.1` 이미지로 성능 측정 전용 컨테이너를 띄우고, 초기화된 wallet_perf DB를 생성합니다.
로컬 환경에서는 기존 yigo-mysql과의 충돌을 방지하기 위해 별도의 컨테이너 이름과 포트를 할당합니다.
  - 로컬 검증에 사용한 옵션: Docker `--memory 512m --memory-swap 1024m`, MySQL `--skip-log-bin --performance-schema=OFF`
  - 바이너리·일반·슬로우 쿼리 로그가 하나라도 켜져 있으면 적재를 시작하지 않습니다.
- **DB 계정:** `wallet_perf`의 테이블 생성·변경, 데이터 읽기·쓰기, `CREATE TEMPORARY TABLES` 권한
- **실행 도구:** Bash, Linux용 MySQL 8.0 또는 8.4 클라이언트, Flyway CLI, k6. 적재와 검증은 Linux용 MySQL 클라이언트만 지원합니다. Windows에서는 WSL의 Bash에서 Linux용 `mysql`을 사용합니다. PATH에 없으면 `MYSQL_BIN`과 `FLYWAY_BIN`에 실행 파일 경로를 지정합니다.
- **테스트 비밀번호:** 측정 계정이 함께 사용할 비밀번호를 정합니다. 적재에는 이 비밀번호의 BCrypt 해시(비용 10, 60자)를 사용합니다. 해시를 만드는 `htpasswd`는 Ubuntu에서 `sudo apt-get install -y apache2-utils`로 설치합니다. 비밀번호와 해시는 파일이나 셸 기록에 남기지 않습니다.

## 실행

모든 명령은 저장소 루트의 같은 Bash 터미널에서 실행합니다. 포트 `3307`과 기준월 `2026-12`는 예시입니다. 기준월에는 측정하는 달을 지정하고, 달이 바뀌면 빈 DB에 다시 적재합니다.

### 1. 접속 정보 설정

```bash
export DB_HOST=127.0.0.1 DB_PORT=3307 DB_NAME=wallet_perf DB_USER=wallet_scale
read -rsp 'DB 비밀번호: ' DB_PASSWORD && export DB_PASSWORD
PERF_PASSWORD_HASH=$(htpasswd -nBC 10 '' | tr -d ':\n') && export PERF_PASSWORD_HASH
```

마지막 명령은 테스트 비밀번호를 두 번 입력받아 해시를 환경변수에 저장합니다. 비밀번호와 해시는 화면에 표시되지 않습니다. `password verification error`가 나오면 두 입력이 다른 것이므로 다시 실행합니다. 이때 입력한 비밀번호를 4단계 Smoke 테스트에서 사용합니다.

### 2. 적재

```bash
bash performance/load-scale-seed.sh load 2026-12
```

  Flyway V1·V2, 기초 시드(90 → `data.sql` → 91 → 92), 대량 시드, `ANALYZE TABLE` 순서로 실행합니다. 마지막에 6개 테이블의 상태가 `OK`로 표시되면 완료입니다.

DB 이름이 다르거나 데이터가 이미 있으면 변경 없이 중단합니다. 적재 도중 실패하면 일부 데이터가 남으므로, 원인을 해결한 뒤 새로운 빈 DB에서 다시 실행합니다.

### 3. 검증

적재가 성공한 뒤 같은 기준월로 검증합니다.

```bash
bash performance/load-scale-seed.sh verify 2026-12
```

명령은 값을 출력할 뿐 합격 여부를 판정하지 않습니다. 다음 값과 직접 비교합니다.

| 출력 항목 | 기대값 |
| --- | --- |
| `scale_active_members` / `scale_cards` / `notifications` | 10000 / 53335 / 505900 |
| `scale_expenses` / `scale_payments` | 0 / 0 |
| `members_with_1000_notifications` / `members_with_41_notifications` | 100 / 9900 |
| `notification_order` (시각 역전, 같은 회원 연속) | 0, 0 |
| `notification_date_or_key_mismatches` | 0 |
| `notification_bytes`의 마지막 열 | 1 (데이터와 인덱스의 합이 버퍼 풀보다 큼) |
| `*_mismatches` 4개 항목 (누락, 초과) | 0, 0 |
| `benefit_limit_at_least_80_pct` | 3333 |
| `performance_below_80_pct` | 46668 |
| `performance_80_to_below_100_pct` | 6667 |

마지막 세 항목은 알림 배치의 판정 규칙에 해당하는 카드 수입니다.

재현성은 빈 DB 두 개에 같은 기준월과 해시로 적재한 뒤, 두 출력의 테이블별 행 수와 체크섬이 같은지 비교해 확인합니다. 해시는 같은 비밀번호로 만들어도 매번 달라지므로, 두 번째 적재에서도 1단계에서 저장한 `PERF_PASSWORD_HASH`를 그대로 사용합니다.

### 4. Smoke 테스트

검증을 마친 뒤 진행합니다. [Backend 실행 가이드](../backend/README.md)에 따라 JAR, Redis, JWT를 준비하고, 백엔드를 `wallet_perf`에 연결해 기동합니다.

```bash
DB_URL="jdbc:mysql://$DB_HOST:$DB_PORT/wallet_perf?serverTimezone=Asia/Seoul&characterEncoding=UTF-8" \
DB_USERNAME="$DB_USER" java -jar backend/target/yigo-heojang-backend.jar
```

다른 Bash 터미널에서 알림이 1,000건인 계정과 41건인 계정을 차례로 확인합니다.

```bash
read -rsp '테스트 비밀번호: ' PERF_PASSWORD && export PERF_PASSWORD
PERF_EMAILS=scale135-user-00001@example.test k6 run performance/k6/smoke.js
PERF_EMAILS=scale135-user-00101@example.test k6 run performance/k6/smoke.js
```

두 실행 모두 `checks`가 100%, `http_req_failed`가 0%여야 합니다. 백엔드 주소가 `http://localhost:8080`이 아니면 `BASE_URL`을 지정합니다.

백엔드가 매일 09:00과 09:05(KST)에 실행하는 알림 배치는 알림을 추가할 수 있습니다. 적재와 검증은 이 시간을 피해 진행합니다.

## 이전 기준선

Spring Boot 전환 전 계정 20개로 측정한 절차와 결과는 [이전 버전의 문서](https://github.com/MOIYS/yigo-heojang-springboot/blob/70e08b47446f975b51085893946e31f5f7b9d364/performance/README.md)에 있습니다. 당시 사용한 `run-k6-measurement.ps1`과 `reset-perf-data.ps1`은 계정 20개를 추가하므로 대량 데이터가 있는 DB에서 실행하지 않습니다.
