# EC2 데모 운영 런북

기존 EC2 데모를 새 버전으로 배포하고 사용하지 않을 때 끕니다. 배포 또는 재기동 후 지정한 SHA의 서비스가 HTTPS로 응답하고 기존 데이터 볼륨이 유지됩니다. 처음 설치하는 경우 [최초 설치 절차](production-setup.md)를 따릅니다.

## 사전 준비

- 최초 설치를 마친 EC2, `doori.moiys.cloud`, `/opt/yigo`, 운영 `.env`, 인증서와 DNS 유닛을 준비합니다. AWS 서울 리전의 EC2·보안 그룹과 Cloudflare Zone을 관리할 계정이 필요합니다.
- 새 버전 업로드에는 GitHub 계정과 [GHCR용 classic PAT 및 도구](ghcr-publishing.md)가 필요합니다. DNS 유닛은 최초 설치 때 `/etc/yigo/cloudflare.ini`에 저장한 토큰을 사용합니다.
- 로컬 Windows에 PowerShell 7, Git, Windows OpenSSH Client와 `curl.exe`를 준비합니다. SSH 개인 키 경로, 인스턴스 ID와 현재 공인 IPv4를 확인합니다. `<값>`은 실제 값으로 바꿉니다.
- **서버** 작업은 SSH로 연결해 아래 명령을 실행한 뒤 시작합니다. 다시 연결하면 경로와 함수를 다시 설정합니다. 모니터링 터널은 별도 PowerShell 창에서 엽니다.

```bash
cd /opt/yigo
prod() { sudo docker compose --env-file .env -f docker-compose.prod.yml "$@"; }
```

## 1. 새 버전 배포

**로컬 PowerShell, 저장소 루트**에서 [최초 설치 1단계](production-setup.md)와 같은 방법으로 배포할 브랜치의 커밋이 원격에 올라갔는지 확인합니다. [GHCR 이미지 업로드 절차](ghcr-publishing.md)로 두 이미지를 업로드합니다. 머지 전에는 검증할 브랜치, squash 머지 후에는 `develop`의 새 커밋을 사용합니다. 두 이미지의 공통 `checked SHA`와 익명 pull의 `verified SHA`가 일치하면 그 SHA를 기록합니다.

**서버 `/opt/yigo`**에서 작업 트리가 깨끗하고 현재 커밋과 `IMAGE_SHA`가 일치하는지 확인한 뒤 이전 배포 SHA를 기록합니다. 원격에서 받은 새 배포 SHA로 전환한 뒤 Prometheus·Grafana 설정과 DNS 유닛 변경 여부를 확인합니다.

```bash
sudo git status --short
old_sha=$(sudo git rev-parse HEAD)
printf '%s\n' "$old_sha"
sudo grep '^IMAGE_SHA=' .env
sudo git fetch origin
sudo git switch --detach '<새 배포 SHA>'
sudo git rev-parse HEAD
sudo git diff --name-only "$old_sha" HEAD -- backend/docker/prometheus backend/docker/grafana scripts/deploy/systemd/yigo-dns-update.service
```

서버 HEAD가 두 이미지의 새 SHA와 같으면 아래 명령으로 `.env`의 `IMAGE_SHA`를 그 값으로 바꾸고 기동합니다.

```bash
sudoedit .env
prod config --quiet
sudo sh scripts/deploy/up-prod.sh --pull always
prod images
prod ps
prod logs --timestamps --tail 100 backend
```

백엔드·프론트에 새 태그가 표시되고 6개 서비스가 올라옵니다. 백엔드가 시작되는 동안 nginx를 경유한 API 요청은 `502`가 날 수 있습니다. 이번 기동 로그에 `Started WalletApplication`이 출력됐는지 확인합니다. 기존 볼륨을 사용하므로 초기 시드 적재는 최초 설치에서만 실행합니다.

**서버 `/opt/yigo`**에서 해당 파일이 바뀐 경우 다음 조치를 합니다.

