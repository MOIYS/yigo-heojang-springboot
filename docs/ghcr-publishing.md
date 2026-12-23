# GHCR 이미지 올리기

백엔드와 프론트의 배포용 이미지를 빌드하고 비밀값이 포함되지 않았는지 확인한 뒤 GitHub Container Registry(GHCR)에 올려 공개합니다. 완료하면 두 공개 이미지에 같은 전체 Git 커밋 SHA 태그가 붙고, 로그아웃 상태에서 둘 다 받을 수 있습니다.

| 이미지 | 빌드 컨텍스트 |
| --- | --- |
| `ghcr.io/moiys/yigo-heojang-backend` | `backend` |
| `ghcr.io/moiys/yigo-heojang-frontend` | `frontend` |

## 시작 전 준비

- `moiys`에 패키지를 올리고 공개 범위를 변경할 수 있는 GitHub 계정을 준비합니다.
- [classic PAT 발급 화면](https://github.com/settings/tokens/new?scopes=write:packages)에서 `write:packages`만 선택됐는지 확인하고 토큰을 발급합니다. 비밀번호 관리자에 보관하고, 설정 파일·커밋·빌드 인자·명령줄 인자·로그에 남기지 않습니다. [GitHub GHCR 인증 문서](https://docs.github.com/en/packages/working-with-a-github-packages-registry/working-with-the-container-registry#authenticating-with-a-personal-access-token-classic)
- PowerShell 7(`pwsh`), Docker의 Linux 엔진, Buildx, Git, JDK의 `jar`, GNU tar를 준비합니다. 검사할 로컬 DB·Redis·메일 비밀번호와 JWT 키도 준비합니다.
- 각 명령은 저장소 루트에서 실행합니다. 빌드와 검사는 같은 Git 커밋에서 진행합니다. 검사에 성공하면 출력된 `checked SHA`를 push와 익명 pull에 사용합니다.

## 1. 커밋에서 이미지 빌드

PR이 머지된 뒤 깨끗한 작업 트리에서 `develop`으로 이동해 최신 커밋을 받고 이미지를 빌드합니다.

```powershell
git switch develop && git pull --ff-only origin develop && pwsh -NoProfile -File ./scripts/ghcr/build.ps1
```

성공하면 `built SHA`와 해당 SHA로 태그된 `linux/amd64` 이미지 이름 두 개가 출력됩니다.

## 2. push 전 이미지 검사

빌드한 커밋에서 두 이미지의 플랫폼 아키텍처, 파일시스템, 백엔드 JAR, 빌드 이력, 프론트의 같은 출처 설정을 확인합니다. 숨김 프롬프트에 로컬 DB·Redis·메일 비밀번호와 JWT 키를 하나씩 입력하고 빈 줄로 마칩니다. 검사 값은 하나 이상 입력합니다.

```powershell
pwsh -NoProfile -File ./scripts/ghcr/check.ps1
```

두 이미지에서 `architecture=amd64`와 `filesystem matches=0`, `history matches=0`이 나옵니다. 백엔드에는 `JAR matches=0`, 프론트에는 `localhost:8080 matches=0`이 추가로 나옵니다. 마지막에 `checked SHA`가 출력되면 3단계로 진행합니다.

## 3. GHCR에 로그인하고 push

### 3.1 로그인

이미지를 올릴 대상 네임스페이스(MOIYS)에 권한이 있는 GitHub 사용자명과 사전 준비에서 발급한 PAT로 로그인합니다.

```powershell
. {
    $ghcrUser = Read-Host 'GitHub 사용자명'
    $ghcrToken = Read-Host 'GHCR classic PAT' -AsSecureString
    try {
        if ($ghcrToken.Length -eq 0) { throw 'PAT를 입력하고 로그인 블록을 다시 실행하세요.' }
        $credential = [pscredential]::new($ghcrUser, $ghcrToken)
        $credential.GetNetworkCredential().Password |
            docker login ghcr.io --username $ghcrUser --password-stdin
        if ($LASTEXITCODE -ne 0) { throw 'GHCR 로그인 실패' }
    } finally {
        $ghcrToken.Dispose()
        Remove-Variable credential, ghcrToken -ErrorAction SilentlyContinue
    }
}
```

`Login Succeeded`가 나오면 진행합니다. 인증 오류가 나면 계정 권한과 PAT의 `write:packages` 범위 및 만료 여부를 확인하고 이 블록에서 PAT를 다시 입력합니다.

### 3.2 push

2단계에서 출력된 `checked SHA`를 입력해 검사를 통과한 두 이미지를 GHCR에 올립니다.

```powershell
. {
    $sha = Read-Host '2단계에서 확인한 전체 커밋 SHA'
    if ($sha -cnotmatch '^(?:[0-9a-f]{40}|[0-9a-f]{64})$') {
        throw '2단계의 checked SHA에 표시된 전체 커밋 SHA를 입력하세요.'
    }
    $backendImage = "ghcr.io/moiys/yigo-heojang-backend:$sha"
    $frontendImage = "ghcr.io/moiys/yigo-heojang-frontend:$sha"
    docker push $backendImage
    if ($LASTEXITCODE -ne 0) { throw '백엔드 이미지 push 실패' }
    docker push $frontendImage
    if ($LASTEXITCODE -ne 0) { throw '프론트 이미지 push 실패' }
}
```

두 push가 모두 성공하면 각각의 출력에 `digest: sha256:…`이 표시됩니다. 실패하면 오류가 난 이미지의 태그와 패키지 쓰기 권한을 확인하고 해당 `docker push`를 다시 실행합니다. 인증이 만료됐다면 3.1에서 다시 로그인합니다.

## 4. 두 패키지 공개

처음 올린 패키지의 기본 공개 범위는 `Private`입니다. GitHub에서 `MOIYS`의 `Packages`를 열고 두 패키지 각각의 공개 범위를 변경합니다.

**공개로 전환한 패키지는 비공개로 되돌릴 수 없습니다. 두 이미지가 2단계 검사를 통과했는지 확인한 뒤 진행합니다.**

1. 패키지 페이지의 `Package settings`를 엽니다.
2. `Danger Zone`에서 `Change visibility`를 누르고 `Public`을 선택합니다.
3. 패키지 이름을 입력하고 변경을 확정합니다.

두 패키지 페이지에 `Public`이 표시되면 진행합니다. 메뉴가 보이지 않으면 패키지 관리 권한을 확인합니다. [GitHub 패키지 공개 범위 문서](https://docs.github.com/en/packages/learn-github-packages/configuring-a-packages-access-control-and-visibility)

## 5. 로그아웃하고 익명 pull 확인

GHCR에서 로그아웃한 뒤 2단계에서 출력된 `checked SHA`로 두 이미지를 받습니다.

```powershell
. {
    $sha = Read-Host '2단계에서 확인한 전체 커밋 SHA'
    if ($sha -cnotmatch '^(?:[0-9a-f]{40}|[0-9a-f]{64})$') {
        throw '2단계의 checked SHA에 표시된 전체 커밋 SHA를 입력하세요.'
    }
    $backendImage = "ghcr.io/moiys/yigo-heojang-backend:$sha"
    $frontendImage = "ghcr.io/moiys/yigo-heojang-frontend:$sha"
    docker logout ghcr.io
    if ($LASTEXITCODE -ne 0) { throw 'GHCR 로그아웃 실패' }
    docker pull --platform linux/amd64 $backendImage
    if ($LASTEXITCODE -ne 0) { throw '백엔드 익명 pull 실패' }
    docker pull --platform linux/amd64 $frontendImage
    if ($LASTEXITCODE -ne 0) { throw '프론트 익명 pull 실패' }
}
```

두 pull이 모두 성공하고 요청한 SHA 태그가 표시되면 이미지 공개가 완료됩니다. 실패하면 `docker logout` 성공 여부, 두 패키지의 공개 상태, 태그 이름을 확인한 뒤 이 블록을 다시 실행합니다.

## 참고

- 기본 경로에 GNU tar가 없다면 `pwsh -NoProfile -File ./scripts/ghcr/check.ps1 -GnuTarPath 'C:\도구\bin\tar.exe'`처럼 설치된 실행 파일의 절대 경로를 지정합니다.

- 토큰을 일반 발급 화면에서 만들면 `write:packages`를 선택할 때 `repo`가 함께 선택될 수 있습니다. 준비 단계의 전용 링크를 사용합니다.
- 두 이미지에는 빌드한 커밋의 전체 Git SHA를 붙입니다. squash 머지 전에 브랜치 이미지를 올렸다면 머지 후 생성된 커밋에서 두 이미지를 다시 빌드·검사하고 새 SHA 태그로 올립니다.
- `VITE_API_BASE_URL`의 기본값은 빈 문자열이며, 브라우저는 같은 출처의 `/api/...`를 호출합니다. 기본값을 명시하려면 프론트의 `docker buildx build` 명령을 직접 실행할 때 `--build-arg VITE_API_BASE_URL=`를 추가합니다. 별도 출처가 필요하면 `--build-arg VITE_API_BASE_URL=https://api.example.com`처럼 공개 주소를 사용합니다. Vite는 이 값을 정적 파일에 포함하므로 URL에 자격 증명을 넣지 않습니다. [Vite 환경변수 문서](https://vite.dev/guide/env-and-mode)
- 백엔드 설정은 [환경변수 예시](../backend/application-prod.properties.example)를 참고해 실행 시 주입합니다. JVM 옵션은 `JAVA_TOOL_OPTIONS`로 전달합니다. nginx 설정은 컨테이너의 `/etc/nginx/conf.d/default.conf`에 읽기 전용으로 마운트해 교체할 수 있습니다.
- `*.properties.example`은 금지 파일명에 포함되지 않습니다.
