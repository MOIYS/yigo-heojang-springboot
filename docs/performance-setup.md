# 운영 서버와 동일한 사양의 임시 성능 테스트 서버 구축

운영과 같은 메모리·스왑 한도와 JVM 최대 힙을 가진 임시 EC2에 대량 데이터를 적재하고, Smoke와 모니터링을 확인한 뒤 서버를 삭제합니다. 완료하면 배포 SHA, 검증 결과, 운영 전후 비교값, 임시 자원 삭제 결과가 남습니다.

각 작업은 **설명 → 명령 → 정상 결과** 순서로 적습니다. 자주 생기는 문제가 있으면 **실패 시**를 덧붙입니다. 실행 위치는 세 가지입니다.

| 표기 | 실행 위치 |
| --- | --- |
| **[내 PC]** | 저장소 루트의 PowerShell 7 |
| **[서버]** | SSH로 접속한 임시 서버의 Bash. 3단계부터 같은 세션을 유지 |
| **[콘솔]** | AWS 또는 Cloudflare 웹 콘솔 |

## 사전 준비

- **권한:** AWS 서울 리전에서 전용 인스턴스·보안 그룹·키 페어를 만들고 삭제할 권한. 운영 서버와 Cloudflare DNS는 조회만 합니다.
- **내 PC 도구:** PowerShell 7, Git, SSH, k6, `nmap`
- **네트워크:** 보안 그룹에 허용할 공인 IPv4와, 차단을 확인할 다른 공인 IPv4(예: 휴대폰 핫스팟)
- **이미지:** [GHCR 절차](ghcr-publishing.md)를 끝내고 `verified SHA`로 출력된 전체 SHA를 기록합니다. 이미 공개된 패키지는 새 태그도 바로 공개되므로 `push.ps1` 실행 전에 공개 승인을 받습니다.
- **테스트 비밀번호:** 5.3에서 해시를 만들 때와 6.2 Smoke에서 같은 값을 사용합니다. 비밀번호와 해시는 파일이나 셸 이력에 저장하지 않습니다.

## 1. 운영 상태 기록

작업 전후를 비교해 운영에 영향이 없었는지 확인하기 위한 기록입니다.

### 1.1 도메인 레코드 기록

**[콘솔]** Cloudflare의 `moiys.cloud → DNS → Records`에서 `doori` A 레코드의 **Content** 값을 기록합니다.

**정상 결과:** 운영 서버의 공인 IPv4가 표시됩니다.

### 1.2 컨테이너 시작 시각 기록

**[내 PC]** 운영 컨테이너의 이름과 시작 시각을 읽어 파일로 저장합니다. 운영 서버의 상태는 바꾸지 않습니다.

```powershell
ssh '<운영 SSH 대상>' 'cd /opt/yigo && sudo docker inspect --format "{{.Name}} {{.State.StartedAt}}" $(sudo docker compose --env-file .env -f docker-compose.prod.yml ps -aq) | sort' > prod-before.txt
Get-Content prod-before.txt
```

**정상 결과:** 컨테이너마다 이름과 시작 시각이 한 줄씩 표시됩니다. 이 파일은 8.3에서 사용하므로 커밋하지 않고 보관합니다.

## 2. 서버 생성

### 2.1 인스턴스 시작

