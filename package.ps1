param([string]$Gradle = "$PSScriptRoot\gradlew.bat")
$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
$oldStore = $env:QC_KEYSTORE
$oldPassword = $env:QC_PASSWORD
try {
    if (-not $env:JAVA_HOME -or -not $env:ANDROID_HOME) {
        throw 'Set JAVA_HOME (JDK 17) and ANDROID_HOME (Android SDK) first.'
    }
    $folder = Join-Path $env:USERPROFILE '.android\qingcun'
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
    $env:QC_KEYSTORE = Join-Path $folder 'personal.p12'
    $secret = Join-Path $folder 'password.dpapi'
    if (-not (Test-Path -LiteralPath $secret)) {
        if (Test-Path -LiteralPath $env:QC_KEYSTORE) { throw 'Restore the signing password first.' }
        $random = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($random) } finally { $rng.Dispose() }
        $password = ConvertTo-SecureString ([Convert]::ToBase64String($random)) -AsPlainText -Force
        ConvertFrom-SecureString $password | Set-Content -LiteralPath $secret -Encoding ascii
    }
    $secure = ConvertTo-SecureString (Get-Content -LiteralPath $secret -Raw).Trim()
    $env:QC_PASSWORD = [System.Net.NetworkCredential]::new('', $secure).Password
    if (-not (Test-Path -LiteralPath $env:QC_KEYSTORE)) {
        & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -keystore $env:QC_KEYSTORE -alias qingcun -storetype PKCS12 -keyalg RSA -keysize 3072 -validity 10000 -storepass:env QC_PASSWORD -dname 'CN=QingCun Personal'
        if ($LASTEXITCODE) { throw 'Cannot create signing key.' }
    }
    & $Gradle --console=plain testDebugUnitTest assembleRelease
    if ($LASTEXITCODE) { throw 'Gradle failed.' }
    $source = 'app\build\outputs\apk\release\app-release.apk'
    & "$env:ANDROID_HOME\build-tools\35.0.0\apksigner.bat" verify --verbose $source
    if ($LASTEXITCODE) { throw 'Signature verification failed.' }
    New-Item -ItemType Directory -Force -Path out | Out-Null
    $version = (Get-Content 'app\build\outputs\apk\release\output-metadata.json' -Raw | ConvertFrom-Json).elements[0].versionName
    $apk = "out\QingCun-$version.apk"
    Copy-Item -LiteralPath $source -Destination $apk
    Get-FileHash -Algorithm SHA256 -LiteralPath $apk | Format-List
} finally {
    $env:QC_KEYSTORE = $oldStore
    $env:QC_PASSWORD = $oldPassword
    Pop-Location
}
