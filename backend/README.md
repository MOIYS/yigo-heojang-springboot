# Backend

백엔드는 Java 21과 Spring Boot 4.1.2 기반의 REST API 서버입니다. Spring MVC와 Jackson 3를 사용하며 기존 JSON 응답 형식을 유지하도록 호환 설정을 적용했습니다.

## 요구 환경

- JDK 21
- MySQL 8.4
- Redis 7.2 
- Docker 및 Docker Compose (컨테이너 실행 시)

MySQL과 Redis는 Docker Compose로 실행할 수 있으며, Maven은 저장소에 포함된 Maven Wrapper를 사용하므로 별도로 설치할 필요가 없습니다.

## 환경 설정

| 파일 | 역할 |
| --- | --- |
| `src/main/resources/db.properties` | DB, SMTP, CORS, 챗봇 연결 설정 |
| `src/main/resources/redis.properties` | Redis 연결, 커넥션 풀, 캐시·분산 락 TTL 설정 |
| `.env` | Docker Compose가 MySQL, Redis, Backend, Grafana에 전달하는 값 |
| `src/main/resources/application.yml` | Jackson 호환 설정과 MVC 필터 설정 |
| [`application-prod.properties.example`](application-prod.properties.example) | 운영 기동에 사용하는 설정 키와 대응 환경변수 목록 |

저장소의 예제 파일을 복사한 뒤 로컬 환경에 맞게 값을 변경합니다. `.env`는 Docker Compose를 사용할 때만 필요합니다.

```powershell
cd backend
Copy-Item src/main/resources/db.properties.example src/main/resources/db.properties
Copy-Item src/main/resources/redis.properties.example src/main/resources/redis.properties
Copy-Item .env.example .env
```

Docker Compose는 `.env`에서 다음 값을 읽습니다.

| 환경변수 | 용도 |
| --- | --- |
| `MYSQL_ROOT_PASSWORD` | MySQL root 비밀번호 |
| `REDIS_PASSWORD` | Redis 비밀번호 |
| `JWT_ACCESS_TOKEN_SECRET` | Access Token 서명 키 |
| `GRAFANA_ADMIN_PASSWORD` | 모니터링 실행 시 필수인 Grafana 초기 `admin` 계정 비밀번호 |

JWT Access Token은 HS256으로 서명하고 검증합니다. Secret은 UTF-8 기준 최소 32바이트여야 합니다. `.env`, `db.properties`, `redis.properties`에는 실제 값을 저장하되 커밋하지 않습니다. Spring Boot는 `.env`를 직접 읽지 않습니다. SMTP 속성은 기동에 필요하며, 실제 SMTP 계정은 이메일 기능을 사용할 때 필요합니다.

로컬 JAR에서는 DB·Redis 호스트로 `localhost`를 사용하고, Docker Compose에서는 각각 `mysql`, `redis`를 사용합니다.

### 환경변수로 기동

`db.properties`와 `redis.properties` 없이 기동하려면 예시 파일에 표시된 필수 환경변수를 실행 프로세스에 주입한 뒤 `java -jar target/yigo-heojang-backend.jar`를 실행합니다. 비밀값에는 운영 환경의 시크릿을 주입합니다. 접속 파일이 있으면 기존처럼 읽고, 환경변수가 파일 설정에 우선합니다. 필수 값이 빠지면 기동에 실패합니다.

HTTPS 환경에서는 `AUTH_REFRESH_TOKEN_COOKIE_SECURE=true`로 Refresh Token 쿠키의 Secure 속성을 켭니다. 기본값은 `false`입니다. 운영 Origin과 프록시 헤더 설정은 예시 파일을 참고합니다.


## 실행 방법

### 로컬 실행

로컬 MySQL과 Redis를 실행하고 JWT Access Token Secret을 현재 PowerShell 프로세스에 설정합니다.

```powershell
$env:JWT_ACCESS_TOKEN_SECRET = '<32바이트 이상의 로컬 Access Token Secret>'
.\mvnw.cmd clean package
java -jar .\target\yigo-heojang-backend.jar
```

### Docker Compose 실행

`db.properties`와 `redis.properties`의 호스트와 비밀번호를 Docker 환경에 맞춘 뒤 JAR를 빌드합니다.
Backend만 확인할 때는 MySQL, Redis, Backend 서비스만 실행합니다.

