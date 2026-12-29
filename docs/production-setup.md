# EC2 데모 최초 설치

GitHub Container Registry(GHCR)의 배포 이미지를 EC2에 설치하고 Cloudflare를 통해 HTTPS로 제공합니다. 완료하면 `https://doori.moiys.cloud`에서 데모에 접속할 수 있고, 인증서 갱신과 EC2 재시작 후 DNS 변경이 자동으로 처리됩니다.

## 사전 준비

- 배포 브랜치를 push하고 GHCR 패키지를 업로드·공개할 수 있는 GitHub 계정과 classic PAT를 준비합니다. PAT 범위와 발급 방법은 [GHCR 이미지 업로드 절차](ghcr-publishing.md)를 따릅니다.
- `moiys.cloud`를 관리하는 가비아 계정, Cloudflare Free Zone과 API 토큰을 관리할 계정, 서울 리전에서 VPC·EC2를 관리할 AWS 계정을 준비합니다. 서울 리전의 기본 VPC 또는 인터넷 게이트웨이로 라우팅되는 기존 VPC와 퍼블릭 서브넷을 사용합니다. Cloudflare 토큰은 2단계에서 발급합니다.
- 네이버 메일 계정과 2단계 인증에 사용할 스마트폰, ACME 연락 이메일, 가입·재설정 시험에 사용할 수신함을 준비합니다. 네이버 앱 비밀번호는 6단계에서 발급합니다.
- 로컬 Windows에 PowerShell 7, Git, Windows OpenSSH Client, `curl.exe`, Nmap과 이미지 업로드 절차의 도구를 준비합니다. `Resolve-DnsName`으로 DNS를 조회합니다. 포트 검사용으로 SSH를 허용하지 않은 별도 인터넷 연결도 준비합니다.
- `<값>` 형태의 자리표시자를 실제 값으로 바꿉니다. 비밀값을 이슈·커밋·스크린샷에 남기지 않습니다. 서버 명령은 Ubuntu의 Bash에서 실행합니다. 6단계부터 `/opt/yigo`를 사용하고, `prod` 함수가 필요한 단계에서는 같은 SSH 세션을 유지합니다. Git 전환·설치·검사가 실패하면 오류를 해결한 뒤 다음 명령으로 넘어갑니다.

## 1. 배포 SHA 준비

**로컬 PowerShell, 저장소 루트**에서 배포할 브랜치의 로컬 HEAD와 원격 브랜치 끝 커밋을 확인합니다. 원격에 없거나 SHA가 다르면 배포할 커밋을 먼저 push한 뒤 다시 확인합니다.

```powershell
$branch = '<배포 브랜치>'
git switch $branch
git status --short
git rev-parse HEAD
git ls-remote --exit-code origin "refs/heads/$branch"
```

작업 트리가 깨끗하고 두 명령의 SHA가 같아야 합니다. 해당 브랜치 또는 squash 머지 후 `develop`의 배포 커밋으로 [GHCR 이미지 업로드 절차](ghcr-publishing.md)를 완료합니다. `checked SHA`와 `verified SHA`가 업로드한 커밋과 같으면 40자리 SHA를 기록합니다.

## 2. Cloudflare Zone과 DNS 토큰