**[콘솔]** [운영 설치 절차의 EC2 생성](production-setup.md#3-ec2와-첫-ssh-연결)을 참고하되 아래 값을 사용합니다. 키 페어와 보안 그룹은 `yigo-prod`를 선택하지 않고 새로 만듭니다.

| 설정 | 값 |
| --- | --- |
| 리전 / AMI | 서울 / Canonical Ubuntu Server 24.04 LTS, x86_64 |
| 인스턴스 / 스토리지 | `t3.small` / 루트 `gp3` 20GiB, 종료 시 삭제 켜기 |
| 네트워크 / IMDS | 퍼블릭 서브넷과 공인 IPv4 / IMDSv2 토큰 필수 |
| 보안 그룹 | 전용 그룹. 인바운드는 TCP 22·8080을 지정 IPv4 `/32`에만 허용 |
| 키 페어 | 이번 서버 전용 |

**정상 결과:** 인스턴스가 `Running`이고 상태 검사를 통과합니다. 공인 IPv4, 인스턴스·EBS·보안 그룹 ID, 키 페어 이름을 기록합니다.

### 2.2 SSH 접속

**[내 PC]** AWS 시스템 로그의 ED25519 호스트 키 지문과 첫 접속 때 표시되는 지문이 같을 때만 연결을 승인합니다.

```powershell
ssh -i '<임시 키>' 'ubuntu@<임시 IPv4>'
```

**정상 결과:** `ubuntu@ip-...` 프롬프트가 표시됩니다.

**실패 시:** 키 파일 권한 오류는 [운영 설치 절차의 개인 키 권한과 연결](production-setup.md#개인-키-권한과-연결)을 따릅니다.

## 3. 프로그램과 배포 파일 설치

### 3.1 스왑과 Docker 설치

**[서버]** [운영 설치 절차의 5단계](production-setup.md#5-스왑-docker-certbot-설치)에 따라 2GiB 스왑, `Asia/Seoul` 시간대, Docker Engine·Compose를 설정합니다. Certbot은 설치하지 않습니다.

```bash
swapon --show
timedatectl show -p Timezone
sudo docker compose version
```

**정상 결과:** 스왑 약 2GiB, `Timezone=Asia/Seoul`, Compose 버전이 표시됩니다.

### 3.2 적재 도구 설치

**[서버]** MySQL 클라이언트와 [Flyway CLI](https://documentation.red-gate.com/flyway/reference/usage/command-line) 12.11.0, [Connector/J](https://documentation.red-gate.com/flyway/reference/database-driver-reference/mysql) 8.4.0을 설치합니다.

```bash
sudo apt-get update && sudo apt-get install -y apache2-utils ca-certificates curl git jq mysql-client

flyway_dir="$HOME/.local/opt/flyway-12.11.0"
mkdir -p "$flyway_dir"
(
  set -o pipefail
  curl -fsSL https://download.red-gate.com/maven/release/com/redgate/flyway/flyway-commandline/12.11.0/flyway-commandline-12.11.0-linux-x64.tar.gz |
    tar -xz -C "$flyway_dir" --strip-components=1
) && curl -fsSL https://repo.maven.apache.org/maven2/com/mysql/mysql-connector-j/8.4.0/mysql-connector-j-8.4.0.jar \
  -o "$flyway_dir/drivers/mysql-connector-j-8.4.0.jar" && export PATH="$flyway_dir:$PATH"

mysql --version
flyway -v
```

**정상 결과:** MySQL 클라이언트는 `8.0` 계열, Flyway는 `12.11.0`으로 표시됩니다.

### 3.3 저장소 내려받기

**[서버]** 배포 브랜치를 내려받고 게시한 이미지와 같은 커밋으로 고정합니다.

```bash
sudo git clone --branch '<배포 브랜치>' https://github.com/MOIYS/yigo-heojang-springboot.git /opt/yigo-perf
cd /opt/yigo-perf
sudo git switch --detach '<배포 SHA>'
sudo git rev-parse HEAD
```

**정상 결과:** 출력된 SHA가 사전 준비에서 기록한 이미지 SHA와 같습니다.

## 4. 비밀값과 Compose 설정

운영 `.env`, 인증서, Cloudflare 토큰은 가져오지 않습니다. `yigo-dns-update.service`는 운영 도메인을 임시 서버로 돌릴 수 있으므로 설치하지 않습니다.

### 4.1 환경 파일 작성

**[서버]** root만 읽을 수 있는 파일을 만들고 편집기로 엽니다.

```bash
sudo install -d -m 700 /etc/yigo-perf
sudo touch /etc/yigo-perf/compose.env
sudo chmod 600 /etc/yigo-perf/compose.env
sudoedit /etc/yigo-perf/compose.env
sudo stat -c '%a %n' /etc/yigo-perf/compose.env
```

편집기에 아래 내용을 입력합니다. `<새 ...>` 다섯 개에는 `openssl rand -hex 32`를 각각 따로 실행한 값을 넣습니다.

```dotenv
IMAGE_SHA=<배포 SHA>
APP_DOMAIN=perf.invalid
TLS_CERT_DIR=/etc/yigo-perf/unused-tls
MYSQL_USER=wallet_scale
MYSQL_ROOT_PASSWORD=<새 DB root 비밀값>
MYSQL_PASSWORD=<새 DB 앱 비밀값>
REDIS_PASSWORD=<새 Redis 비밀값>
JWT_ACCESS_TOKEN_SECRET=<새 32바이트 이상 JWT 비밀값>
GRAFANA_ADMIN_PASSWORD=<새 Grafana 비밀값>
MAIL_HOST=mail.invalid
MAIL_PORT=587
MAIL_USERNAME=unused@example.invalid
MAIL_PASSWORD=unused
MAIL_FROM=unused@example.invalid
DEMO_GUEST_ENABLED=false
```

**정상 결과:** 저장하고 편집기를 닫으면 `600 /etc/yigo-perf/compose.env`가 표시됩니다.

### 4.2 운영과 자원 한도 비교

**[서버]** 이후 사용할 `perf` 명령을 정의하고, 서비스별 메모리·스왑 한도와 JVM 옵션을 운영 구성과 비교합니다.

```bash
export PERF_PROJECT=yigo-perf-135
base() { sudo docker compose --env-file /etc/yigo-perf/compose.env -p "$PERF_PROJECT" -f docker-compose.prod.yml "$@"; }
perf() { base -f docker-compose.perf.yml "$@"; }
limits() { jq -S '.services | map_values({mem_limit, memswap_limit, JAVA_TOOL_OPTIONS: .environment.JAVA_TOOL_OPTIONS})'; }
base config --quiet && perf config --quiet &&
  diff -u <(base config --format json | limits) <(perf config --format json | limits)
```

**정상 결과:** 아무것도 출력되지 않습니다.

**실패 시:** `... is required`가 나오면 4.1에서 비어 있는 값을 채웁니다.

## 5. DB 기동과 대량 데이터 적재

알림 배치가 매일 09:00과 09:05(KST)에 실행됩니다. 5단계 전체가 이 시간과 겹치지 않게 시작합니다.

### 5.1 MySQL과 Redis 기동

**[서버]** 현재 시각을 확인하고 이미지를 받은 뒤 DB부터 실행합니다.

```bash
date
perf pull mysql redis backend prometheus grafana
perf up -d --wait --wait-timeout 120 mysql redis
perf ps mysql redis
```

**정상 결과:** 두 서비스가 `healthy`로 표시됩니다.

### 5.2 DB 연결 확인

**[서버]** 적재에 사용할 접속 정보를 설정하고 Flyway로 연결을 확인합니다. DB 비밀번호는 4.1의 `MYSQL_PASSWORD` 값입니다.

```bash
export DB_NAME=wallet_perf DB_PORT=3306 DB_USER=wallet_scale
export DB_HOST=$(sudo docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$(perf ps -q mysql)")
export BASE_MONTH=$(TZ=Asia/Seoul date +%Y-%m)
read -rsp 'DB 앱 비밀번호: ' DB_PASSWORD && export DB_PASSWORD
FLYWAY_URL="jdbc:mysql://$DB_HOST:$DB_PORT/wallet_perf" \
  FLYWAY_USER="$DB_USER" FLYWAY_PASSWORD="$DB_PASSWORD" \
  FLYWAY_LOCATIONS="filesystem:$PWD/backend/src/main/resources/db/migration" \
  flyway -target=2 info
```

**정상 결과:** DB가 `wallet_perf`이고 V1·V2가 `Pending`으로 표시됩니다.

### 5.3 비밀번호 해시 생성

**[서버]** 테스트 비밀번호를 두 번 입력해 BCrypt 해시를 환경변수에 저장합니다.

```bash
PERF_PASSWORD_HASH=$(htpasswd -nBC 10 '' | tr -d ':\n') && export PERF_PASSWORD_HASH
```

**정상 결과:** 입력 요청 두 번 외에는 아무것도 출력되지 않습니다.

**실패 시:** `password verification error`는 두 입력이 다르다는 뜻이므로 다시 실행합니다.

### 5.4 적재와 검증

**[서버]** 빈 DB에 테이블과 데이터를 만들고, 적재가 성공하면 이어서 검증합니다.

```bash
bash performance/load-scale-seed.sh load "$BASE_MONTH" &&
  unset PERF_PASSWORD_HASH &&
  bash performance/load-scale-seed.sh verify "$BASE_MONTH"
```

**정상 결과:** 6개 테이블의 `ANALYZE TABLE` 상태가 `OK`이고, 이어지는 검증 출력이 [기대값](../performance/README.md#3-검증)과 모두 같습니다.

**실패 시:** 백엔드를 실행하지 않고 [빈 DB로 다시 적재](#빈-db로-다시-적재)합니다.

### 5.5 나머지 서비스 기동

**[서버]** 입력한 비밀값을 지우고 백엔드와 모니터링을 실행합니다.

```bash
unset PERF_PASSWORD_HASH DB_PASSWORD
perf up -d --wait --wait-timeout 120 mysql redis backend prometheus grafana
perf exec -T prometheus wget -qO- http://backend:8081/actuator/health
```

**정상 결과:** `{"status":"UP"}`이 표시됩니다.

**실패 시:** 백엔드가 아직 시작 중일 수 있습니다. `perf logs --tail 100 backend`에서 `Started WalletApplication`을 확인하고 마지막 명령을 다시 실행합니다.

## 6. Smoke와 외부 포트 확인

### 6.1 SSH 터널 열기

**[내 PC]** 새 PowerShell 창에서 실행하고 7단계가 끝날 때까지 닫지 않습니다.

```powershell
ssh -N -o ExitOnForwardFailure=yes -i '<임시 키>' `
  -L 127.0.0.1:18080:127.0.0.1:8080 `
  -L 127.0.0.1:19090:127.0.0.1:9090 `
  -L 127.0.0.1:13000:127.0.0.1:3000 'ubuntu@<임시 IPv4>'
```

**정상 결과:** 아무것도 출력되지 않고 실행 상태가 유지됩니다.

### 6.2 Smoke 실행

**[내 PC]** 다른 PowerShell 창에서 알림이 1,000건인 계정과 41건인 계정을 차례로 확인합니다. 비밀번호는 5.3에서 입력한 값입니다.

```powershell
$env:BASE_URL = 'http://127.0.0.1:18080'
$env:PERF_PASSWORD = Read-Host 'Smoke 비밀번호' -MaskInput
$env:PERF_EMAILS = 'scale135-user-00001@example.test'; k6 run performance/k6/smoke.js
$env:PERF_EMAILS = 'scale135-user-00101@example.test'; k6 run performance/k6/smoke.js
Remove-Item Env:BASE_URL, Env:PERF_PASSWORD, Env:PERF_EMAILS
```

**정상 결과:** 두 실행 모두 `checks`가 100%, `http_req_failed`가 0%입니다.

### 6.3 외부 포트 확인

**[내 PC]** 보안 그룹에 허용한 IP에서 한 번, 다른 공인 IP로 바꿔 한 번 실행하고 결과를 각각 기록합니다.

```powershell
nmap -Pn -p 22,3306,6379,8080,8081,9090,3000 '<임시 IPv4>'
```

**정상 결과:**

| 포트 | 허용 IP | 다른 IP |
| --- | --- | --- |
| 22, 8080 | `open` | `closed` 또는 `filtered` |
| 3306, 6379, 8081, 9090, 3000 | `closed` 또는 `filtered` | `closed` 또는 `filtered` |

## 7. 지표와 컨테이너 상태 확인

### 7.1 Prometheus 수집 상태

**[내 PC]** 터널을 통해 Prometheus의 백엔드 수집 상태를 조회합니다.

```powershell
(Invoke-RestMethod 'http://127.0.0.1:19090/api/v1/targets').data.activeTargets |
  Where-Object { $_.labels.job -eq 'backend' } |
  Select-Object scrapeUrl, health
```

**정상 결과:** `backend:8081`이 포함된 주소의 `health`가 `up`입니다.

### 7.2 Grafana 대시보드

**[내 PC]** 브라우저에서 `http://127.0.0.1:13000`을 열고 사용자명 `admin`과 4.1의 `GRAFANA_ADMIN_PASSWORD`로 로그인합니다. **JVM (Micrometer)** 대시보드에서 `backend:8081`을 선택하고, 조회 구간에 Smoke 실행 시각을 포함합니다.

**정상 결과:** **HTTP Request Latency by URI**, **JVM Heap**, **HikariCP Connections**에 값이 표시됩니다.

**실패 시:** HTTP 패널만 비어 있으면 6.2의 Smoke를 한 번 더 실행하고 다음 수집 후 다시 확인합니다.

### 7.3 컨테이너 상태

**[서버]** 메모리 부족으로 종료되거나 재시작된 컨테이너가 있는지 확인합니다.

```bash
perf ps -a
sudo docker inspect --format '{{.Name}} OOMKilled={{.State.OOMKilled}} RestartCount={{.RestartCount}}' $(perf ps -aq)
```

**정상 결과:** 컨테이너 5개가 모두 `OOMKilled=false`, `RestartCount=0`입니다.

## 8. 종료와 운영 상태 비교

서버를 삭제하면 결과를 다시 확인할 수 없습니다. 먼저 배포 SHA와 4~7단계의 명령·출력을 비밀값 없이 작업 기록에 남깁니다.

### 8.1 서비스 종료

**[서버]** 내 PC의 터널 창을 `Ctrl+C`로 닫고 서비스를 종료합니다.

```bash
perf down
perf ps -a
```

**정상 결과:** 마지막 명령에 컨테이너가 한 개도 표시되지 않습니다.

### 8.2 임시 자원 삭제

**경고:** 임시 서버와 디스크의 데이터가 삭제되며 되돌릴 수 없습니다. 삭제 승인을 받고, 2.1에서 기록한 ID와 이름이 같은 자원만 삭제합니다.

**[콘솔]** AWS에서 순서대로 진행합니다.

1. 임시 인스턴스를 `Terminate`합니다.
2. **Volumes**에서 기록한 루트 EBS를 확인합니다. 남아 있으면 연결이 해제된 뒤 삭제합니다.
3. 임시 보안 그룹과 키 페어를 삭제하고, 내 PC의 임시 개인 키도 삭제합니다.

**정상 결과:** 인스턴스가 `Terminated`이고, EBS·보안 그룹·키 페어가 목록에 없습니다.

### 8.3 운영 상태 비교

**[내 PC]** 1.1의 A 레코드 값을 콘솔에서 다시 확인하고, 1.2와 같은 명령의 결과를 저장해 비교합니다.

```powershell
ssh '<운영 SSH 대상>' 'cd /opt/yigo && sudo docker inspect --format "{{.Name}} {{.State.StartedAt}}" $(sudo docker compose --env-file .env -f docker-compose.prod.yml ps -aq) | sort' > prod-after.txt
Get-Content prod-after.txt
Compare-Object (Get-Content prod-before.txt) (Get-Content prod-after.txt)
```

**정상 결과:** A 레코드 값이 1.1과 같습니다. 컨테이너 목록만 표시되고 `Compare-Object`의 차이(`<=`, `=>`)는 표시되지 않습니다. 삭제 결과와 함께 작업 기록에 남깁니다.

## 문제 해결

### 빈 DB로 다시 적재

**[서버]** 적재가 중간에 실패하면 일부 데이터가 남으므로 DB를 비우고 다시 시작합니다. 오류와 `perf ps -a` 결과를 기록하고 원인을 먼저 해결합니다. OOM이 원인이면 구성을 검토한 뒤 재시도합니다.

**경고:** 임시 서버의 DB 데이터가 모두 삭제됩니다. 첫 명령의 출력이 `yigo-perf-135`일 때만 다음 명령을 실행합니다.

```bash
echo "$PERF_PROJECT"
```

```bash
perf down --volumes
```

**정상 결과:** 볼륨이 `Removed`로 표시됩니다. [5.1](#51-mysql과-redis-기동)부터 다시 진행합니다. DB 주소가 바뀔 수 있으므로 5.2도 다시 실행합니다.

### SSH 재접속

**[서버]** 접속이 끊기면 `perf` 명령과 환경변수가 사라집니다. 아래를 실행한 뒤 4.2의 명령을 다시 실행합니다. 적재 전이었다면 5.2와 5.3도 다시 실행합니다.

```bash
export PATH="$HOME/.local/opt/flyway-12.11.0:$PATH"
cd /opt/yigo-perf
```

**정상 결과:** `perf ps -a`를 실행하면 현재 컨테이너 목록이 표시됩니다.

## 참고

- **운영 서버와 다른 점:** DB 이름은 `wallet_perf`이고 MySQL 바이너리 로그를 끕니다. 8080을 지정 IP에 공개하며 nginx를 실행하지 않아 프록시와 TLS 경로가 빠집니다.
- **DB 접속 경로:** DB와 Redis 포트는 서버 밖으로 열지 않습니다. 적재 스크립트는 서버 안에서 MySQL 컨테이너의 내부 주소로 접속합니다.
- **`performance_schema`:** 서버에서는 기본값 `ON`입니다. [로컬 적재 예시](../performance/README.md#사전-준비)는 `OFF`를 사용하므로 메모리 사용량이 다를 수 있습니다.
- **도메인 비교:** 운영 도메인은 Cloudflare 프록시를 사용하므로 공개 DNS 조회 결과로는 서버 IP를 비교할 수 없습니다. 콘솔의 A 레코드 값을 사용합니다.
- **달이 바뀐 경우:** 기준월 데이터가 맞지 않으므로 새 프로젝트명과 빈 DB로 다시 적재합니다.