**경고** 기존 MySQL 8.0 볼륨을 8.4로 기동하면 같은 볼륨을 8.0에서 다시 사용할 수 없습니다. 아래 명령을 실행하기 전에 8.0 데이터를 백업합니다. [MySQL 다운그레이드 경로](https://dev.mysql.com/doc/refman/8.4/en/downgrading.html)

```powershell
.\mvnw.cmd clean package
docker compose up -d mysql redis backend
```

AI Server까지 실행하려면 `chatbot.base-url`을 `http://chatbot:8000`으로 설정하고 `../ai-server/.env`를 준비한 뒤 `docker compose up -d`를 실행합니다. 상세 설정은 이 문서에서 다루지 않습니다.

설정 파일은 JAR에 포함됩니다. 설정을 변경하거나 JAR를 다시 빌드한 경우 Backend 컨테이너를 재생성합니다.

```powershell
docker compose stop backend
.\mvnw.cmd clean package
docker compose up -d --force-recreate backend
```

기동 여부는 인증이 필요 없는 약관 API로 확인합니다.

```powershell
curl.exe http://localhost:8080/api/terms
```

### 상태와 Prometheus 지표

관리 포트 `8081`에서 `/actuator/health`는 종합 상태를, `/actuator/prometheus`는 지표를 반환합니다. Compose에서는 관리 포트를 호스트에 매핑하지 않으며, 같은 Compose 네트워크의 수집기는 `http://backend:8081/actuator/prometheus`로 접근할 수 있습니다. JAR를 직접 배포할 때는 관리 포트 접근을 내부 네트워크로 제한합니다.

모니터링을 함께 실행하려면 위 Docker Compose 실행 절차대로 JAR와 `../ai-server/.env`를 준비하고, `backend/.env`에 `GRAFANA_ADMIN_PASSWORD`를 설정합니다. `backend` 디렉터리에서 다음 명령을 실행합니다.

```powershell
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d
```

- [Prometheus](http://127.0.0.1:9090)에서 `up{job="backend"}` 값이 `1`인지 확인합니다. 지표는 15초마다 수집되며 7일간 보관됩니다.
- [Grafana](http://127.0.0.1:3000)에 `admin`과 설정한 비밀번호로 로그인합니다. `JVM (Micrometer)` 대시보드에서 `yigo-heojang-backend`의 JVM 지표, URI별 p95·p99 응답 시간, HikariCP 커넥션 풀을 확인할 수 있습니다.

대시보드는 Michael Weirauch의 [JVM (Micrometer) 4701 리비전 10](https://grafana.com/grafana/dashboards/4701-jvm-micrometer/)을 바탕으로 구성했습니다.

모니터링 메모리 사용량은 Grafana 대시보드를 연 상태에서 `GET /api/terms`를 200회 호출하는 동안 `docker stats --no-stream yigo-prometheus yigo-grafana`로 측정합니다.

## 데이터베이스 초기화

### Flyway

일반 애플리케이션은 `wallet`, Maven 통합 테스트는 기본적으로 `wallet_test`를 사용합니다. Flyway는 기동 시 접속한 빈 DB에 `src/main/resources/db/migration`의 V1을 적용합니다. 기존 수동 생성 DB는 자동으로 baseline하지 않으며, Seed SQL은 별도로 적재합니다.

MySQL 볼륨을 처음 초기화할 때 Compose는 `wallet`을 만들고, `docker/mysql/init/01-create-databases.sql`로 `wallet_test`와 `wallet_perf`를 생성합니다. 기존 볼륨에서는 `backend` 디렉터리에서 같은 SQL을 실행합니다. 이미 존재하는 DB는 유지됩니다.

```powershell
Get-Content -Raw docker/mysql/init/01-create-databases.sql |
  docker exec -i yigo-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --user=root'
```

```bash
docker exec -i yigo-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --user=root' \
  < docker/mysql/init/01-create-databases.sql
```

### Seed 데이터

전체 시연 데이터는 다음 순서로 적재합니다.

```text
Flyway V1 → 90_seed_reference_data.sql → data.sql → 91_seed_card_benefit.sql
          → 92_seed_user_data.sql → 93_seed_mock_card.sql → 94_seed_membership_usage_place.sql
```

| 파일 | 역할 |
| --- | --- |
| `90_seed_reference_data.sql` | 약관·카테고리·포인트 제공사·사용처 기준 데이터 |
| `data.sql` | 테스트 회원·인증·약관 동의·포인트·멤버십 이용 데이터 |
| `91_seed_card_benefit.sql` | 카드·가맹점·실적 구간·혜택 마스터 |
| `92_seed_user_data.sql` | 보유 카드·소비·결제·월별 계산 상태 |
| `93_seed_mock_card.sql` | 카드 등록 시연과 Newman용 가상 카드 번호 |
| `94_seed_membership_usage_place.sql` | 멤버십 사용처와 공식 사이트 |

```powershell
$seedFiles = @('db/90_seed_reference_data.sql', 'db/data.sql', 'db/91_seed_card_benefit.sql', 'db/92_seed_user_data.sql', 'db/93_seed_mock_card.sql', 'db/94_seed_membership_usage_place.sql')

foreach ($seedFile in $seedFiles) {
  Get-Content -Raw $seedFile |
    docker exec -i yigo-mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" --default-character-set=utf8mb4 wallet'
  if ($LASTEXITCODE -ne 0) { throw "Seed 적재 실패: $seedFile" }
}
```

일반 CI는 `92_seed_user_data.sql`까지, Newman CI는 `93_seed_mock_card.sql`까지 적재합니다.

포트폴리오 데모처럼 접근이 제한된 배포 환경에서 빈 DB를 준비할 때는 `Flyway → 90_seed_reference_data.sql → 91 → 93 → 94` 순서로 적재합니다. `93`은 카드 등록 시연용 가상 번호를 제공합니다. 초기 시드 직후 `member`와 `refresh_token`은 비어 있습니다.

### 운영 게스트 데모 데이터 활성화

운영 기준 데이터 적재를 마친 뒤 게스트 계정과 최근 5개월 데모 데이터를 준비합니다. 사전에 운영 Compose와 백엔드 이미지가 배포되어 있어야 하며, 저장소 루트에서 `scripts/deploy/seed-prod.sh`가 성공했는지 확인합니다.

1. 운영 Compose에 쓰는 `.env`에 `DEMO_GUEST_ENABLED=true`를 설정합니다. 기본값은 `false`입니다.
2. 같은 저장소 루트에서 `sudo sh scripts/deploy/up-prod.sh backend`를 실행합니다. `sudo docker compose --env-file .env -f docker-compose.prod.yml logs --tail=50 backend`에 `게스트 데모 데이터 갱신 완료`가 표시되면 게스트 계정과 당일 데모 데이터가 준비된 상태입니다.
3. 이후 백엔드는 매일 KST 자정에 갱신합니다. 당일 갱신 전에 서버가 내려가 있었다면 다음 기동 때 갱신합니다.

완료 로그가 없으면 2단계와 같은 백엔드 로그에서 다음 메시지를 확인합니다.

- WARN `게스트 데모 데이터 갱신 건너뜀. 기준 데이터 부족`이 있으면 `missing`에 표시된 유형을 기준으로 초기 시드 적재 결과를 확인합니다. 부분 적재가 확인되면 [운영 설치 절차](../docs/production-setup.md#8-첫-기동-초기-db-확인과-시드)에 따라 볼륨을 보존하고, 누락 데이터를 복구한 뒤 백엔드를 재기동합니다.
- ERROR `게스트 데모 데이터 갱신에 실패했습니다.`가 있으면 이어지는 예외에서 실패 원인을 확인합니다. 원인을 해결한 뒤 백엔드를 재기동해 완료 로그를 확인합니다.
- 두 로그가 모두 없으면 다음 명령의 출력이 `true`인지 확인합니다. 값이 다르면 1~2단계를 다시 진행합니다. 값이 `true`라면 MySQL에서 `SELECT last_refreshed_on FROM guest_demo_refresh WHERE id = 1;`을 실행합니다. KST 기준 오늘 날짜가 나오면 당일 갱신이 이미 완료된 상태입니다. 오늘 날짜가 없으면 백엔드 기동 로그에서 Flyway 적용 또는 DB 연결 오류를 확인합니다.

  ```bash
  sudo docker compose --env-file .env -f docker-compose.prod.yml exec -T backend printenv DEMO_GUEST_ENABLED
  ```

<details>
<summary>기존 Docker DB를 삭제하고 V1부터 다시 적용하기</summary>

다음 명령은 `wallet` DB의 모든 데이터를 삭제합니다. 필요한 데이터를 먼저 백업하고 대상 컨테이너와 DB 이름을 확인합니다.

```powershell
docker compose stop backend
docker exec yigo-mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "DROP DATABASE IF EXISTS wallet; CREATE DATABASE wallet CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"'
```

이후 일반 실행 절차로 Backend를 기동하면 Flyway V1이 적용됩니다.

</details>

## 테스트

### 단위·통합 테스트와 JaCoCo

통합 테스트에는 MySQL 8.4와 Redis 7.2가 필요합니다. 호스트에서 Maven을 실행할 때는 `db.properties`와 `redis.properties`에 호스트에서 접속할 수 있는 주소를 사용합니다. 기본 JDBC URL은 `db.properties`의 호스트·포트·옵션을 유지하고 DB 이름만 `wallet_test`로 바꿉니다. 기존 DB 계정에 `wallet_test` 접근 권한이 필요합니다. 명시적으로 지정한 `DB_URL` 또는 `-Ddb.url`이 기본 URL보다 우선합니다.

`backend-test` CI도 빈 `wallet_test`에서 시작합니다. 테스트 컨텍스트가 기동될 때 Flyway가 V1을 적용하고, 테스트는 기존 픽스처를 사용합니다. 테스트 데이터는 트랜잭션 롤백 또는 테스트 종료 후 정리합니다.
JWT는 `src/test/resources/jwt.properties`의 테스트 전용 값을 사용합니다.

```powershell
.\mvnw.cmd -B test
```

JaCoCo 리포트는 `target/site/jacoco/`에 HTML(`index.html`)과 XML(`jacoco.xml`)로 생성되며,
CI에서는 `backend-jacoco-report` Artifact로 업로드합니다.

### 알림 배치 수동 실행

두 배치는 `Asia/Seoul` 기준 매일 09:00(실적 부족)과 09:05(혜택 한도)에 자동 실행됩니다.
실행 시각을 기다리지 않고 알림 생성 흐름을 확인할 수 있도록 `local` 프로파일에서만 즉시 실행 API를 등록합니다.
알림 정책은 [알림 규칙](../docs/notification-rules.md)을 참고합니다.

```powershell
java -jar .\target\yigo-heojang-backend.jar --spring.profiles.active=local
curl.exe -X POST -H "Authorization: Bearer <ACCESS_TOKEN>" `
  http://localhost:8080/api/admin/notifications/batch/performance-shortage/run
```

- 지원 jobName: `performance-shortage`, `benefit-limit`
- 배치는 호출한 회원이 아닌 전체 회원을 대상으로 실행됩니다.
- API의 성공 응답만으로 실제 배치 실행 및 알림 저장 여부를 판단할 수 없습니다. 처리 결과는 서버 로그(`배치 완료 - 후보 N건, 저장 N건`)에서 확인합니다. 
- 실행 중에 같은 배치를 다시 호출하면 Redis 락 때문에 건너뛰며, 완료 후 재호출하면 다시 실행됩니다. 
- 이미 저장된 알림은 중복 저장되지 않습니다.

> **보안 주의**: Access Token은 필요하지만 관리자 권한은 확인하지 않아, 활성 회원이면 누구나 실행할 수 있습니다.
> 공유 개발 서버나 운영 환경에서는 `local` 프로파일을 활성화하지 않습니다.

<details>
<summary>기준일 변경 (실적 부족 배치 확인용)</summary>

실적 부족 배치는 말일 7일 전과 3일 전에만 후보를 계산합니다.
`local` 프로파일에서 JVM 옵션으로 기준일을 옮길 수 있으며, Spring 인수(`--test.clock.date`)로는 적용되지 않습니다.

```powershell
java -Dtest.clock.date=2026-11-23 -jar .\target\yigo-heojang-backend.jar --spring.profiles.active=local
```
기준일은 JVM 옵션(-Dtest.clock.date)으로 지정하며, Spring 실행 인수(--test.clock.date)로는 적용되지 않습니다. 알림 배치, 배치 락, 간편 비밀번호 잠금에 영향을 줍니다.
</details>
