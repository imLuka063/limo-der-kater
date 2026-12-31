# Hinterlegt den Signierschlüssel verschlüsselt als GitHub-Secrets. Aufruf im Projektordner:
#   powershell -ExecutionPolicy Bypass -File tools\github_geheimnisse.ps1 -Repo benutzer/projekt
param([Parameter(Mandatory = $true)][string]$Repo)
$ErrorActionPreference = "Stop"
$ordner = Join-Path (Split-Path $PSScriptRoot) "signing"
$werte = @{}
Get-Content (Join-Path $ordner "keystore.properties") | Where-Object { $_ -match "=" } | ForEach-Object { $k, $v = $_ -split "=", 2; $werte[$k] = $v }
$geheim = [ordered]@{
    LIMO_KEYSTORE_BASE64   = [Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $ordner "limo.jks")))
    LIMO_KEYSTORE_PASSWORD = $werte["storePassword"]
    LIMO_KEY_ALIAS         = $werte["keyAlias"]
    LIMO_KEY_PASSWORD      = $werte["keyPassword"]
}
# Über eine env-Datei statt als Argument, damit nichts in der Prozessliste steht.
$datei = [IO.Path]::GetTempFileName()
try {
    [IO.File]::WriteAllLines($datei, [string[]]($geheim.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }))
    gh secret set --repo $Repo --env-file $datei
    if ($LASTEXITCODE -ne 0) { throw "gh secret set ist fehlgeschlagen" }
} finally { Remove-Item $datei -Force }
