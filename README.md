# 두리 (Doori)

보유 카드의 실적과 혜택 조건을 계산해 결제 직전 가장 유리한 카드를 추천하는 전자지갑 서비스입니다.

**KB IT's Your Life 7기 팀 프로젝트를 바탕으로, 백엔드를 Spring Legacy에서 Spring Boot 4.1로 전환하고 인증·테스트·배포·모니터링을 개선한 개인 고도화 저장소입니다.**

**데모:** <https://doori.moiys.cloud>

회원가입 없이 로그인 화면의 "게스트로 둘러보기"로 체험할 수 있습니다(조회 전용). 비용 관리를 위해 필요할 때만 서버를 켜므로 접속되지 않을 수 있습니다.

> 비상업적 프로젝트이며 실제 금융기관, 카드사 및 멤버십 운영사와 제휴·후원·승인 관계가 없습니다. 회사명과 서비스명은 기능과 테스트 데이터 설명을 위한 것이며, 공개 이미지는 가상 카드 이미지로 구성합니다.

## 서비스 화면

| 메인 화면 | 카드 목록 | 결제 화면 |
| :---: | :---: | :---: |
| <img src="docs/images/screenshots/home.png" width="240" alt="두리 메인 화면"> | <img src="docs/images/screenshots/card-list.png" width="240" alt="두리 보유 카드 목록 화면"> | <img src="docs/images/screenshots/payment.png" width="240" alt="두리 결제 화면"> |
| 보유 카드와 혜택 현황 확인 | 등록 카드 목록 조회 | 결제 조건에 따른 최적 카드 추천 |

