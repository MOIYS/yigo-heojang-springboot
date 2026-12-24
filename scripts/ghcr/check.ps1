#Requires -Version 7.0

[CmdletBinding()]
param(
    [string]$GnuTarPath = 'C:\Program Files\Git\usr\bin\tar.exe'
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

if (-not (Get-Command git -CommandType Application -ErrorAction SilentlyContinue)) {
    throw 'git 명령을 찾을 수 없습니다. Git을 설치하고 PATH를 확인하세요.'
}
if (-not (Get-Command docker -CommandType Application -ErrorAction SilentlyContinue)) {
    throw 'docker 명령을 찾을 수 없습니다. Docker를 설치하고 PATH를 확인하세요.'
}

$sha = git rev-parse HEAD
if ($LASTEXITCODE -ne 0) {
    throw 'HEAD의 커밋 SHA를 확인할 수 없습니다. 저장소 루트에서 빌드에 사용한 커밋을 체크아웃한 뒤 다시 실행하세요.'
}
$backendImage = "ghcr.io/moiys/yigo-heojang-backend:$sha"
$frontendImage = "ghcr.io/moiys/yigo-heojang-frontend:$sha"
$images = @($backendImage, $frontendImage)

if (-not (Test-Path -LiteralPath $GnuTarPath -PathType Leaf)) {
    throw "GNU tar를 찾을 수 없습니다 ($GnuTarPath). Git for Windows를 설치하거나 -GnuTarPath에 GNU tar 실행 파일의 절대 경로를 지정하세요."
}
$tarVersion = @(& $GnuTarPath --version)
if ($LASTEXITCODE -ne 0 -or $tarVersion[0] -notlike '*GNU tar*') {
    throw "GNU tar 버전을 확인하지 못했습니다 ($GnuTarPath). -GnuTarPath에 GNU tar 실행 파일의 절대 경로를 지정하세요."
}
if (-not (Get-Command jar -CommandType Application -ErrorAction SilentlyContinue)) {
    throw 'jar 명령을 찾을 수 없습니다. JDK의 bin 디렉터리를 PATH에 추가한 뒤 다시 실행하세요.'
}

$secretFile = '(^|/)(db\.properties|redis\.properties|jwt\.properties|\.env[^/]*)$'
$inspection = Join-Path ([System.IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString())
New-Item -ItemType Directory -Path $inspection | Out-Null
$archive = Join-Path $inspection 'rootfs.tar'
$jarFile = Join-Path $inspection 'app.jar'

try {
    foreach ($image in $images) {
        $arch = docker image inspect --format '{{.Architecture}}' $image
        if ($LASTEXITCODE -ne 0) {
            throw "이미지 조회 실패 ($image). Docker Linux 엔진이 실행 중인지, 현재 HEAD의 이미지 두 개를 빌드했는지 확인하세요."
        }
        Write-Output "$image architecture=$arch"
        if ($arch -ne 'amd64') {
            throw "이미지 아키텍처가 amd64가 아닙니다 ($image). build.ps1로 다시 빌드하고 검사하세요."
        }

        $container = docker create $image
        if ($LASTEXITCODE -ne 0) {
            throw "검사용 컨테이너 생성 실패 ($image). Docker 오류와 로컬 이미지 상태를 확인한 뒤 다시 실행하세요."
        }
        try {
            docker export --output $archive $container
            if ($LASTEXITCODE -ne 0) {
                throw "이미지 파일시스템 내보내기 실패 ($image). Docker 상태와 임시 디렉터리의 디스크 공간 및 쓰기 권한을 확인하세요."
            }
            $files = @(& $GnuTarPath --force-local -tf $archive)
            if ($LASTEXITCODE -ne 0) {
                throw "이미지 파일 목록 조회 실패 ($image). -GnuTarPath의 GNU tar와 Docker 내보내기 오류를 확인하세요."
            }
            $matches = @($files -cmatch $secretFile).Count
            Write-Output "$image filesystem matches=$matches"
            if ($matches -ne 0) {
                throw "이미지에서 금지 파일을 찾았습니다 ($image). 빌드 입력과 .dockerignore를 확인하고 이미지를 다시 빌드하세요."
            }

            if ($image -eq $backendImage) {
                docker cp "${container}:/app/app.jar" $jarFile
                if ($LASTEXITCODE -ne 0) {
                    throw "백엔드 이미지의 JAR 복사 실패 ($image). 이미지의 /app/app.jar 경로와 임시 디렉터리의 쓰기 권한을 확인하세요."
                }
                $entries = @(jar tf $jarFile)
                if ($LASTEXITCODE -ne 0) {
                    throw "JAR 목록 조회 실패 ($image). JDK의 jar 명령과 이미지의 JAR 파일을 확인하세요."
                }
                $matches = @($entries -cmatch $secretFile).Count
                Write-Output "$image JAR matches=$matches"
                if ($matches -ne 0) {
                    throw "JAR에서 금지 파일을 찾았습니다 ($image). 백엔드 빌드 입력을 확인하고 이미지를 다시 빌드하세요."
                }
            }
        } finally {
            docker rm $container | Out-Null
            if ($LASTEXITCODE -ne 0) {
                Write-Warning "검사용 컨테이너 정리 실패. Docker 상태를 확인하고 docker rm $container 명령으로 제거하세요."
            }
        }
    }
} finally {
    if (Test-Path -LiteralPath $archive) { Remove-Item -LiteralPath $archive }
    if (Test-Path -LiteralPath $jarFile) { Remove-Item -LiteralPath $jarFile }
    Remove-Item -LiteralPath $inspection
}

$secrets = [System.Collections.Generic.List[System.Security.SecureString]]::new()
try {
    while ($true) {
        $value = Read-Host 'DB·Redis·메일 비밀번호 또는 JWT 키 (완료하려면 빈 줄)' -AsSecureString
        if ($value.Length -eq 0) {
            $value.Dispose()
            break
        }
        $secrets.Add($value)
    }
    if ($secrets.Count -eq 0) {
        throw '빌드 이력에 대조할 값이 없습니다. 로컬 DB·Redis·메일 비밀번호 또는 JWT 키를 하나 이상 입력한 뒤 다시 실행하세요.'
    }
    foreach ($image in $images) {
        $history = @(docker history --no-trunc $image 2>$null)
        if ($LASTEXITCODE -ne 0) {
            throw "이미지 이력 조회 실패 ($image). Docker Linux 엔진과 로컬 이미지 태그를 확인한 뒤 다시 실행하세요."
        }
        $historyText = $history -join [Environment]::NewLine
        $matches = 0
        foreach ($secret in $secrets) {
            $credential = [pscredential]::new('inspection', $secret)
            if ($historyText.Contains($credential.GetNetworkCredential().Password)) {
                $matches++
            }
        }
        Write-Output "$image history matches=$matches"
        if ($matches -ne 0) {
            throw "이미지 이력에서 검사 값이 일치했습니다 ($image). 이미지를 push하지 말고 빌드 입력을 확인하세요. 짧은 값은 이미지 해시 일부와 우연히 일치할 수 있습니다."
        }
    }
} finally {
    foreach ($secret in $secrets) { $secret.Dispose() }
    Remove-Variable history, historyText, secrets, secret, credential, value -ErrorAction SilentlyContinue
}

docker run --rm --entrypoint sh $frontendImage -c 'grep -rFq "localhost:8080" /usr/share/nginx/html'
$grepExit = $LASTEXITCODE
if ($grepExit -eq 0) {
    throw "프론트 정적 파일에서 localhost:8080을 찾았습니다 ($frontendImage). VITE_API_BASE_URL을 빈 값으로 빌드하고 다시 검사하세요."
}
if ($grepExit -ne 1) {
    throw "프론트 정적 파일 검색 실패 ($frontendImage, 종료 코드 $grepExit). Docker 오류와 이미지의 정적 파일 경로를 확인하세요."
}
Write-Output "$frontendImage localhost:8080 matches=0"
Write-Output "checked SHA=$sha"