**Cloudflare 콘솔**에서 `moiys.cloud`를 엽니다. Zone이 `Active`면 네임서버 변경을 건너뛰고 토큰을 발급합니다. 처음 추가하는 경우 `Domains → Onboard a domain`에서 `moiys.cloud`와 Free 플랜을 선택하고, `DNS → Records`에서 기존 웹·메일 레코드가 모두 이전됐는지 확인합니다. [Cloudflare Zone 설정](https://developers.cloudflare.com/dns/zone-setups/full-setup/setup/)

**가비아 콘솔**에서 기존 DNSSEC가 켜져 있으면 네임서버를 바꾸기 전에 비활성화합니다. 도메인 상세의 `네임서버/DNS호스트/DNSSEC → DNSSEC 설정`에서 기존 DS 레코드를 제거하고 소유자 인증 후 적용합니다. 기존 DS가 등록기관에 더 이상 게시되지 않는 것을 확인한 뒤 네임서버를 바꿉니다. [가비아 DNSSEC 관리](https://customer.gabia.com/faq/detail/286/26140)

**가비아 콘솔**에서 `My가비아 → 서비스 관리 → 도메인 통합 관리툴 → 전체 도메인`으로 이동합니다. 기존 레코드가 빠지면 웹·메일 연결이 끊길 수 있습니다. 도메인을 선택하고 `네임서버`에서 Cloudflare가 지정한 호스트명을 입력한 뒤 소유자 인증을 마치고 `적용`을 누릅니다. [가비아 네임서버 변경](https://customer.gabia.com/faq/detail/286/26000)

**로컬 PowerShell**에서 위임 결과를 확인합니다.

```powershell
Resolve-DnsName -Name moiys.cloud -Type NS | Select-Object -ExpandProperty NameHost
```

Cloudflare가 지정한 네임서버가 반환되고 도메인 `Overview`에 `Active`가 표시돼야 합니다.

**Cloudflare 콘솔**에서 이전에 비활성화한 DNSSEC를 다시 켭니다. Zone이 `Active`가 된 뒤 `DNS → Settings → DNSSEC → Enable DNSSEC`를 선택합니다. 표시된 새 DS 레코드를 **가비아 콘솔**의 같은 DNSSEC 설정 메뉴에 등록하고, 반영 후 Cloudflare에서 DNSSEC 활성 상태를 확인합니다. [Cloudflare DNSSEC 설정](https://developers.cloudflare.com/dns/dnssec/)

**Cloudflare 콘솔**의 `moiys.cloud → Overview → API`에서 `Zone ID`를 기록합니다. `프로필 아이콘 → Settings → User settings → API credentials → API tokens → Create token`에서 이름을 `yigo-prod-dns`로 정합니다. `Policies`에서 `Edit Zone DNS` 템플릿을 골라 `Zone → DNS → Edit` 권한(`Zone DNS Write`)을 `moiys.cloud` 한 Zone에만 부여합니다. `Continue to summary`에서 권한과 대상을 확인한 뒤 생성합니다. 토큰은 한 번 표시되므로 비밀번호 관리자에 보관합니다. [Zone ID 조회](https://developers.cloudflare.com/fundamentals/account/find-account-and-zone-ids/) · [API 토큰 발급](https://developers.cloudflare.com/fundamentals/api/get-started/create-token/) · [Certbot 플러그인 권한](https://certbot-dns-cloudflare.readthedocs.io/en/stable/)

## 3. EC2와 첫 SSH 연결

### 키 페어

AWS 콘솔 서울(`ap-northeast-2`)의 `EC2 → Network & Security → Key Pairs → Create key pair`에서 `yigo-prod`를 이름으로 입력하고 `ED25519`, `.pem`을 선택합니다. 생성하면 목록에 `yigo-prod`가 보이고 개인 키가 한 번 다운로드됩니다. 파일을 사용자만 접근할 수 있는 로컬 경로에 보관합니다. [EC2 키 페어 생성](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/create-key-pairs.html)

### 보안 그룹

**AWS 콘솔 서울**에서 인터넷 게이트웨이로 라우팅되는 퍼블릭 서브넷과 그 VPC를 확인합니다. `VPC → Managed Prefix Lists → Create prefix list`에서 아래 목록을 만듭니다. `Add new entry`로 [Cloudflare 공식 대역](https://www.cloudflare.com/ips/)을 주소 계열별로 한 번씩 입력하고 각 항목의 설명에 `Cloudflare`를 입력합니다. 저장 후 두 목록의 주소와 개수를 공식 목록 및 [nginx 신뢰 대역](../backend/docker/nginx/default.prod.conf)과 대조합니다. [Customer-managed prefix lists](https://docs.aws.amazon.com/vpc/latest/userguide/work-with-cust-managed-prefix-lists.html)

| 이름 | 주소 계열 | 최대 항목 수 | 입력할 항목 |
| --- | --- | --- | --- |
| `yigo-cloudflare-ipv4` | IPv4 | 20 | 공식 IPv4 전체 |
| `yigo-cloudflare-ipv6` | IPv6 | 10 | 공식 IPv6 전체 |

`EC2 → Network & Security → Security Groups → Create security group`에서 이름은 `yigo-prod`, 설명은 `Yigo SSH and Cloudflare web`으로 입력하고 위 VPC를 선택합니다. 아래 인바운드 규칙만 추가합니다. 웹 포트는 `Custom TCP`에서 포트를 하나씩 지정하고 `Source → Custom`에서 접두사 목록을 고릅니다. SSH의 `My IP`는 사용할 공인 IPv4의 `/32`와 같은지 확인합니다. [보안 그룹 생성](https://docs.aws.amazon.com/vpc/latest/userguide/creating-security-groups.html) · [규칙 편집](https://docs.aws.amazon.com/vpc/latest/userguide/working-with-security-group-rules.html) · [규칙 할당량](https://docs.aws.amazon.com/vpc/latest/userguide/security-group-rules.html)

| 프로토콜·포트 | 소스 |
| --- | --- |
| TCP 22 | `<내 공인 IPv4>/32` |
| TCP 80 | IPv4와 IPv6 접두사 목록 각각 한 규칙 |
| TCP 443 | IPv4와 IPv6 접두사 목록 각각 한 규칙 |

저장하면 인바운드 규칙이 5줄 표시됩니다. 접두사 목록은 최대 항목 수만큼 할당량을 사용하므로 이 구성의 인바운드 사용량은 IPv4 41개, IPv6 20개입니다. 외부에서의 실제 연결은 9단계에서 확인합니다.

### 인스턴스 시작

**AWS 콘솔 서울**의 `EC2 → Instances → Launch instances`에서 다음 값을 지정하고 시작합니다. 생성 후 `Running`, 상태 검사 통과, 공인 IPv4 표시를 확인하고 그 주소를 기록합니다. [EC2 시작 마법사](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-launch-instance-wizard.html) · [IMDSv2 설정](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/configuring-IMDS-new-instances.html)

| 설정 | 입력값 |
| --- | --- |
| 이름 / AMI | `yigo-prod` / Canonical Ubuntu Server 24.04 LTS, 64-bit x86 |
| Instance type / Key pair | `t3.small` / `yigo-prod` |
| Network settings | 위 VPC와 퍼블릭 서브넷, 공인 IP 자동 할당 `Enable`, 기존 `yigo-prod` 보안 그룹 |
| Configure storage | 루트 EBS `gp3`, `20 GiB` |
| Advanced details | Metadata accessible `Enabled`, Metadata version `V2 only (token required)` |

### 개인 키 권한과 연결

**AWS 콘솔**에서 인스턴스를 선택하고 `Actions → Monitor and troubleshoot → Get system log`를 엽니다. `SSH HOST KEY FINGERPRINTS`에서 ED25519 호스트 키의 SHA256 지문을 기록합니다. [AWS 호스트 지문 확인](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/connection-prereqs-general.html)

**로컬 PowerShell**에서 키 권한과 첫 연결을 설정합니다. `icacls` 결과에 현재 사용자 외의 읽기 권한이 남아 있으면 파일 속성의 `보안 → 고급`에서 해당 항목을 제거합니다. 첫 SSH 프롬프트에 표시된 지문이 AWS 로그의 지문과 일치할 때 연결을 승인합니다.

```powershell
$key = '<개인 키 절대 경로>'
$ip = '<EC2 공인 IPv4>'
$identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
icacls $key /inheritance:r /grant:r "${identity}:(R)"
icacls $key
ssh -o HostKeyAlgorithms=ssh-ed25519 -i $key "ubuntu@$ip"
```

EC2의 `ubuntu` 셸이 열립니다. 이후 **서버** 단계에서는 이 셸을 사용합니다.

## 4. 프록시 DNS와 HTTPS 모드

**Cloudflare 콘솔**의 `moiys.cloud → DNS → Records → Add record`에서 `Type=A`, `Name=doori`, `IPv4 address=<EC2 공인 IPv4>`, `Proxy status=Proxied`, `TTL=Auto`를 저장합니다. 같은 이름의 레코드가 있으면 기존 항목을 편집합니다. 저장 후 `doori.moiys.cloud`의 A 레코드가 정확히 한 건이고 주황색 구름과 EC2 주소가 표시돼야 합니다. [Cloudflare DNS 레코드 설정](https://developers.cloudflare.com/dns/manage-dns-records/how-to/create-dns-records/)

**Cloudflare 콘솔**의 `SSL/TLS → Overview → Configure`에서 `Full (strict)`를 선택합니다. 이 설정은 Zone 범위이므로 기존 프록시 호스트가 있으면 해당 원본 인증서도 요건을 충족하는지 적용 전에 확인합니다. `Save` 후 `Full (strict)`가 표시돼야 합니다. 데모 HTTPS는 원본 설치 후 9단계에서 확인합니다. [Full (strict) 설정](https://developers.cloudflare.com/ssl/origin-configuration/ssl-modes/full-strict/)

## 5. 스왑, Docker, Certbot 설치

**서버**에서 `swapon --show`, `df -h /`, `sudo ls -l /swapfile`로 상태를 확인합니다. 스왑과 `/swapfile`이 없고 여유 공간이 충분할 때 파일을 생성합니다. 기존 `/swapfile`이 있으면 먼저 활성화 여부와 `/etc/fstab` 등록 상태를 확인합니다.

**경고** `mkswap`은 지정한 파일에 스왑 서명을 씁니다. 아래 명령으로 이번에 새로 만든 `/swapfile`에만 실행합니다.

```bash
sudo fallocate -l 2G /swapfile &&
  sudo chmod 600 /swapfile &&
  sudo mkswap /swapfile &&
  sudo swapon /swapfile
```

`/swapfile`이 활성화된 상태에서 부팅 시 등록을 한 번만 추가하고 시간대를 설정합니다.

```bash
grep -Eq '^[[:space:]]*/swapfile[[:space:]]' /etc/fstab ||
  printf '%s\n' '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
sudo timedatectl set-timezone Asia/Seoul
free -m
swapon --show
```

스왑이 약 2 GiB로 표시됩니다.

**서버**에서 Docker 공식 apt 저장소를 등록하고 Engine과 플러그인, Certbot DNS 플러그인, 운영 도구를 설치합니다. [Docker 공식 Ubuntu 설치](https://docs.docker.com/engine/install/ubuntu/)

```bash
sudo apt-get update
sudo apt-get install -y ca-certificates curl
sudo install -d -m 0755 /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc
. /etc/os-release
sudo tee /etc/apt/sources.list.d/docker.sources >/dev/null <<EOF
Types: deb
URIs: https://download.docker.com/linux/ubuntu
Suites: ${UBUNTU_CODENAME:-$VERSION_CODENAME}
Components: stable
Architectures: $(dpkg --print-architecture)
Signed-By: /etc/apt/keyrings/docker.asc
EOF
sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo apt-get install -y certbot python3-certbot-dns-cloudflare jq openssl git procps
sudo docker compose version
sudo systemctl is-active docker
sudo certbot plugins
```

Compose 버전, Docker `active`, Certbot `dns-cloudflare` 플러그인을 확인합니다. apt 오류가 있으면 해당 줄부터 해결한 뒤 다음 단계로 넘어갑니다.

## 6. 배포 커밋과 비밀값 설정

**서버**에서 `/opt/yigo`를 root 소유로 준비한 뒤, 1단계에서 확인한 원격 브랜치와 이미지 SHA로 소스를 가져옵니다. 저장소가 비공개라면 서버의 `sudo git`에서 사용할 읽기 권한을 준비합니다. root 소유 디렉터리에서 `sudoedit`로 보호 파일을 편집합니다. [Ubuntu sudoedit 권한 규칙](https://manpages.ubuntu.com/manpages/noble/man8/sudoedit.8.html)

```bash
sudo install -d -o root -g root -m 755 /opt/yigo
sudo git clone --branch '<배포 브랜치>' https://github.com/MOIYS/yigo-heojang-springboot.git /opt/yigo
cd /opt/yigo
sudo git switch --detach '<배포 SHA>'
sudo git rev-parse HEAD
```

출력 SHA가 두 GHCR 이미지의 SHA와 같습니다.

**네이버 콘솔**에서 `메일 → 환경설정 → POP3/IMAP 설정 → IMAP/SMTP 설정`을 열고 `IMAP/SMTP 사용`을 `사용함`으로 저장합니다. `네이버ID → 보안설정 → 기본보안설정 → 2단계 인증`을 켠 뒤 `관리 → 애플리케이션 비밀번호 관리`에서 `yigo-prod` 용도로 비밀번호를 생성합니다. 2단계 인증과 SMTP가 활성화되고 앱 비밀번호가 생성되면 비밀번호 관리자에 보관합니다. [네이버 SMTP 설정](https://help.naver.com/service/30029/contents/21344) · [앱 비밀번호](https://help.naver.com/service/5640/contents/8584)

**서버 `/opt/yigo`**에서 설정 파일을 보호 모드로 준비합니다. 이 생성 명령을 다시 실행해도 입력한 파일 내용이 유지됩니다.

```bash
sudo install -d -m 700 /etc/yigo /etc/yigo/tls
sudo sh -ec 'umask 077; test -e .env || cp -n .env.prod.example .env
touch /etc/yigo/cloudflare.ini /etc/yigo/dns.env
chmod 600 .env /etc/yigo/cloudflare.ini /etc/yigo/dns.env'
sudo stat -c '%a %n' .env /etc/yigo/cloudflare.ini /etc/yigo/dns.env
```

세 파일의 권한이 `600`입니다. 최초 복사에서 Ubuntu의 `cp -n` 이식성 경고가 표시될 수 있습니다. 전용 서버 셸에서 `openssl rand -hex 32`를 비밀값마다 한 번씩 실행하고 각각 다른 결과를 사용합니다. 값을 복사해 편집기에 붙여 넣고 셸 명령줄이나 로그에 기록하지 않습니다.

```bash
openssl rand -hex 32
sudoedit .env /etc/yigo/cloudflare.ini /etc/yigo/dns.env
```

`.env`에는 다음 값을 저장합니다. `MYSQL_USER`는 `root`와 구분되는 앱 계정입니다. DB root, DB 앱, Redis, JWT, Grafana용 비밀값은 로컬·테스트와 별개로 생성합니다. SMTP 인증과 STARTTLS는 Compose에 설정돼 있습니다.

```dotenv
IMAGE_SHA=<배포 SHA>
APP_DOMAIN=doori.moiys.cloud
TLS_CERT_DIR=/etc/yigo/tls
MYSQL_ROOT_PASSWORD=<DB root 비밀값>
MYSQL_USER=yigo_app
MYSQL_PASSWORD=<DB 앱 비밀값>
REDIS_PASSWORD=<Redis 비밀값>
JWT_ACCESS_TOKEN_SECRET=<JWT 비밀값>
MAIL_HOST=smtp.naver.com
MAIL_PORT=587
MAIL_USERNAME=<네이버 메일 주소>
MAIL_PASSWORD=<네이버 앱 비밀번호>
MAIL_FROM=<네이버 메일 주소>
GRAFANA_ADMIN_PASSWORD=<Grafana 비밀값>
```

`/etc/yigo/cloudflare.ini`에는 아래 한 줄을 저장합니다. 토큰은 Certbot과 DNS 갱신이 함께 읽는 이 파일로 전달합니다. 환경변수·명령 인자·셸 이력에 토큰을 넣지 않습니다.

```ini
dns_cloudflare_api_token = <Cloudflare API 토큰>
```

`/etc/yigo/dns.env`에는 Zone ID와 호스트명을 저장합니다.

```dotenv
APP_DOMAIN=doori.moiys.cloud
CLOUDFLARE_ZONE_ID=<Cloudflare Zone ID>
```

저장 후 설정 전체를 출력하지 않고 Compose 구성을 확인합니다.

```bash
sudo stat -c '%a %n' .env /etc/yigo/cloudflare.ini /etc/yigo/dns.env
prod() { sudo docker compose --env-file .env -f docker-compose.prod.yml "$@"; }
prod config --quiet
```

세 파일 모두 `600`이고 Compose 검사 명령이 출력 없이 성공합니다. SSH에 다시 연결했으면 `cd /opt/yigo`와 `prod` 함수 정의를 다시 실행합니다.

## 7. 인증서 발급, 갱신 훅과 DNS 자동화

**서버 `/opt/yigo`**에서 고정 도메인의 Let's Encrypt 인증서를 발급하고 nginx가 사용할 위치에 배치합니다. `<ACME 연락 이메일>`에는 사전 준비에서 정한 주소를 입력합니다.

```bash
sudo certbot certonly --dns-cloudflare \
  --dns-cloudflare-credentials /etc/yigo/cloudflare.ini \
  --cert-name yigo-prod -d doori.moiys.cloud --email '<ACME 연락 이메일>' --agree-tos
sudo bash scripts/deploy/deploy-cert.sh /etc/letsencrypt/live/yigo-prod
```

`TLS files installed. nginx will read them on startup.`가 출력되고 `/etc/yigo/tls`에 `fullchain.pem`과 `privkey.pem`이 준비됩니다. 서비스 기동 전에 발급과 배치를 모두 완료합니다.

**서버**에서 갱신 성공 시 인증서를 배치하는 훅을 등록한 뒤 타이머를 켜고 훅까지 시험합니다. [Certbot 갱신과 dry-run](https://eff-certbot.readthedocs.io/en/stable/using.html)

```bash
sudo tee /etc/letsencrypt/renewal-hooks/deploy/yigo-nginx >/dev/null <<'EOF'
#!/bin/sh
exec /usr/bin/bash /opt/yigo/scripts/deploy/deploy-cert.sh
EOF
sudo chmod 700 /etc/letsencrypt/renewal-hooks/deploy/yigo-nginx
sudo systemctl enable --now certbot.timer
systemctl list-timers certbot.timer
sudo certbot renew --cert-name yigo-prod --dry-run --run-deploy-hooks
```

타이머의 다음 실행 시각과 갱신 시뮬레이션 성공을 확인합니다. dry-run 훅은 현재 유효한 인증서를 배치합니다. 실제 갱신 시 실행 중인 nginx는 `nginx -t` 성공 후 reload하고, 정지 중이면 다음 기동에서 새 인증서를 읽습니다. 갱신·훅 로그는 `sudo journalctl -u certbot.service`에서 확인합니다.

**서버 `/opt/yigo`**에서 부팅 시 Cloudflare A 레코드를 동기화하는 유닛을 설치하고 한 번 실행합니다.

```bash
sudo install -m 644 scripts/deploy/systemd/yigo-dns-update.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now yigo-dns-update.service
sudo journalctl -u yigo-dns-update.service -n 15 --no-pager
systemctl show -p ActiveState -p SubState -p Result yigo-dns-update.service
```

로그에 `Updated proxied A record` 또는 `DNS already points to`가 표시되고, 실행 후 상태는 `inactive (dead)`, `Result=success`입니다. 실패하거나 응답이 유실되면 [운영 런북의 DNS 재실행 절차](production-runbook.md#dns-유닛-재실행)를 따릅니다.

## 8. 첫 기동, 초기 DB 확인과 시드

**서버 `/opt/yigo`**에서 공개 이미지를 받아 서비스를 기동합니다.

```bash
sudo sh scripts/deploy/up-prod.sh --pull always
prod ps
prod logs --timestamps --tail 100 backend
```

`mysql`, `redis`, `backend`, `nginx`, `prometheus`, `grafana`가 올라오고 MySQL·Redis가 `healthy`로 표시됩니다. 백엔드가 시작되는 동안 nginx를 경유한 API 요청은 `502`가 날 수 있습니다. 이번 기동 로그에서 빈 `wallet`에 Flyway V1이 적용되고 `Started WalletApplication`이 출력된 뒤 DB를 조회합니다. 9단계의 `curl.exe`도 백엔드 시작 완료 후 실행합니다.

**서버**에서 전용 계정과 초기 건수를 확인합니다. 결과를 9단계 표에 기록한 뒤 시드를 실행합니다.

```bash
prod exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --protocol=TCP --host=127.0.0.1 -u"$MYSQL_USER" wallet' <<'SQL'
SELECT CURRENT_USER();
SHOW GRANTS;
SELECT 'member' AS table_name, COUNT(*) AS row_count FROM member
UNION ALL SELECT 'refresh_token', COUNT(*) FROM refresh_token;
SQL
```

`CURRENT_USER()`에 앱 계정이 표시되고 데이터 권한은 `wallet.*`에 한정됩니다. `member`와 `refresh_token`은 각각 0건이어야 합니다. MySQL 계정은 빈 볼륨 초기화 때 생성됩니다. 기존 볼륨의 계정이나 비밀번호 변경에는 DB 계정 변경 작업이 필요합니다.

**경고** 다음 명령은 빈 데모 DB에 초기 데이터를 적재합니다. 한 번만 실행합니다. 실패하면 일부 문장이 이미 반영됐을 수 있으므로 볼륨을 보존하고 같은 볼륨에서 재실행을 중단합니다.

```bash
sudo sh scripts/deploy/seed-prod.sh
```

`90`, `91`, `93`, `94` 시드의 `Loading` 로그와 `table`·`rows` 집계가 출력되고 `member`는 여전히 0건입니다. `93`의 가상 카드는 데모 카드 등록용입니다. 기동 직후와 주요 API 호출 후 메모리·스왑·재시작은 [운영 런북의 메모리 확인 절차](production-runbook.md#메모리-확인)에 따라 기록합니다.

## 9. 설치 결과 검증

### 원본 인증서 확인

**서버 `/opt/yigo`**에서 SNI로 nginx가 제공하는 원본 인증서를 확인하고 nginx 컨테이너 ID와 재시작 수를 기록합니다.

```bash
openssl s_client -connect 127.0.0.1:443 -servername doori.moiys.cloud </dev/null 2>/dev/null |
  openssl x509 -noout -issuer -dates -fingerprint -sha256
prod ps -q nginx
sudo docker inspect --format '{{.RestartCount}}' "$(prod ps -q nginx)"
```

**기대 결과:** 발급자가 Let's Encrypt이고 인증서가 유효기간 안에 있습니다.

### 강제 갱신(최초 설치 때 한 번만)

**서버 `/opt/yigo`**에서 최초 설치 증빙을 위해 인증서를 강제 갱신합니다. 갱신 후 원본 인증서 확인 명령을 다시 실행해 갱신 전후의 지문, 컨테이너 ID, 재시작 수를 비교합니다.

**경고** 강제 갱신은 운영 인증서를 새로 발급합니다. 동일 식별자 집합의 신규 인증서에는 7일당 5장 한도가 적용될 수 있습니다. 증빙용으로 한 번만 실행합니다. [Let's Encrypt 발급 한도](https://letsencrypt.org/docs/rate-limits/)

```bash
sudo certbot renew --cert-name yigo-prod --force-renewal
```

**기대 결과:** 갱신 전후 SHA256 지문은 달라지고 컨테이너 ID와 재시작 수는 같습니다.

### 보안 헤더

**로컬 PowerShell**에서 아래 블록의 `$base`를 지정하고 `curl.exe` 두 줄로 Cloudflare를 경유한 응답 헤더를 확인합니다. 이후 API 시험에서도 같은 PowerShell 창의 `$base`를 사용합니다.

```powershell
$base = 'https://doori.moiys.cloud'
curl.exe -sSI "$base/"
curl.exe -sSI "$base/api/terms"
```

**기대 결과:** 두 HTTPS 응답에 `Strict-Transport-Security`, `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`가 각각 한 번 표시되고 nginx 버전이 노출되지 않습니다.

### 외부 포트

**로컬 PowerShell**에서 비Cloudflare 네트워크를 사용해 원본에 연결되는 포트를 확인합니다. 위 블록의 `nmap` 명령에 EC2 공인 IPv4를 넣어 실행하고, SSH 비허용 IP에서도 같은 명령을 실행합니다.

```powershell
nmap -Pn -p 22,80,443,3306,6379,8080,8081,9090,3000 '<EC2 공인 IPv4>'
```

**기대 결과:** 원본의 서비스 포트는 `closed` 또는 `filtered`이고 22는 허용 IP에서만 열려 있습니다.

### 가입 전 시드 확인

**서버**에서 가입 시험 전에 8단계 [시드 스크립트](../scripts/deploy/seed-prod.sh) 실행 결과의 `member` 집계와 `Loading` 로그를 확인합니다.

**기대 결과:** `member`가 0건이고 `Loading` 로그에는 `90`, `91`, `93`, `94`만 표시됩니다. [로컬 개발 시드](../backend/db/data.sql)는 적재되지 않습니다.

### 가입과 메일

**로컬 브라우저**에서 가입 전 시드 확인을 마친 뒤 시험 계정으로 약관에 동의하고 가입 인증 메일을 받아 가입합니다. 비밀번호 재설정 메일을 요청해 수신을 확인하고 등록된 SPA 경로 `/auth/login`에서 새로고침합니다.

**기대 결과:** 가입 인증 메일과 비밀번호 재설정 메일이 도착하고 가입에 성공합니다. `/auth/login`을 새로고침하면 `200`과 정상 화면이 반환됩니다.

### 로그인과 재발급

**로컬 브라우저**에서 개발자 도구의 `Network`를 열고 시험 계정으로 로그인합니다. `POST /api/auth/login` 응답에서 `refreshToken` 쿠키 속성을 확인합니다. 액세스 토큰 만료(10분) 후 인증이 필요한 화면에서 `POST /api/auth/token` 응답을 확인합니다. `Origin`이 붙은 인증 POST 응답도 확인합니다.

**기대 결과:** `refreshToken` 쿠키에 `Secure`, `HttpOnly`, `SameSite=Lax`가 표시됩니다. 재발급은 `200`이고 `Origin`이 붙은 인증 POST는 CORS `403`으로 차단되지 않습니다.

### 게스트 로그인과 데모 데이터 확인

**서버**에서 가입 전 시드 확인을 마친 뒤 [운영 게스트 데모 데이터 활성화](../backend/README.md#운영-게스트-데모-데이터-활성화)를 따라 백엔드를 기동합니다. `게스트 데모 데이터 갱신 완료` 로그 또는 KST 당일 성공 기록을 확인합니다.

**로컬 브라우저**에서 로그아웃한 뒤 로그인 화면의 **게스트로 둘러보기**를 누릅니다. `POST /api/auth/guest-login`이 `200`이고 기존 로그인과 같은 쿠키 속성이 표시되는지 확인합니다. 카드 7장, 포인트 3종, 멤버십 2건이 보여야 합니다. 결제 추천 화면에서 관심 카테고리 또는 브랜드를 고르고 예상 결제금액(예: `10000`원)을 입력한 뒤 추천 카드가 표시되는지 확인합니다. 카드 고정이나 닉네임 변경을 시도하면 `403`과 조회 전용 안내가 표시됩니다. 결제 화면에서는 간편비밀번호 입력 전에 안내가 표시됩니다.

**서버**에서 8단계와 같은 MySQL 접속 방식으로 [개발용 시드](../backend/db/data.sql)의 회원 3개가 없는지 확인합니다. 아래 조회의 결과는 0건이어야 합니다.

```sql
SELECT COUNT(*) FROM member
WHERE email IN ('active@example.com', 'suspended@example.com', 'withdrawn@example.com');
```


### 허용하지 않은 도메인·Host 요청 거부

**서버**에서 Cloudflare를 거치지 않고 `127.0.0.1`의 nginx에 직접 요청합니다. 먼저 허용 도메인으로 정상 응답을 확인한 뒤, 허용하지 않은 SNI와 Host를 각각 확인합니다.

```bash
curl --noproxy '*' -fsSI --resolve doori.moiys.cloud:443:127.0.0.1 https://doori.moiys.cloud/
curl --noproxy '*' -ksSI --resolve moiys.cloud:443:127.0.0.1 https://moiys.cloud/
curl --noproxy '*' -ksSI --resolve other.invalid:443:127.0.0.1 https://other.invalid/
curl --noproxy '*' -ksSI https://127.0.0.1/
curl --noproxy '*' -sSI --resolve doori.moiys.cloud:443:127.0.0.1 -H 'Host: other.invalid' https://doori.moiys.cloud/
curl --noproxy '*' -sSI --resolve other.invalid:80:127.0.0.1 http://other.invalid/
```

**기대 결과:** 첫 요청은 `200`입니다. `moiys.cloud`, `other.invalid`, IP 직접 접속은 443에서 TLS 핸드셰이크 오류가 납니다. 허용 SNI에 다른 Host를 보낸 요청과 80의 다른 Host 요청은 HTTP 응답 없이 연결이 닫힙니다. curl은 TLS 라이브러리에 따라 빈 응답(`52`) 또는 연결 종료 오류(`56`)로 표시할 수 있습니다.

### 관리 API 차단

**로컬 브라우저 → PowerShell**에서 로그인 또는 재발급 응답의 `data.accessToken`을 복사해 숨김 입력으로 전달한 뒤 관리 API의 응답을 확인합니다.

**주의** 토큰 값을 명령줄, 이슈 기록, 스크린샷에 남기지 않습니다.

```powershell
$token = Read-Host '시험 계정 액세스 토큰' -MaskInput
try {
    "Authorization: Bearer $token" | curl.exe -sS -o NUL -w '%{http_code}\n' --header '@-' `
        -X POST "$base/api/admin/notifications/batch/performance-shortage/run"
} finally {
    Remove-Variable token
}
```

**기대 결과:** 유효한 로그인 토큰으로 호출하면 `404`가 반환됩니다.

### 요청 제한

**로컬 PowerShell**에서 아래 네 경로를 요청 제한 확인용으로만 짧게 연속 호출합니다. `<시험 메일 주소>`는 본인이 받는 시험용 주소를 사용합니다. 가입 메일에는 미가입 주소, 재설정 메일에는 등록한 시험 계정 주소를 사용합니다. 로그인에는 일부러 틀린 문자열을 보냅니다.

```powershell
$loginBody = @{ email = '<시험 계정 메일 주소>'; password = 'invalid-for-rate-check' } | ConvertTo-Json -Compress
$signupBody = @{ email = '<미가입 시험 메일 주소>' } | ConvertTo-Json -Compress
$resetBody = @{ email = '<시험 계정 메일 주소>' } | ConvertTo-Json -Compress
1..8 | ForEach-Object { $loginBody | curl.exe -sS -H 'Content-Type: application/json' --data-binary '@-' -w '\n%{http_code}\n' "$base/api/auth/login" }
1..8 | ForEach-Object { curl.exe -sS -o NUL -w '%{http_code}\n' -X POST "$base/api/auth/guest-login" }
1..5 | ForEach-Object { $signupBody | curl.exe -sS -H 'Content-Type: application/json' --data-binary '@-' -w '\n%{http_code}\n' "$base/api/auth/signup/email-verifications" }
1..5 | ForEach-Object { $resetBody | curl.exe -sS -H 'Content-Type: application/json' --data-binary '@-' -w '\n%{http_code}\n' "$base/api/auth/password/reset-link" }
```

**서버 `/opt/yigo`**에서 `prod exec -T nginx nginx -t`와 `prod logs --tail 100 nginx`를 실행해 설정 문법과 네 경로의 요청 기록을 확인합니다. Cloudflare에도 요청 제한을 설정했다면 어느 계층이 차단했는지 로그를 대조합니다.

**기대 결과:** nginx 문법 검사가 성공하고 네 경로 각각에서 `429`가 반환됩니다. nginx 로그에 요청한 공인 IP가 기록되며, 응답 본문을 확인하면 코드가 `TOO_MANY_REQUESTS`입니다.

### EC2 인스턴스 재기동

**AWS 콘솔 서울**에서 6개 서비스가 기동 중인 인스턴스를 정지했다가 다시 시작합니다. 자동 복구 검사를 위해 `prod stop`은 실행하지 않습니다.

`EC2 → Instances → 인스턴스 선택 → Instance state → Stop instance`를 실행합니다. `Stopped` 상태에서 `Start instance`를 선택합니다. 인스턴스가 `Running`으로 표시되고 상태 검사를 통과하면 현재 공인 IPv4를 기록합니다. [EC2 정지·시작](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/Stop_Start.html) · [Docker 재시작 정책](https://docs.docker.com/engine/containers/start-containers-automatically/)

**기대 결과:** 인스턴스가 `Stopped`에서 `Running`으로 전환되고 상태 검사를 통과합니다.

### DNS와 서비스 자동 복구

**서버 `/opt/yigo`**에서 3단계의 SSH 명령에 현재 IP를 넣어 연결하고, 6단계의 `prod` 함수를 다시 정의합니다. `up-prod.sh`를 실행하지 않은 상태에서 이번 부팅의 DNS 로그와 서비스 상태를 확인합니다.

```bash
sudo journalctl -b -u yigo-dns-update.service --no-pager
systemctl show -p Result yigo-dns-update.service
prod ps
prod logs --timestamps --tail 100 backend
```

**Cloudflare 콘솔**의 `DNS → Records`에서 `doori`의 A 레코드를 현재 공인 IPv4와 대조하고 프록시 상태를 확인합니다.

**기대 결과:** 이번 부팅의 DNS 로그에 `Updated proxied A record` 또는 `DNS already points to`가 표시되고 유닛은 `Result=success`입니다. 6개 서비스가 기동하고 이번 부팅 이후 백엔드 로그에 `Started WalletApplication`이 표시됩니다. `doori`의 A 레코드는 현재 공인 IPv4를 가리키고 상태는 `Proxied`입니다.

### HTTPS 자동 복구

**로컬 PowerShell**에서 백엔드 시작 완료 후 HTTPS가 복구됐는지 확인합니다. 수동 기동이나 DNS 재실행이 필요했다면 자동 복구 검사 결과에 실패와 원인을 남깁니다.

```powershell
curl.exe -fsSI https://doori.moiys.cloud/
curl.exe -fsS -o NUL -w '%{http_code}\n' https://doori.moiys.cloud/api/terms
```

**기대 결과:** 수동 기동이나 DNS 재실행 없이 두 응답이 모두 `200`입니다.

### 완료 기록표

아래 표는 9단계뿐 아니라 1·6·8단계와 [운영 런북의 모니터링](production-runbook.md#4-모니터링) 결과를 모은 전체 설치 기록입니다. 문서의 결과 칸은 비워 둡니다. 표를 배포 이슈나 PR에 복사한 뒤 그곳에서 결과 칸을 채웁니다.

| 위치 | 확인 방법 | 기대 결과 | 결과 |
| --- | --- | --- | --- |
| 로컬·서버 | 1·6단계 SHA 비교 | 두 이미지와 서버 HEAD가 같은 SHA | |
| 서버 | SNI 원본 확인 | Let's Encrypt 발급자·만료일·지문 기록 | |
| 서버 | 강제 갱신 전후 비교 | 지문 변경, nginx ID·재시작 수 동일 | |
| 로컬, 비Cloudflare | 원본 스캔과 비허용 IP에서 SSH 확인 | 서비스 포트 폐쇄·필터링, 22는 지정 IP만 허용 | |
| 로컬 | 브라우저 로그인·재발급·Origin POST | 쿠키 `Secure`·`HttpOnly`·`SameSite=Lax`, 재발급 200, CORS 403 없음 | |
| 로컬 | 약관·가입·이메일 인증·재설정 | 네이버 인증·재설정 메일 수신, 가입 성공 | |
| 로컬 | HTTPS 헤더·SPA 새로고침 | 헤더 4종 각 1회, nginx 버전 미노출, 딥링크 200 | |
| 서버 | 허용하지 않은 도메인·Host 요청 거부 | 허용 도메인 `200`, 다른 SNI·IP의 TLS 거부, 다른 Host에 HTTP 응답 없음 | |
| 로컬·서버 | 게스트를 포함한 네 인증 경로 반복 요청과 nginx 로그 | nginx 429와 요청자 공인 IP 기록 | |
| 로컬 | 게스트 로그인과 데모 데이터, 금액 입력 후 추천 | 카드 7장·포인트 3종·멤버십 2건·카드 추천 | |
| 서버 | 개발용 회원 3개 SQL 조회 | 일치하는 회원 0건 | |
| 서버 | 8단계 전용 계정·초기 데이터 조회 | 앱 계정, `wallet.*` 권한, 초기 회원·토큰 각 0건 | |
| 서버 | 가입 전에 운영 시드의 `Loading` 로그와 `member` 집계 확인 | `90`, `91`, `93`, `94`만 적재, `data.sql` 미적재, `member` 0건 | |
| 로컬 | 시험 계정 토큰으로 관리 API 요청 | 404 | |
| 로컬 | SSH 터널에서 Prometheus·Grafana | 백엔드 `UP`, Grafana JVM 지표 표시 | |
| 서버 | 기동 직후·주요 API 호출 후 메모리 기록 | OOM 없음, 재시작 0회, 지속적인 스왑 입출력 없음 | |
| AWS·Cloudflare·서버·로컬 | 수동 컨테이너 정지·기동 없이 Stop → Start 후 공인 IP·DNS 로그·HTTPS 비교 | 현재 IP 반영, 프록시 유지, HTTPS 자동 복구 | |
| 서버·PR | 6단계 `stat` 및 PR `secret-scan` 확인 | 설정 파일 3개 `600`, gitleaks에서 비밀값 미검출 | |