- Prometheus·Grafana 설정이 바뀌면 `prod restart prometheus` 또는 `prod restart grafana`를 실행합니다. 둘 다 바뀌면 `prod restart prometheus grafana`로 재시작한 뒤 3단계의 SSH 터널로 백엔드 `UP`과 JVM 지표를 확인합니다.
- DNS 유닛이 바뀌면 아래 명령으로 설치본을 갱신합니다. 로그에 `Updated proxied A record` 또는 `DNS already points to`가 표시되고 실행 후 `inactive (dead)`가 정상입니다.

```bash
sudo install -m 644 scripts/deploy/systemd/yigo-dns-update.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl start yigo-dns-update.service
sudo journalctl -u yigo-dns-update.service -n 15 --no-pager
```

**로컬 PowerShell**에서 백엔드 시작 완료를 확인한 뒤 첫 화면과 약관 API의 HTTPS 응답을 확인합니다.

```powershell
curl.exe -fsSI https://doori.moiys.cloud/
curl.exe -fsS -o NUL -w '%{http_code}\n' https://doori.moiys.cloud/api/terms
```

두 응답이 모두 `200`입니다.

### 이전 버전으로 되돌리기

**서버 `/opt/yigo`**에서 배포 전에 기록한 이전 SHA를 준비합니다. 작업 트리가 깨끗한 상태에서 소스와 이미지 태그를 같은 이전 SHA로 맞춥니다.

**경고** 새 Flyway 마이그레이션이 적용됐다면 소스와 이미지가 바뀌어도 DB 변경은 남습니다. 적용된 마이그레이션과 이전 백엔드의 요구 사항을 대조해 현재 DB 스키마 및 데이터와 호환되는지 확인한 뒤 진행합니다.

```bash
sudo git status --short
current_sha=$(sudo git rev-parse HEAD)
sudo git switch --detach '<이전 배포 SHA>'
sudo git diff --name-only "$current_sha" HEAD -- backend/docker/prometheus backend/docker/grafana scripts/deploy/systemd/yigo-dns-update.service
sudoedit .env
sudo git rev-parse HEAD
sudo grep '^IMAGE_SHA=' .env
```

편집기에서 `IMAGE_SHA`를 이전 배포 SHA로 바꿔 저장합니다. `HEAD`와 `IMAGE_SHA`에 기록한 이전 SHA가 표시되면 기동합니다.

```bash
prod config --quiet
sudo sh scripts/deploy/up-prod.sh --pull always
prod images
prod ps
prod logs --timestamps --tail 100 backend
```

두 이미지에 이전 태그가 표시되고 이번 기동 로그에 `Started WalletApplication`이 출력돼야 합니다. 되돌리기 전후에 Prometheus·Grafana 설정이나 DNS 유닛이 바뀌었으면 위 배포 절차의 서비스 재시작 및 유닛 재설치·`daemon-reload`·실행 확인을 이전 버전 설정으로 다시 적용합니다. 마지막으로 위 HTTPS 검사에서 첫 화면과 약관 API 모두 `200`인지 확인합니다.

## 2. 끄기와 켜기

### 끄기

**서버 `/opt/yigo`**에서 데이터 볼륨을 보존하며 서비스를 정지합니다.

```bash
prod stop
prod ps --all
```

서비스가 `Exited`로 표시되면 **AWS 콘솔 서울**에서 `EC2 → Instances → 인스턴스 선택 → Instance state → Stop instance`를 선택하고 확정합니다. 상태가 `Stopped`로 바뀝니다. [EC2 정지·시작](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/Stop_Start.html)

### 켜기

**AWS 콘솔 서울**에서 동일 인스턴스를 선택하고 `Instance state → Start instance`를 실행합니다. 상태가 `Running`이고 상태 검사를 통과하면 `Public IPv4 address`를 다시 기록합니다. **로컬 PowerShell**에서 현재 IP로 연결합니다. 새 주소에서 SSH 지문 확인이 뜨면 최초 설치 때 기록한 호스트 지문과 일치할 때 승인합니다.

```powershell
ssh -i '<개인 키 절대 경로>' 'ubuntu@<현재 EC2 공인 IPv4>'
```

