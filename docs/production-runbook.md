# EC2 데모 운영 런북

처음 배포할 때는 [최초 설치 절차](production-setup.md)를 따릅니다. 이미 설치된 EC2에서는 이 문서로 버전을 바꾸거나 서비스를 끄고 켭니다. 시드 적재와 최초 인증서 발급은 최초 설치 때 한 번만 합니다.

| 상황 | 바로가기 |
| --- | --- |
| 새 커밋 배포 | [1. 새 버전 배포](#1-새-버전-배포) |
| 이전 버전 복구 | [2. 되돌리기](#2-되돌리기) |
| 사용 종료 또는 재개 | [3. 끄기·켜기](#3-끄기켜기) |
| 서비스와 자원 상태 확인 | [4. 모니터링](#4-모니터링) |
| DNS 갱신 실패, 접속 IP·Cloudflare 대역 변경 | [5. 가끔 필요한 작업](#5-가끔-필요한-작업) |
| 정지·기동 중 과금 확인 | [6. 비용 주의](#6-비용-주의) |

## 사전 준비

- 설치된 EC2와 운영 `.env`·인증서·DNS 유닛, AWS 서울 리전·Cloudflare 관리 계정을 준비합니다. DNS 유닛은 `/etc/yigo/cloudflare.ini`의 토큰을 사용합니다.
- 로컬 Windows에 PowerShell 7, Git, Windows OpenSSH Client, `curl.exe`를 준비합니다. 인스턴스 ID·현재 공인 IPv4·SSH 키 경로를 확인합니다. `<값>`은 실제 값으로 바꿉니다. 배포에는 GitHub 계정과 [GHCR용 classic PAT 및 도구](ghcr-publishing.md)가 필요합니다.
- **서버** 작업 전 [SSH로 연결](#ssh-연결)해 다음을 실행합니다. 재접속하면 다시 실행합니다. 여러 명령은 앞 명령이 성공한 뒤 다음 명령을 실행합니다.

```bash
cd /opt/yigo
prod() { sudo docker compose --env-file .env -f docker-compose.prod.yml "$@"; }
```

**정상** `/opt/yigo`에서 `prod`를 사용할 수 있습니다. **실패 시** EC2와 설치 경로를 확인합니다.

## 1. 새 버전 배포

### 이미지 업로드

**로컬 PowerShell, 저장소 루트**에서 [원격 커밋을 확인](production-setup.md#1-배포-sha-준비)하고 [두 이미지를 업로드](ghcr-publishing.md)합니다. 머지 전에는 검증할 브랜치를 사용합니다. squash 머지 후에는 `develop`의 새 커밋으로 다시 업로드합니다.

**정상** `checked SHA`와 익명 pull의 `verified SHA`가 같습니다. 이 SHA를 기록합니다. **실패 시** GHCR 업로드·공개 상태를 확인합니다.

### 이전 SHA 기록

**서버**에서 현재 배포 버전을 확인합니다.

```bash
sudo git status --short
old_sha=$(sudo git rev-parse HEAD)
printf '%s\n' "$old_sha"
sudo grep '^IMAGE_SHA=' .env
```

**정상** 작업 트리가 깨끗하고 `HEAD`와 `IMAGE_SHA`가 같습니다. 이 SHA를 기록합니다. **실패 시** 전환을 멈추고 차이를 확인합니다.

### 새 커밋으로 전환

**서버, 같은 SSH 세션**에서 방금 업로드한 SHA로 체크아웃합니다.

```bash
sudo git fetch origin
sudo git switch --detach '<새 배포 SHA>'
sudo git rev-parse HEAD
sudo git diff --name-only "$old_sha" HEAD -- backend/docker/prometheus backend/docker/grafana scripts/deploy/systemd/yigo-dns-update.service
```

**정상** `HEAD`가 새 이미지 SHA와 같습니다. diff에 표시된 설정 변경을 기록합니다. **실패 시** 원격 브랜치의 SHA를 확인합니다.

### 이미지 태그 변경

**서버**에서 편집기를 열고 `IMAGE_SHA`를 새 배포 SHA로 바꿔 저장합니다.

```bash
sudoedit .env
```

**정상** `sudo git rev-parse HEAD`와 `sudo grep '^IMAGE_SHA=' .env`로 다시 조회한 값이 모두 새 SHA입니다. **실패 시** 기동 전에 두 값을 맞춥니다.

### 서비스 기동

**서버**에서 구성을 검사하고 새 이미지로 기동합니다.

```bash
prod config --quiet
sudo sh scripts/deploy/up-prod.sh --pull always
prod images
prod ps
prod logs --timestamps --tail 100 backend
```

**정상** 두 이미지에 새 태그, 6개 서비스 기동, 백엔드 로그에 `Started WalletApplication`. **실패 시** 구성 오류와 시작 로그를 확인합니다. 시작 중 API는 `502`일 수 있습니다.

### 게스트 로그인과 요청 제한 확인

**서버, 같은 SSH 세션**에서 `prod exec -T nginx nginx -t`를 실행해 문법 검사 성공을 확인합니다. 게스트를 처음 활성화하는 환경은 [운영 활성화 절차](../backend/README.md#운영-게스트-데모-데이터-활성화)에 따라 초기 시드와 당일 갱신을 먼저 확인합니다.

**로컬 브라우저와 PowerShell**에서 [게스트 로그인과 데모 데이터 확인](production-setup.md#게스트-로그인과-데모-데이터-확인), [요청 제한 확인](production-setup.md#요청-제한)을 실행합니다. 게스트 조회·추천과 시드 건수를 확인하고, 게스트 로그인 연속 요청이 `429`에 도달하는지 서버 nginx 로그와 대조합니다.

### 모니터링 설정 반영

**서버**에서 설정이 바뀐 서비스만 재시작합니다. `prod restart prometheus` 또는 `prod restart grafana`, 둘 다 바뀌면 `prod restart prometheus grafana`를 실행합니다.

**정상** [모니터링](#4-모니터링)에서 백엔드 `UP`, JVM 지표 표시. **실패 시** 재시작 대상과 설정을 확인합니다.

### DNS 유닛 반영

**서버**에서 diff에 DNS 유닛 변경이 표시된 경우 설치본을 갱신합니다.

```bash
sudo install -m 644 scripts/deploy/systemd/yigo-dns-update.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl start yigo-dns-update.service
sudo journalctl -u yigo-dns-update.service -n 15 --no-pager
```

**정상** `Updated proxied A record` 또는 `DNS already points to`, 실행 후 `inactive (dead)`. **실패 시** [DNS 유닛 재실행](#dns-유닛-재실행)을 따릅니다.

### 배포 후 HTTPS 확인

**로컬 PowerShell**에서 백엔드 시작 완료 후 첫 화면과 약관 API에 요청합니다.

```powershell
curl.exe -fsSI https://doori.moiys.cloud/
curl.exe -fsS -o NUL -w '%{http_code}\n' https://doori.moiys.cloud/api/terms
```

**정상** 두 응답 모두 `200`. **실패 시** 백엔드 로그와 DNS를 확인합니다.

## 2. 되돌리기

### 이전 커밋으로 전환

**서버**에서 깨끗한 작업 트리를 확인하고 기록한 이전 SHA로 전환합니다.

**경고** 새 Flyway 마이그레이션이 적용됐다면 소스와 이미지를 되돌려도 DB 변경은 남습니다. 현재 스키마와 데이터가 이전 백엔드와 호환되는지 먼저 확인합니다.

```bash
sudo git status --short
current_sha=$(sudo git rev-parse HEAD)
sudo git switch --detach '<이전 배포 SHA>'
sudo git diff --name-only "$current_sha" HEAD -- backend/docker/prometheus backend/docker/grafana scripts/deploy/systemd/yigo-dns-update.service
```

**정상** 이전 커밋으로 전환되며 diff에 바뀐 설정이 표시됩니다. **실패 시** DB 호환성과 이전 SHA를 확인합니다.

### 이전 이미지 태그 복원

**서버**에서 `IMAGE_SHA`를 이전 SHA로 저장하고 조회합니다.

```bash
sudoedit .env
sudo git rev-parse HEAD
sudo grep '^IMAGE_SHA=' .env
```

**정상** `HEAD`와 `IMAGE_SHA` 모두 이전 SHA. **실패 시** 기록과 대조합니다.

### 이전 버전 기동

**서버**에서 구성을 확인한 뒤 이전 이미지로 기동합니다.

```bash
prod config --quiet
sudo sh scripts/deploy/up-prod.sh --pull always
prod images
prod ps
prod logs --timestamps --tail 100 backend
```

**정상** 두 이미지에 이전 태그, 백엔드에 `Started WalletApplication`. **실패 시** 이미지·DB 호환성 오류를 확인합니다.

### 이전 운영 설정 반영

**서버**에서 diff에 바뀐 설정이 있으면 [모니터링 설정 반영](#모니터링-설정-반영)과 [DNS 유닛 반영](#dns-유닛-반영)의 해당 절차를 이전 커밋 기준으로 실행합니다.

**정상** 변경된 설정이 반영됩니다. **실패 시** 해당 절차의 로그를 확인합니다.

### 복구 응답 확인

**로컬 PowerShell**에서 [배포 후 HTTPS 확인](#배포-후-https-확인)을 실행합니다.

**정상** 첫 화면과 약관 API 모두 `200`. **실패 시** 백엔드 로그와 DNS를 확인합니다.

## 3. 끄기·켜기

### 끄기

1. **서버**에서 데이터 볼륨을 보존하고 서비스를 정지합니다.

   ```bash
   prod stop
   prod ps --all
   ```

   **정상** `Exited`. **실패 시** 서비스 상태를 확인하고 EC2 정지를 보류합니다.
2. **AWS 콘솔 서울**에서 `EC2 → Instances → 인스턴스 선택 → Instance state → Stop instance`를 선택하고 확정합니다. [EC2 정지·시작](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/Stop_Start.html)

   **정상** `Stopped`. **실패 시** 콘솔 오류를 확인합니다.

### 켜기

#### EC2 시작

**AWS 콘솔 서울**에서 같은 인스턴스의 `Instance state → Start instance`를 선택합니다.

**정상** `Running`과 상태 검사 통과. `Public IPv4 address`를 다시 기록합니다. **실패 시** 상태 검사 결과를 확인합니다.

#### SSH 연결

**로컬 PowerShell**에서 현재 IP와 개인 키로 연결합니다. 새 주소의 호스트 지문은 최초 설치 때 기록한 지문과 일치할 때 승인합니다.

```powershell
ssh -i '<개인 키 절대 경로>' 'ubuntu@<현재 EC2 공인 IPv4>'
```

**정상** 서버 셸이 열립니다. **실패 시** 지문이 다르면 중단합니다. 접속이 막히면 [SSH 허용 IP](#ssh-허용-ip-변경)를 확인합니다.

#### DNS 확인

**서버**에서 이번 부팅의 유닛 로그를 확인합니다. **Cloudflare 콘솔**의 `moiys.cloud → DNS → Records`에서 `doori` A 레코드와 현재 공인 IPv4를 대조합니다. [Cloudflare DNS 레코드](https://developers.cloudflare.com/dns/manage-dns-records/how-to/create-dns-records/)

```bash
sudo journalctl -b -u yigo-dns-update.service --no-pager
systemctl show -p ActiveState -p SubState -p Result yigo-dns-update.service
```

**정상** `Updated proxied A record` 또는 `DNS already points to`, `Result=success`, 현재 IP와 `Proxied`. **실패 시** [DNS 유닛 재실행](#dns-유닛-재실행)을 따릅니다.

#### 인증서 만료 확인

**서버**에서 장기간 정지 후 공개하기 전에 원본 인증서를 확인합니다.

```bash
sudo openssl x509 -in /etc/yigo/tls/fullchain.pem -noout -dates -checkend 0
```

**정상** `Certificate will not expire`, 종료 코드 0. **실패 시** 만료됐다면 `sudo certbot renew --cert-name yigo-prod`를 실행해 훅이 배치한 인증서를 같은 명령으로 확인합니다.

#### 서비스 재기동

**서버**에서 끄기 절차로 정지했던 Compose를 다시 올립니다.

```bash
sudo sh scripts/deploy/up-prod.sh
prod ps
prod logs --timestamps --tail 100 backend
```

**정상** 6개 서비스 기동과 이번 로그의 `Started WalletApplication`. **실패 시** 시작 중 `502`일 수 있으므로 로그를 확인합니다.

#### HTTPS 접속 확인

**로컬 PowerShell**에서 백엔드 시작 완료 후 도메인에 요청합니다.

```powershell
curl.exe -fsSI https://doori.moiys.cloud/
```

**정상** `200`. **실패 시** DNS·인증서·백엔드 로그를 확인합니다.

## 4. 모니터링

### SSH 터널 열기

**별도 로컬 PowerShell**에서 현재 IP와 키로 터널을 엽니다.

```powershell
ssh -o ExitOnForwardFailure=yes -N -i '<개인 키 절대 경로>' `
    -L 127.0.0.1:3000:127.0.0.1:3000 -L 127.0.0.1:9090:127.0.0.1:9090 `
    'ubuntu@<현재 EC2 공인 IPv4>'
```

**정상** 창이 출력 없이 대기합니다. 확인이 끝날 때까지 열어 둡니다. **실패 시** `address already in use`면 기존 터널을 `Ctrl+C`로 닫거나 3000·9090 포트를 비우고 다시 연결합니다.

### Prometheus 확인

**로컬 브라우저**에서 [Prometheus /targets](http://127.0.0.1:9090/targets)를 엽니다.

**정상** `backend`가 `UP`. **실패 시** 터널과 Prometheus·백엔드 기동을 확인합니다.

### Grafana 확인

**로컬 브라우저**에서 [Grafana](http://127.0.0.1:3000)에 `admin`과 `<GRAFANA_ADMIN_PASSWORD 값>`으로 로그인합니다. `Dashboards → JVM (Micrometer)`를 열고, 확인을 마치면 터널 창에서 `Ctrl+C`를 누릅니다.

**정상** JVM 지표 표시. **실패 시** Prometheus 대상과 터널을 확인합니다.

### 메모리 확인

**서버**에서 6개 서비스 기동 직후와 주요 API 호출 직후 아래 명령을 실행합니다. 호출 중에는 별도 SSH 창에서 `vmstat 1 10`을 실행합니다. 결과는 PR·이슈에 기록합니다.

```bash
free -m
sudo docker stats --no-stream $(prod ps -q)
vmstat 1 10
sudo docker inspect --format '{{.Name}} OOMKilled={{.State.OOMKilled}} RestartCount={{.RestartCount}}' $(prod ps -q)
```

**정상** 전 서비스 `OOMKilled=false`, 재시작 0회, 호출 중 지속적인 `si/so` 없음. `vmstat`은 부팅 평균인 첫 줄 이후를 봅니다. **실패 시** PR·이슈에 측정값과 조정안을 남기고 한도 변경은 별도로 결정합니다.

Cloudflare를 거친 k6 요청은 지연되거나 차단될 수 있습니다.

## 5. 가끔 필요한 작업

### DNS 유닛 재실행

1. **서버**에서 유닛 상태와 이번 부팅 로그를 확인합니다.

   ```bash
   sudo systemctl status yigo-dns-update.service --no-pager
   sudo journalctl -b -u yigo-dns-update.service --no-pager
   ```

   **정상** 로그에 갱신 결과가 있습니다. **실패 시** 응답만 유실됐을 수 있으므로 실제 레코드를 확인합니다.
2. **Cloudflare 콘솔**의 `DNS → Records`에서 `doori` A 레코드가 한 건이고 `Proxied`인지 확인합니다. 레코드 확인 후 **서버**에서 유닛을 다시 실행합니다.

   ```bash
   sudo systemctl start yigo-dns-update.service
   sudo journalctl -u yigo-dns-update.service -n 15 --no-pager
   systemctl show -p ActiveState -p SubState -p Result yigo-dns-update.service
   ```

   **정상** 동일 IP는 `DNS already points to`, 변경 시 `Updated proxied A record`. `inactive (dead)`, `Result=success`, 현재 IP의 `Proxied` 레코드와 HTTPS 응답을 확인합니다. **실패 시** journal의 갱신 오류를 확인합니다.

### SSH 허용 IP 변경

**AWS 콘솔 서울**의 `EC2 → Security Groups → yigo-prod → Inbound rules → Edit inbound rules`에서 TCP 22 소스를 `<내 공인 IPv4>/32`로 저장합니다. [보안 그룹 규칙 편집](https://docs.aws.amazon.com/vpc/latest/userguide/working-with-security-group-rules.html)

**정상** 새 IP에서 SSH 연결. **실패 시** 공인 IPv4와 저장한 CIDR을 대조합니다.

### Cloudflare 대역 변경

**AWS 콘솔 서울과 로컬 저장소**에서 접두사 목록과 [nginx 신뢰 대역](../backend/docker/nginx/default.prod.conf)을 함께 바꿉니다. `VPC → Managed Prefix Lists → Actions → Modify prefix list`에서 IPv4·IPv6 목록을 [Cloudflare 공식 대역](https://www.cloudflare.com/ips/)과 맞추고 저장합니다. nginx 커밋은 [1번 절차](#1-새-버전-배포)로 배포합니다. [접두사 목록 수정](https://docs.aws.amazon.com/vpc/latest/userguide/work-with-cust-managed-prefix-lists.html)

**정상** HTTPS 응답, nginx 실제 요청자 IP 기록, 비Cloudflare 원본 80·443 차단. **실패 시** AWS·nginx 대역을 대조합니다. 공간이 부족하면 할당량을 확인하고 `Actions → Resize prefix list`를 사용합니다.

## 6. 비용 주의

- EC2 정지 중 인스턴스 사용료는 중단되지만 EBS·스냅샷 보관 요금은 계속 발생할 수 있습니다. [EC2 상태별 과금](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-instance-lifecycle.html)
- 기동 중에는 리전별 인스턴스·공인 IPv4·전송 요금과 T3 Unlimited 초과 크레딧을 확인합니다. [공인 IPv4 과금](https://aws.amazon.com/vpc/pricing/) · [T3 크레딧](https://aws.amazon.com/ec2/instance-types/t3/)
