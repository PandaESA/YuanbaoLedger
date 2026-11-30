[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string]$KeystorePath,

    [switch]$Personal,

    [string]$Alias = 'yuanbao-ledger-personal'
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$keystore = Get-Item -LiteralPath $KeystorePath
if ($keystore.PSIsContainer) {
    throw '请输入 PKCS12 密钥库文件的路径。'
}

$gradleArgs = @('clean', '--no-daemon', '--no-configuration-cache', '--no-build-cache', '--no-scan')
if ($Personal) {
    if ([string]::IsNullOrWhiteSpace($Alias)) { throw '请输入个人密钥的别名。' }
    $prefix = 'YUANBAO_PERSONAL'
    $gradleArgs += ':app:assembleRelease', '-PpersonalRelease=true'
} else {
    $sourceStatus = @(git -C $repoRoot --no-optional-locks status --porcelain --untracked-files=all)
    if ($LASTEXITCODE -ne 0 -or $sourceStatus.Count -ne 0) {
        throw '正式构建需要已提交、工作区干净的源码副本。'
    }
    $sourceCommit = git -C $repoRoot rev-parse --verify HEAD
    if ($LASTEXITCODE -ne 0 -or $sourceCommit -notmatch '^[0-9a-f]{40}$') {
        throw '无法确认本次正式构建使用的 Git 提交。'
    }
    $prefix = 'YUANBAO_RELEASE'
    $gradleArgs += ':app:prepareOfficialRelease', "-PofficialSourceCommit=$sourceCommit"
}

$storeVariable = "${prefix}_STORE"
$passwordVariable = "${prefix}_PASSWORD"
$aliasVariable = "${prefix}_ALIAS"
$previousEnvironment = @{}
foreach ($name in $storeVariable, $passwordVariable, $aliasVariable) {
    $previousEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}

$password = Read-Host '请输入密钥库密码' -AsSecureString
if ($password.Length -eq 0) {
    $password.Dispose()
    throw '密钥库密码不能为空。'
}

Push-Location -LiteralPath $repoRoot
try {
    $passwordBuffer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($password)
    try {
        [Environment]::SetEnvironmentVariable($storeVariable, $keystore.FullName, 'Process')
        [Environment]::SetEnvironmentVariable(
            $passwordVariable,
            [Runtime.InteropServices.Marshal]::PtrToStringBSTR($passwordBuffer),
            'Process'
        )
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($passwordBuffer)
        $password.Dispose()
    }
    if ($Personal) {
        [Environment]::SetEnvironmentVariable($aliasVariable, $Alias, 'Process')
    }
    & (Join-Path $repoRoot 'gradlew.bat') @gradleArgs
    if ($LASTEXITCODE -ne 0) {
        throw "构建或验签失败，Gradle 退出码为 $LASTEXITCODE。"
    }
} finally {
    foreach ($name in $previousEnvironment.Keys) {
        [Environment]::SetEnvironmentVariable($name, $previousEnvironment[$name], 'Process')
    }
    Pop-Location
}