**서버**에서 이번 부팅의 DNS 로그와 상태를 확인합니다. **Cloudflare 콘솔**의 `moiys.cloud → DNS → Records`에서 `doori` A 레코드의 주소가 현재 EC2 공인 IPv4와 같고 `Proxied`인지 확인합니다. [Cloudflare DNS 레코드](https://developers.cloudflare.com/dns/manage-dns-records/how-to/create-dns-records/)

```bash
sudo journalctl -b -u yigo-dns-update.service --no-pager
systemctl show -p ActiveState -p SubState -p Result yigo-dns-update.service
```

`Updated proxied A record` 또는 `DNS already points to`가 표시되고 `Result=success`로 끝납니다. 실패 시 3단계 DNS 재실행 절차를 따릅니다.

**서버 `/opt/yigo`**에서 장기간 정지한 뒤라면 먼저 원본 인증서 날짜를 확인합니다. `Certificate will not expire`와 종료 코드 0이 정상입니다. 이미 만료됐다면 `sudo certbot renew --cert-name yigo-prod`로 갱신하고 같은 날짜 조회로 훅이 배치한 인증서를 확인합니다.

```bash
sudo openssl x509 -in /etc/yigo/tls/fullchain.pem -noout -dates -checkend 0
```

수동 정지했던 Compose를 다시 올립니다.

```bash
sudo sh scripts/deploy/up-prod.sh
prod ps
prod logs --timestamps --tail 100 backend
```

백엔드가 시작되는 동안 nginx를 경유한 API 요청은 `502`가 날 수 있습니다. 6개 서비스가 올라오고 이번 기동 로그에 `Started WalletApplication`이 출력된 뒤 **로컬 PowerShell**에서 HTTPS 응답을 확인합니다.

```powershell
curl.exe -fsSI https://doori.moiys.cloud/
```

`200` 응답이 돌아옵니다.

## 3. 필요할 때만 실행

### SSH 터널로 모니터링

**별도 로컬 PowerShell**에서 현재 EC2 IP와 키로 터널을 열고 확인이 끝날 때까지 창을 유지합니다.

```powershell
ssh -o ExitOnForwardFailure=yes -N -i '<개인 키 절대 경로>' `
    -L 127.0.0.1:3000:127.0.0.1:3000 -L 127.0.0.1:9090:127.0.0.1:9090 `
    'ubuntu@<현재 EC2 공인 IPv4>'
```

브라우저에서 [Grafana](http://127.0.0.1:3000)에 사용자 `admin`과 최초 설치에서 설정한 `GRAFANA_ADMIN_PASSWORD`로 로그인해 JVM 지표를 확인합니다. [Prometheus Targets](http://127.0.0.1:9090/targets)에서 백엔드가 `UP`이면 정상입니다. 확인을 마치면 터널 창에서 `Ctrl+C`를 누릅니다.

### SSH 허용 IP와 Cloudflare 대역 변경

**AWS 콘솔 서울**의 `EC2 → Security Groups → yigo-prod → Inbound rules → Edit inbound rules`에서 TCP 22의 소스를 새 `<내 공인 IPv4>/32`로 교체합니다. 저장 후 해당 주소에서 SSH가 되는지 확인합니다. [보안 그룹 규칙 편집](https://docs.aws.amazon.com/vpc/latest/userguide/working-with-security-group-rules.html)

**AWS 콘솔 서울**의 `VPC → Managed Prefix Lists`에서 IPv4·IPv6 목록을 각각 선택하고 `Actions → Modify prefix list`로 이동합니다. `Prefix list entries`를 [Cloudflare 공식 대역](https://www.cloudflare.com/ips/)과 일치하도록 편집하고 `Save prefix list`를 누릅니다. 목록에 여유가 없으면 실제 규칙 할당량을 확인한 후 `Actions → Resize prefix list`에서 최대 항목 수를 조정합니다. 같은 운영 변경에서 [nginx 신뢰 대역](../backend/docker/nginx/default.prod.conf)을 맞춘 커밋을 1단계 방법으로 배포합니다. HTTPS, nginx에 기록된 실제 요청자 IP, 비Cloudflare 네트워크에서 원본 80·443 차단을 확인합니다. [접두사 목록 수정](https://docs.aws.amazon.com/vpc/latest/userguide/work-with-cust-managed-prefix-lists.html)

### 메모리 기록

**서버 `/opt/yigo`**에서 6개 서비스 기동 직후와 주요 API 호출 직후 아래 명령을 실행합니다. 호출 중에는 별도 SSH 창에서 `vmstat 1 10`으로 동시 기록을 남깁니다.

```bash
free -m
sudo docker stats --no-stream $(prod ps -q)
vmstat 1 10
sudo docker inspect --format '{{.Name}} OOMKilled={{.State.OOMKilled}} RestartCount={{.RestartCount}}' $(prod ps -q)
```

전 서비스 `OOMKilled=false`, 재시작 0회, 호출 중 지속적인 `si/so` 없음이 정상입니다.

| 시점 | free/available/swap MiB | 서비스별 메모리 | vmstat si/so | OOMKilled/RestartCount |
| --- | --- | --- | --- | --- |
| 기동 직후 | | | | |
| 주요 API 호출 후 | | | | |

### DNS 유닛 재실행

**서버**에서 부팅 후 갱신에 실패했다면 유닛 상태와 로그를 확인합니다. **Cloudflare 콘솔**에서 `moiys.cloud → DNS → Records`의 `doori` A 레코드가 한 건이고 `Proxied`인지 확인합니다. 서버가 갱신 응답만 받지 못했다면 실제 레코드는 이미 바뀌었을 수 있습니다. 현재 상태를 확인하고 서버에서 유닛을 다시 시작합니다.

```bash
sudo systemctl status yigo-dns-update.service --no-pager
sudo journalctl -b -u yigo-dns-update.service --no-pager
sudo systemctl start yigo-dns-update.service
sudo journalctl -u yigo-dns-update.service -n 15 --no-pager
systemctl show -p ActiveState -p SubState -p Result yigo-dns-update.service
```

같은 IP면 갱신 요청을 생략하고 `DNS already points to`가, 바뀌면 `Updated proxied A record`가 표시됩니다. 둘 다 `inactive (dead)`와 `Result=success`가 정상입니다. 레코드의 주소와 HTTPS 접속을 대조합니다.

## 4. 참고

- Cloudflare Free 플랜 WAF 요청 제한은 규칙 1개, IP 집계, 10초 집계·차단 구간을 지원합니다. 데모의 세 인증 경로는 nginx에서 제한합니다. Cloudflare 경유 k6 요청은 엣지 정책으로 차단될 수 있으므로 어느 계층의 제한인지 응답과 nginx 로그를 대조합니다. [Cloudflare 플랜별 제한](https://developers.cloudflare.com/waf/rate-limiting-rules/#availability)
- 네이버 공식 도움말은 1회 수신자 100명과 과다 발송 시 제한을 안내합니다. 개인 SMTP 계정의 정확한 일일 발송 한도는 **확인 필요**입니다. [네이버 발송 제한](https://help.naver.com/service/30029/contents/21159)
- EC2 정지 중 인스턴스 사용료는 중단되지만 EBS·스냅샷 보관 요금은 계속 발생할 수 있습니다. 기동 중에는 인스턴스·공인 IPv4·전송 요금과 T3 Unlimited 초과 크레딧을 확인합니다. AWS 공식 공인 IPv4 요금표는 시간당 $0.005를 안내합니다. [EC2 상태별 과금](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-instance-lifecycle.html) · [IPv4 과금](https://aws.amazon.com/vpc/pricing/) · [T3 크레딧](https://aws.amazon.com/ec2/instance-types/t3/)
- `vmstat` 첫 줄은 부팅 이후 평균입니다. 두 번째 줄부터 간격별 `si/so`를 확인합니다. 메모리 기준을 벗어나면 측정값과 조정안을 보고하고 한도 변경은 별도로 결정합니다.
