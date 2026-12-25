# EC2 데모 배포 런북

이 절차는 포트폴리오 데모를 EC2에서 Cloudflare HTTPS로 제공하고, 원본 인증서 갱신과 중지·시작 후 DNS 복구를 자동화합니다. 완료하면 서비스는 도메인으로, Prometheus와 Grafana는 SSH 터널로 확인할 수 있습니다.

## 시작 전 준비

- 가비아 도메인, Cloudflare Free Zone을 만들 수 있는 계정, EC2와 보안 그룹을 관리할 AWS 계정, 네이버 메일 계정, GHCR 이미지 게시 권한을 준비합니다. Cloudflare 토큰과 네이버 앱 비밀번호는 아래 단계에서 발급합니다. GHCR 토큰은 [이미지 게시 가이드](ghcr-publishing.md)의 범위를 사용합니다.
- 서버는 Ubuntu 24.04 LTS x86_64, 체크아웃 경로는 `/opt/yigo`, 운영 설정은 `/opt/yigo/.env`를 기준으로 설명합니다. 도메인은 `doori.moiys.cloud`입니다.
- 로컬에서 SSH, `dig`, `curl`, `nmap`을 실행할 수 있는 환경을 준비합니다.
- **서버** 명령은 동일한 SSH 세션의 저장소 루트(`/opt/yigo`) 경로에서 실행합니다. 재접속하면 `cd /opt/yigo`와 아래에서 정의하는 `prod` 함수를 다시 입력합니다.

## 1. 도메인과 Cloudflare [웹 콘솔]

