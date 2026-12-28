#Requires -Version 7.0

[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string]$Sha
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

if ($Sha -cnotmatch '\A[0-9a-f]{40}\z') {
    throw '2단계의 checked SHA에 표시된 40자리 소문자 16진수 커밋 SHA를 입력하세요.'
}
$docker = Get-Command docker -CommandType Application -TotalCount 1 -ErrorAction SilentlyContinue
if (-not $docker) {
    throw 'docker 명령을 찾을 수 없습니다. Docker를 설치하고 PATH를 확인하세요.'
}

$backendImage = "ghcr.io/moiys/yigo-heojang-backend:$Sha"
$frontendImage = "ghcr.io/moiys/yigo-heojang-frontend:$Sha"

& $docker logout ghcr.io
if ($LASTEXITCODE -ne 0) {
    throw 'GHCR 로그아웃 실패. 위 Docker 오류를 해결한 뒤 스크립트를 다시 실행하세요.'
}
& $docker pull --platform linux/amd64 $backendImage
if ($LASTEXITCODE -ne 0) {
    throw "백엔드 익명 pull 실패 ($backendImage). 패키지의 공개 상태와 게시된 SHA 태그를 확인하세요."
}
& $docker pull --platform linux/amd64 $frontendImage
if ($LASTEXITCODE -ne 0) {
    throw "프론트 익명 pull 실패 ($frontendImage). 패키지의 공개 상태와 게시된 SHA 태그를 확인하세요."
}

Write-Output "verified SHA=$Sha"
