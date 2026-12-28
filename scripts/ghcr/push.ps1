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

foreach ($image in @($backendImage, $frontendImage)) {
    & $docker image inspect $image | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "로컬 이미지 조회 실패 ($image). Docker Linux 엔진과 해당 SHA로 빌드·검사한 로컬 이미지를 확인하세요."
    }
}

& $docker push $backendImage
if ($LASTEXITCODE -ne 0) {
    throw "백엔드 이미지 push 실패 ($backendImage). 위 Docker 오류와 GHCR 패키지 쓰기 권한을 확인하세요."
}
& $docker push $frontendImage
if ($LASTEXITCODE -ne 0) {
    throw "프론트 이미지 push 실패 ($frontendImage). 백엔드 이미지는 게시됐습니다. 위 Docker 오류를 해결한 뒤 스크립트를 다시 실행하세요."
}

Write-Output "pushed SHA=$Sha"