1. Cloudflare에 도메인을 추가합니다. 기존 메일·웹 DNS 레코드를 옮긴 뒤 가비아에서 Cloudflare가 지정한 네임서버로 바꿉니다. 기존 DNSSEC를 사용했다면 전환 전에 기존 DS 레코드 처리 절차를 확인합니다. 정상 상태는 Cloudflare Zone이 `Active`이고 `dig NS moiys.cloud +short`가 지정된 네임서버를 반환하는 것입니다. [가비아 네임서버 변경](https://customer.gabia.com/faq/detail/286/26000) · [Cloudflare 활성화](https://developers.cloudflare.com/dns/zone-setups/full-setup/setup/)
2. 데모 호스트의 A 레코드 한 건을 생성하고 **Proxied**를 켭니다. EC2 주소가 아직 없으면 2단계 직후 실제 주소를 입력합니다. SSL/TLS 모드는 **Full (strict)**로 설정합니다. HTTPS는 원본 인증서를 설치한 뒤 확인합니다. [Full (strict) 요구 조건](https://developers.cloudflare.com/ssl/origin-configuration/ssl-modes/full-strict/)
3. **Zone → DNS → Edit** 권한으로 해당 Zone 하나에만 적용되는 API 토큰을 발급합니다. 토큰은 서버 자격 파일에 저장할 때까지 비밀번호 관리자로 보관합니다. Certbot과 DNS 갱신은 이 파일을 함께 사용합니다. [Certbot Cloudflare 토큰 권한](https://certbot-dns-cloudflare.readthedocs.io/en/stable/)
4. 무료 플랜 WAF 요청 제한은 규칙 1개, IP 집계, 10초 집계·차단 구간을 지원합니다. 데모의 세 인증 경로 제한은 nginx에 설정돼 있습니다. Cloudflare에서 추가 제한을 켰다면 테스트 요청이 어느 계층에서 차단됐는지 확인합니다. Cloudflare 경유 k6 요청은 엣지 정책의 제한이나 차단을 받을 수 있습니다. [Cloudflare 무료 플랜 제한](https://developers.cloudflare.com/waf/rate-limiting-rules/#availability)

## 2. EC2와 보안 그룹 [AWS 콘솔]

1. Ubuntu 24.04 LTS **x86_64 t3.small** 인스턴스를 만들고 공인 IPv4 자동 할당을 사용합니다. 인스턴스 메타데이터 옵션은 **IMDS endpoint Enabled, IMDSv2 Required**로 설정합니다. 발급된 주소를 1단계 A 레코드에 입력합니다. [EC2 IMDSv2 설정](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/configuring-IMDS-new-instances.html)
2. 보안 그룹 인바운드는 TCP 80·443에 [Cloudflare 공식 IPv4·IPv6 대역](https://www.cloudflare.com/ips/)을, TCP 22에는 본인의 공인 IP만 허용합니다. AWS 규칙 할당량을 확인합니다. 대역이 바뀌면 보안 그룹과 [nginx의 신뢰 대역](../backend/docker/nginx/default.prod.conf)을 같은 작업에서 갱신합니다. 정상 결과는 본인 IP에서 SSH가 되고, 외부 비Cloudflare 주소에서 원본 웹·DB·관리 포트 연결이 실패하는 것입니다.

## 3. 서버 초기화와 비밀값 [서버]

1. `swapon --show`로 기존 스왑을 확인합니다. 스왑이 없다면 디스크 여유를 확인하고 다음을 실행합니다. 기존 `/swapfile`이 있다면 그 상태부터 확인합니다.

   ~~~bash
   sudo fallocate -l 2G /swapfile
   sudo chmod 600 /swapfile
   sudo mkswap /swapfile
   sudo swapon /swapfile
   printf '%s\n' '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
   sudo timedatectl set-timezone Asia/Seoul
   free -m
   swapon --show
   ~~~

   스왑 약 2 GiB가 표시돼야 합니다. `fstab` 추가는 최초 한 번만 수행합니다.
2. [Docker의 Ubuntu 설치 절차](https://docs.docker.com/engine/install/ubuntu/)를 따라 Engine·Compose 플러그인을 설치합니다. `sudo docker compose version`과 `sudo systemctl is-active docker`를 확인합니다. 아래 패키지도 준비합니다.

   ~~~bash
   sudo apt-get update
   sudo apt-get install -y certbot python3-certbot-dns-cloudflare jq curl openssl git procps
   sudo certbot plugins
   ~~~

   플러그인 목록에 `dns-cloudflare`가 있어야 합니다. Certbot의 기본 갱신 타이머는 5단계에서 확인합니다.
3. 배포할 저장소를 `/opt/yigo`에 준비합니다. 최초 체크아웃은 `sudo git clone --branch <검증할 브랜치> https://github.com/MOIYS/yigo-heojang-springboot.git /opt/yigo`로 합니다. 아래 보호 파일 생성 명령은 **최초 설정 때만** 실행합니다. 이후에는 이미 채운 파일을 편집합니다.

   ~~~bash
   cd /opt/yigo
   sudo install -d -m 700 /etc/yigo /etc/yigo/tls
   sudo install -m 600 .env.prod.example .env
   sudo install -m 600 /dev/null /etc/yigo/cloudflare.ini
   sudo install -m 600 /dev/null /etc/yigo/dns.env
   sudoedit .env /etc/yigo/cloudflare.ini /etc/yigo/dns.env
   sudo stat -c '%a %n' .env /etc/yigo/cloudflare.ini /etc/yigo/dns.env
   ~~~

   - `.env`에는 `IMAGE_SHA`, `APP_DOMAIN`(호스트명만), `TLS_CERT_DIR=/etc/yigo/tls`, 전용 `MYSQL_USER`와 나머지 값을 채웁니다. DB root·앱, Redis, JWT, Grafana용 비밀값은 로컬·테스트 값과 별도로 각각 새로 생성합니다. SMTP 값은 4단계에서 채웁니다.
   - `/etc/yigo/cloudflare.ini`에는 `dns_cloudflare_api_token = ...` 한 줄을 저장합니다. 환경변수·명령 인자·셸 이력에 토큰을 넣지 않습니다.
   - `/etc/yigo/dns.env`에는 `APP_DOMAIN=doori.moiys.cloud`과 `CLOUDFLARE_ZONE_ID=...`를 저장합니다. 모두 `600`이어야 합니다.

## 4. 네이버 SMTP [웹 콘솔 → 서버]

1. 네이버 메일 설정에서 POP3/SMTP 또는 IMAP/SMTP를 활성화합니다. 네이버 계정의 2단계 인증을 켜고 메일 앱 비밀번호를 별도로 발급합니다.
2. 서버 `.env`의 `MAIL_HOST=smtp.naver.com`, `MAIL_PORT=587`, `MAIL_USERNAME`과 `MAIL_FROM`에 네이버 메일 주소, `MAIL_PASSWORD`에 앱 비밀번호를 설정합니다. Compose가 SMTP 인증과 STARTTLS를 활성화합니다. 기동 후 가입·재설정 메일로 수신까지 확인합니다.

공식 도움말은 1회 수신자 100명과 과다 발송 시의 제한을 안내합니다. **개인 SMTP 계정의 정확한 일일 발송 한도는 확인 필요**입니다. [SMTP 설정](https://help.naver.com/service/30029/contents/21344) · [발송 제한](https://help.naver.com/service/30029/contents/21159)

## 5. 인증서, 자동화, 최초 기동과 시드 [서버]

### 최초 인증서 발급

Cloudflare Zone이 활성 상태이고 `.env`에 값이 채워져 있어야 합니다. `docker compose config --quiet`를 사용하면 비밀값이 포함된 설정 전체를 출력하지 않고 검사할 수 있습니다.

~~~bash
prod() { sudo docker compose --env-file .env -f docker-compose.prod.yml "$@"; }
prod config --quiet
read -r -p '데모 호스트명: ' domain
read -r -p 'ACME 알림 이메일: ' acme_email
sudo certbot certonly --dns-cloudflare \
  --dns-cloudflare-credentials /etc/yigo/cloudflare.ini \
  --cert-name yigo-prod -d "$domain" --email "$acme_email" --agree-tos
sudo bash scripts/deploy/deploy-cert.sh /etc/letsencrypt/live/yigo-prod
~~~

정상 결과는 `/etc/yigo/tls` 아래의 `fullchain.pem`과 `privkey.pem`을 nginx가 읽을 수 있는 상태입니다. 원본 인증서 없이 nginx가 시작되면 기동이 실패하므로 이 단계가 먼저입니다.

### 인증서 갱신과 부팅 DNS 갱신

~~~bash
sudo tee /etc/letsencrypt/renewal-hooks/deploy/yigo-nginx >/dev/null <<'EOF'
#!/bin/sh
exec /usr/bin/bash /opt/yigo/scripts/deploy/deploy-cert.sh
EOF
sudo chmod 700 /etc/letsencrypt/renewal-hooks/deploy/yigo-nginx
sudo systemctl enable --now certbot.timer
systemctl list-timers certbot.timer
sudo certbot renew --dry-run

sudo install -m 644 scripts/deploy/systemd/yigo-dns-update.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now yigo-dns-update.service
sudo journalctl -u yigo-dns-update.service -n 15 --no-pager
~~~

- Certbot 타이머에 다음 실행 시각이 표시되고 dry-run 성공이 출력됩니다. 실제 갱신에 성공하면 배포 훅이 인증서 쌍을 교체하고 `nginx -t` 후 reload합니다. nginx가 정지 중이면 다음 기동에서 새 인증서를 읽습니다. 훅과 갱신 결과는 `sudo journalctl -u certbot.service`에서 확인합니다. 장기간 정지 후에는 서비스 공개 전에 8단계의 원본 인증서 만료일을 확인합니다.
- DNS 유닛은 부팅 시 네트워크 준비 후 실행됩니다. 로그에서 `Updated proxied A record` 또는 `DNS already points to`를 확인합니다. 실패 시 `sudo systemctl status yigo-dns-update.service`와 journal을 확인합니다. 갱신 요청 뒤 응답이 유실되면 레코드가 이미 바뀌었을 수 있습니다. 콘솔에서 현재 A 레코드를 확인하거나 `sudo systemctl start yigo-dns-update.service`로 재실행합니다. 같은 IP면 갱신 요청을 생략합니다.

### 최초 기동과 데모 시드

~~~bash
sudo sh scripts/deploy/up-prod.sh --pull always
prod ps
prod logs --tail 100 backend
~~~

6개 서비스가 기동하고 백엔드 로그에서 빈 `wallet`에 Flyway V1 적용이 완료돼야 합니다. `MYSQL_USER` 계정은 빈 MySQL 볼륨의 최초 초기화 때 생성됩니다. 이후 `.env` 값만 바꿔서는 기존 볼륨의 계정이나 비밀번호가 바뀌지 않습니다.

**빈 데모 DB에 한 번만** 아래 명령을 순서대로 실행합니다. 각 명령의 종료 코드가 0일 때 다음 명령으로 넘어갑니다. 데모는 아래 네 시드만 적재합니다. `93`에는 접근이 제한된 데모에서 카드 등록을 보여주기 위한 가상 카드가 포함됩니다.

~~~bash
seed() {
  prod exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" --default-character-set=utf8mb4 wallet' < "$1"
}
seed backend/db/90_seed_reference_data.sql
seed backend/db/91_seed_card_benefit.sql
seed backend/db/93_seed_mock_card.sql
seed backend/db/94_seed_membership_usage_place.sql
~~~

### 메모리 기록 [서버]

6개 서비스 기동 직후 아래 명령을 실행합니다. 같은 명령을 주요 API 호출 직후 반복하고, 호출 중에는 별도 SSH 창에서 `vmstat 1 10`을 실행합니다. 다음 표에 값을 기록합니다.

~~~bash
free -m
sudo docker stats --no-stream $(prod ps -q)
vmstat 1 10
sudo docker inspect --format '{{.Name}} OOMKilled={{.State.OOMKilled}} RestartCount={{.RestartCount}}' $(prod ps -q)
~~~

| 시점 | free/available/swap MiB | 서비스별 메모리 | vmstat si/so | OOMKilled/RestartCount |
| --- | --- | --- | --- | --- |
| 기동 직후 | | | | |
| 주요 API 호출 후 | | | | |

정상 기준은 전 서비스 `OOMKilled=false`, 재시작 0회, 호출 중 `si/so`가 계속 발생하지 않는 상태입니다. `vmstat` 첫 줄은 부팅 이후 평균이므로 이후 간격별 행을 판단에 사용합니다. 기준을 벗어나면 측정값과 조정안을 보고하고 한도 변경은 별도로 결정합니다.

## 6. 모니터링, 종료, 재기동 [로컬 / 서버 / AWS 콘솔]

- **로컬**에서 `ssh -N -L 3000:127.0.0.1:3000 -L 9090:127.0.0.1:9090 ubuntu@<EC2-공인-IP>`를 실행합니다. `http://127.0.0.1:3000`에서 Grafana에 로그인하고, `http://127.0.0.1:9090/targets`에서 백엔드 `UP`을 확인합니다.
- **서버**에서 `prod stop`으로 서비스를 멈추고 볼륨을 보존합니다. **AWS 콘솔**에서 인스턴스를 **Stop**합니다. 다시 시작하면 콘솔에서 새 IPv4를 확인하고, DNS 유닛의 journal과 도메인 HTTPS 응답을 대조합니다. 수동으로 멈춘 Compose는 **서버**에서 `sudo sh scripts/deploy/up-prod.sh`로 다시 기동합니다.
- EC2 정지 중에는 인스턴스 사용료가 중단되지만 EBS와 보관 중인 스냅샷 등은 계속 과금될 수 있습니다. 기동 중에는 리전별 인스턴스·공인 IPv4·전송 요금과 T3 Unlimited 초과 크레딧을 확인합니다. 일반 AWS 제공 공인 IPv4 요금은 공식 표에서 시간당 $0.005로 안내합니다. [EC2 상태별 과금](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-instance-lifecycle.html) · [IPv4 과금](https://aws.amazon.com/vpc/pricing/) · [T3 CPU 크레딧](https://aws.amazon.com/ec2/instance-types/t3/)

## 7. 이미지 교체 [로컬 → 서버]

- **로컬**에서 머지 전에는 검증할 브랜치의 커밋, squash 머지 후에는 `develop`의 새 커밋으로 빌드·검사·push합니다. 두 이미지의 동일한 `checked SHA`와 익명 pull 성공을 확인합니다. [GHCR 게시 절차](ghcr-publishing.md)
- **서버**에서 기존 SHA를 기록하고 `.env`의 `IMAGE_SHA`를 새 SHA로 바꾼 뒤 `sudo sh scripts/deploy/up-prod.sh --pull always`를 실행합니다. `prod images`와 `prod ps`로 두 태그와 서비스 상태를 확인합니다. 초기 시드는 기존 DB에 재적재하지 않습니다.

## 8. 이슈 #122 완료 조건 기록 [로컬 / 서버 / 웹 콘솔]

새 셸에서 명령을 실행할 때는 `domain`에 `.env`의 `APP_DOMAIN`과 같은 호스트명을 지정합니다. DB 초기 건수와 개발 시드 계정 로그인 실패를 신규 가입 시험보다 먼저 확인합니다.

| 위치 | 확인 방법 | 기대 결과 | 결과 |
| --- | --- | --- | --- |
| 서버 | `openssl s_client -connect 127.0.0.1:443 -servername "$domain" </dev/null 2>/dev/null \| openssl x509 -noout -issuer -dates -fingerprint -sha256` | SNI 원본 발급자 Let's Encrypt, 유효기간과 지문 기록 | |
| 서버 | 갱신 전후 위 SNI 명령과 `prod ps -q nginx`, `sudo docker inspect --format '{{.RestartCount}}' "$(prod ps -q nginx)"` 비교 | 인증서 지문 변경, 컨테이너 ID·재시작 수 동일 | |
| 로컬, 비Cloudflare | `nmap -Pn -p 22,80,443,3306,6379,8080,8081,9090,3000 <EC2-공인-IP>`, SSH 비허용 IP에서도 22를 확인 | 원본 서비스 포트 폐쇄 또는 필터링, 22는 지정 IP만 접속 | |
| 로컬 | 브라우저로 로그인 후 Network에서 refresh 쿠키와 만료 후 재발급 요청 확인. `Origin`이 붙은 POST 응답 확인 | `Secure`·`HttpOnly`·`SameSite=Lax`, 재발급 200, POST CORS 403 없음 | |
| 로컬 | 브라우저에서 가입 약관 동의, 이메일 인증, 비밀번호 재설정 실행 | 네이버 SMTP 인증·재설정 메일 수신과 신규 가입 성공 | |
| 로컬 | `curl -sI "https://$domain/"`와 `curl -sI "https://$domain/api/terms"`, 등록된 SPA 딥링크 새로고침 | 보안 헤더 4종 각 1회, nginx 버전 미노출, 딥링크 200과 정상 화면 | |
| 로컬·서버 | 시험 계정으로 세 인증 경로의 요청을 각각 짧게 연속 실행하고 `prod logs nginx` 확인 | nginx의 429 응답과 요청자 공인 IP 기록 | |
| 서버 | 아래의 전용 계정·초기 데이터 조회 | `CURRENT_USER()`는 앱 계정, 데이터 권한은 `wallet.*`, 초기 회원·토큰 0건 | |
| 로컬 | 신규 가입 전에 기존 개발 시드의 테스트 계정 3개로 로그인 시도 | 로그인 실패 | |
| 로컬 | 유효한 로그인 액세스 토큰으로 `POST /api/admin/notifications/batch/performance-shortage/run` 호출 | 404 | |
| 로컬 | SSH 터널에서 Prometheus Targets와 Grafana JVM 대시보드 확인 | 백엔드 UP, JVM 지표 표시 | |
| AWS 콘솔·서버 | Stop → Start 후 공인 IP와 Cloudflare A 레코드 비교. `journalctl -u yigo-dns-update.service`와 도메인 접속 확인 | 새 IP 반영, 프록시 켜짐, HTTPS 복구 | |
| 서버·PR | `sudo stat -c '%a %n' .env /etc/yigo/cloudflare.ini`와 PR의 `secret-scan` 확인 | 둘 다 600, gitleaks에서 비밀값 미검출 | |

**서버**에서 회원 가입 시험 전에 전용 계정과 초기 데이터를 기록합니다.

~~~bash
prod exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" wallet' <<'SQL'
SELECT CURRENT_USER();
SHOW GRANTS;
SELECT 'member' AS table_name, COUNT(*) AS row_count FROM member
UNION ALL SELECT 'refresh_token', COUNT(*) FROM refresh_token;
SQL
~~~

백엔드 HSTS 단독 계약과 로컬·CI 전체 시드의 분리 전후 행 수는 앞 단계의 통합 테스트 및 임시 DB 비교 결과를 이슈에 첨부합니다.
