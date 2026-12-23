#Requires -Version 7.0

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

if (-not (Get-Command git -CommandType Application -ErrorAction SilentlyContinue)) {
    throw 'git 명령을 찾을 수 없습니다. Git을 설치하고 PATH를 확인하세요.'
}
if (-not (Get-Command docker -CommandType Application -ErrorAction SilentlyContinue)) {
    throw 'docker 명령을 찾을 수 없습니다. Docker와 Buildx를 설치하고 PATH를 확인하세요.'
}

$changes = @(git status --porcelain)
if ($LASTEXITCODE -ne 0) {
    throw 'Git 작업 트리를 조회할 수 없습니다. 저장소 루트에서 다시 실행하세요.'
}
if ($changes.Count -ne 0) {
    throw '작업 트리에 변경 사항이 있습니다. git status로 확인하고 이미지로 만들 커밋의 깨끗한 작업 트리에서 다시 실행하세요.'
}

$sha = git rev-parse HEAD
if ($LASTEXITCODE -ne 0) {
    throw 'HEAD의 커밋 SHA를 확인할 수 없습니다. 이미지로 만들 커밋을 체크아웃한 뒤 다시 실행하세요.'
}
$backendImage = "ghcr.io/moiys/yigo-heojang-backend:$sha"
$frontendImage = "ghcr.io/moiys/yigo-heojang-frontend:$sha"

docker buildx build --platform linux/amd64 --load -t $backendImage backend
if ($LASTEXITCODE -ne 0) {
    throw "백엔드 이미지 빌드 실패 ($backendImage). Docker Linux 엔진과 위 빌드 로그의 오류를 확인한 뒤 다시 실행하세요."
}

docker buildx build --platform linux/amd64 --load -t $frontendImage frontend
if ($LASTEXITCODE -ne 0) {
    throw "프론트 이미지 빌드 실패 ($frontendImage). Docker Linux 엔진과 위 빌드 로그의 오류를 확인한 뒤 다시 실행하세요."
}

Write-Output "built SHA=$sha"
Write-Output $backendImage
Write-Output $frontendImage
