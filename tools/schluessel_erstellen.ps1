# Erstellt einmalig den Signierschlüssel für die App. Ein vorhandener Schlüssel wird nie überschrieben,
# weil Android Updates nur mit demselben Schlüssel annimmt.
param([string]$Keytool = "keytool")
$ErrorActionPreference = "Stop"
$ordner = Join-Path (Split-Path $PSScriptRoot) "signing"
$datei = Join-Path $ordner "limo.jks"
if (Test-Path $datei) { Write-Output "Schluessel ist schon vorhanden: $datei"; exit 0 }
New-Item -ItemType Directory -Force $ordner | Out-Null
$bytes = New-Object byte[] 24
$rng = [Security.Cryptography.RandomNumberGenerator]::Create(); $rng.GetBytes($bytes)
$env:LIMO_PW = ($bytes | ForEach-Object { $_.ToString("x2") }) -join ""
& $Keytool -genkeypair -keystore $datei -storetype PKCS12 -alias limo -keyalg RSA -keysize 4096 -validity 18250 -dname "CN=Limo der Kater" "-storepass:env" LIMO_PW "-keypass:env" LIMO_PW
if ($LASTEXITCODE -ne 0) { throw "keytool ist fehlgeschlagen" }
$inhalt = "storeFile=signing/limo.jks`nstorePassword=$env:LIMO_PW`nkeyAlias=limo`nkeyPassword=$env:LIMO_PW`n"
[IO.File]::WriteAllText((Join-Path $ordner "keystore.properties"), $inhalt)
Remove-Item Env:LIMO_PW
Write-Output "Fertig: $datei - bitte den Ordner 'signing' zusaetzlich sicher aufbewahren."