> 팀 프로젝트에서 구현한 화면입니다. 전체 기능은 [주요 기능](docs/features.md#주요-기능)에서 확인할 수 있습니다.

## 시스템 아키텍처

![브라우저 요청이 Cloudflare와 nginx를 거쳐 백엔드, MySQL, Redis로 이어지고 Prometheus와 Grafana로 모니터링하는 단일 EC2 구성도](docs/images/system_architecture.png)

## 담당 범위

- **팀 프로젝트** (2026-07-09 ~ 2026-08-14, 팀 이고허장): 회원·인증, 보유 카드, 알림 백엔드를 담당했습니다. 세부 내용은 [팀 프로젝트 담당 범위](docs/features.md#팀-프로젝트-담당-범위)에 있습니다.
- **개인 고도화** (2026-09-29 ~ 진행 중): [`d340774`](https://github.com/MOIYS/yigo-heojang-springboot/commit/d340774a88c9bbed17440e00513efd04788e736e)를 기준선으로 백엔드 전환, 인증 강화, 테스트·CI, 배포, 모니터링을 진행했습니다. AI Server는 범위에서 제외합니다.

## 개인 고도화

| 구분 | 팀 프로젝트 | 현재 |
| --- | --- | --- |
| 실행 환경 | Java 17, Spring Framework 5.3, WAR + 외부 Tomcat 9 | Java 21, Spring Boot 4.1, 실행 JAR |
| 설정·JSON | XML Context, Jackson 2 수동 등록 | Java Config + Boot 자동 구성, Jackson 3 |
| DB 스키마 | `schema.sql` 수동 실행 | Flyway 마이그레이션 |
| Access Token 검증 | 커스텀 서블릿 필터 | Spring Security Resource Server, HS256 고정 |
| Refresh Token | JWT, 회전 없음 | 난수(opaque) 토큰, 재발급마다 회전, 재사용 탐지 |
| Secret | 소스 코드에 JWT Secret 하드코딩 | 환경변수로 분리, 누락 시 기동 실패 |
| 테스트·CI | 단위·일부 통합 테스트, 프론트엔드 빌드 | 인증·알림 통합 테스트 보강, Newman 계약 테스트, JaCoCo, gitleaks 추가 |
| 배포 | 운영 배포 구성 없음 | GHCR 이미지, EC2 + Docker Compose, Cloudflare·nginx HTTPS |
| 모니터링 | 없음 | Actuator, Prometheus, Grafana |

### 주요 작업

- **API 계약을 지킨 프레임워크 전환:** Newman 계약 테스트를 CI에 넣은 뒤 Spring Boot 4.1과 Jackson 3을 나눠 전환했습니다. ([#63](https://github.com/MOIYS/yigo-heojang-springboot/pull/63), [#70](https://github.com/MOIYS/yigo-heojang-springboot/pull/70), [#71](https://github.com/MOIYS/yigo-heojang-springboot/pull/71))
- **동시 재발급 제어:** 같은 Refresh Token으로 5건을 동시에 요청하면 1건만 새 토큰을 받고 4건은 409로 응답하는 것을 통합 테스트로 확인했습니다. 로그인과 비밀번호 재설정·탈퇴의 경합도 막았습니다. ([#94](https://github.com/MOIYS/yigo-heojang-springboot/pull/94), [#115](https://github.com/MOIYS/yigo-heojang-springboot/pull/115))
- **인증 표준화:** 기존 응답을 유지하며 Spring Security로 옮긴 뒤 CORS, 서명 알고리즘, 보안 헤더를 별도 PR로 변경했습니다. ([#99](https://github.com/MOIYS/yigo-heojang-springboot/pull/99), [#103](https://github.com/MOIYS/yigo-heojang-springboot/pull/103), [#104](https://github.com/MOIYS/yigo-heojang-springboot/pull/104), [#107](https://github.com/MOIYS/yigo-heojang-springboot/pull/107))
- **운영 환경 구축:** 비밀값을 제외한 컨테이너 이미지를 만들고, 인증서 갱신과 재기동 후 DNS 변경을 자동화했습니다. ([#128](https://github.com/MOIYS/yigo-heojang-springboot/pull/128), [#129](https://github.com/MOIYS/yigo-heojang-springboot/pull/129))

## 주요 기술 결정

| 결정 | 이유 |
| --- | --- |
| [ADR-0001](docs/adr/0001-risk-based-regression-testing-before-migration.md) 전환 전 회귀 검증 체계 구축 | WAR와 JAR에 같은 HTTP 요청을 보내 동작 변화를 비교하기 위함 |
| [ADR-0007](docs/adr/0007-separate-boot4-and-jackson3-migration.md) Boot 4와 Jackson 3 전환 분리 | 문제의 원인이 어느 전환인지 구분하기 위함 |
| [ADR-0009](docs/adr/0009-refresh-token-rotation.md) 회원 행부터 잠그는 토큰 회전 | 정상적인 동시 요청과 탈취가 의심되는 재사용을 구분하기 위함 |
| [ADR-0010](docs/adr/0010-spring-security-resource-server-migration.md) Spring Security 단계적 전환 | 의도한 응답 변경과 회귀를 구분하기 위함 |
| [ADR-0011](docs/adr/0011-single-ec2-deployment-with-cloudflare-https.md) 단일 EC2와 Cloudflare HTTPS | 고정 IP 비용 없이 같은 도메인과 HTTPS를 유지하기 위함 |

전체 결정 기록은 [docs/adr](docs/adr)에 있습니다.

## 기술 스택

| 구분 | 기술 |
| --- | --- |
| Backend | Java 21, Spring Boot 4.1, Spring MVC, MyBatis 3.5, Flyway |
| 인증 | JJWT(Access Token 발급), Spring Security Resource Server(검증) |
| Database·Cache | MySQL 8.4, Redis 7.2, Jedis |
| Test·CI | JUnit 6, Newman, k6, JaCoCo, gitleaks, GitHub Actions |
| Infra·Monitoring | AWS EC2, Docker Compose, nginx, Cloudflare, Prometheus, Grafana |
| Frontend (팀 프로젝트) | Vue 3, Vite, Pinia, Axios |

## 문서

- **실행:** [Backend](backend/README.md) · [Frontend](frontend/README.md)
- **테스트:** [단위·통합 테스트](backend/README.md#테스트) · [API 계약 테스트](api-test/README.md) · [Boot 전환 전 k6 기준선](https://github.com/MOIYS/yigo-heojang-springboot/blob/70e08b47446f975b51085893946e31f5f7b9d364/performance/README.md#측정-결과)
- **운영:** [최초 설치](docs/production-setup.md) · [운영 런북](docs/production-runbook.md) · [이미지 게시](docs/ghcr-publishing.md)

## 한계

- **Mock 결제:** 실제 PG가 아닌 Mock 채널로 결제를 처리합니다.
- **단일 서버:** 서버에 장애가 나면 웹, API, DB, 모니터링이 함께 중단됩니다.
- **수동 배포:** 이미지 업로드와 버전 교체를 직접 실행하며, 백엔드 교체 중 API가 잠시 502를 반환할 수 있습니다.
- **챗봇 미배포:** 운영 환경에서는 챗봇을 사용할 수 없습니다.
- **동시성 검토 범위:** 다른 팀원이 구현한 도메인의 동시성 문제는 검토하지 않았습니다.
