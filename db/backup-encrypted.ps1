#requires -Version 5.1
<#
.SYNOPSIS
  Шифрованный бэкап PostgreSQL: pg_dump + AES-256-CBC + HMAC-SHA256.

.DESCRIPTION
  Формат файла .hdbackup:
    "HDBAK1" | IV (16 байт) | HMAC-SHA256 (32 байта) | AES-256-CBC ciphertext
  HMAC считается по IV||ciphertext (encrypt-then-MAC), ключ выводится
  из BACKUP_KEY отдельным контекстом.

  Ключ задаётся переменной окружения BACKUP_KEY (base64, 32 байта).
  Для локальной разработки сгенерировать можно так:
    $b = New-Object byte[] 32
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
    [Convert]::ToBase64String($b)

.PARAMETER Decrypt
  Режим расшифровки: путь к .hdbackup. Иначе выполняется бэкап.

.PARAMETER OutFile
  Куда записать расшифрованный SQL (режим -Decrypt).

.EXAMPLE
  $env:BACKUP_KEY = "<base64>"
  .\backup-encrypted.ps1 -Output ..\backups

.EXAMPLE
  $env:BACKUP_KEY = "<base64>"
  .\backup-encrypted.ps1 -Decrypt ..\backups\healthdiary_20261024_120000.hdbackup -OutFile restore.sql
#>
param(
    [string]$Output = "backups",
    [string]$Database = "DB",
    [string]$HostName = "localhost",
    [string]$UserName = "postgres",
    [int]$KeepDays = 30,
    [string]$Decrypt = "",
    [string]$OutFile = ""
)

$ErrorActionPreference = "Stop"

function Get-BackupKey {
    $raw = $env:BACKUP_KEY
    if ([string]::IsNullOrWhiteSpace($raw)) {
        throw "Задайте BACKUP_KEY (base64, 32 байта)."
    }
    $key = [Convert]::FromBase64String($raw.Trim())
    if ($key.Length -ne 32) {
        throw "BACKUP_KEY должен быть 32 байта в base64."
    }
    return $key
}

function New-DerivedKey([byte[]]$material, [string]$context) {
    $contextBytes = [System.Text.Encoding]::UTF8.GetBytes($context)
    $input = New-Object byte[] ($material.Length + $contextBytes.Length)
    [Array]::Copy($material, 0, $input, 0, $material.Length)
    [Array]::Copy($contextBytes, 0, $input, $material.Length, $contextBytes.Length)

    $sha = [System.Security.Cryptography.SHA256]::Create()
    try {
        return $sha.ComputeHash($input)
    } finally {
        $sha.Dispose()
    }
}

$keyMaterial = Get-BackupKey
$encKey = New-DerivedKey $keyMaterial "enc"
$macKey = New-DerivedKey $keyMaterial "mac"

# ── Режим расшифровки ────────────────────────────────────────────────
if ($Decrypt -ne "") {
    if (-not (Test-Path $Decrypt)) { throw "Файл не найден: $Decrypt" }
    if ([string]::IsNullOrWhiteSpace($OutFile)) { $OutFile = "$Decrypt.sql" }

    $data = [System.IO.File]::ReadAllBytes($Decrypt)
    if ($data.Length -lt 6 + 16 + 32) { throw "Файл повреждён (слишком короткий)" }
    if ([System.Text.Encoding]::ASCII.GetString($data, 0, 6) -ne "HDBAK1") {
        throw "Неизвестный формат бэкапа"
    }

    $iv = New-Object byte[] 16
    $tag = New-Object byte[] 32
    [Array]::Copy($data, 6, $iv, 0, 16)
    [Array]::Copy($data, 6 + 16, $tag, 0, 32)

    $cipherLength = $data.Length - (6 + 16 + 32)
    $cipher = New-Object byte[] $cipherLength
    [Array]::Copy($data, 6 + 16 + 32, $cipher, 0, $cipherLength)

    $toMac = New-Object byte[] (16 + $cipherLength)
    [Array]::Copy($iv, 0, $toMac, 0, 16)
    [Array]::Copy($cipher, 0, $toMac, 16, $cipherLength)

    $hmac = New-Object System.Security.Cryptography.HMACSHA256
    $hmac.Key = $macKey
    $expected = $hmac.ComputeHash($toMac)
    $hmac.Dispose()

    $diff = 0
    for ($i = 0; $i -lt 32; $i++) { $diff = $diff -bor ($expected[$i] -bxor $tag[$i]) }
    if ($diff -ne 0) { throw "HMAC не совпал: файл повреждён или неверный ключ" }

    $aes = New-Object System.Security.Cryptography.AesCryptoServiceProvider
    $aes.KeySize = 256
    $aes.Key = $encKey
    $aes.Mode = [System.Security.Cryptography.CipherMode]::CBC
    $aes.Padding = [System.Security.Cryptography.PaddingMode]::PKCS7
    $aes.IV = $iv
    $decryptor = $aes.CreateDecryptor()
    $plain = $decryptor.TransformFinalBlock($cipher, 0, $cipher.Length)
    $decryptor.Dispose()
    $aes.Dispose()

    [System.IO.File]::WriteAllBytes($OutFile, $plain)
    Write-Host "Расшифровано: $OutFile"
    return
}

# ── Режим бэкапа ─────────────────────────────────────────────────────
$pgDump = "C:\Program Files\PostgreSQL\18\bin\pg_dump.exe"
if (-not (Test-Path $pgDump)) {
    $cmd = Get-Command pg_dump -ErrorAction SilentlyContinue
    if (-not $cmd) { throw "pg_dump не найден" }
    $pgDump = $cmd.Source
}

$dir = New-Item -ItemType Directory -Force -Path $Output
$stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$plainFile = Join-Path $dir ".dump_$stamp.sql"
$target = Join-Path $dir "healthdiary_$stamp.hdbackup"

Write-Host "pg_dump $Database -> $plainFile"
& $pgDump -h $HostName -U $UserName -d $Database --no-owner --no-privileges -f $plainFile
if ($LASTEXITCODE -ne 0) { throw "pg_dump завершился с кодом $LASTEXITCODE" }

$plainBytes = [System.IO.File]::ReadAllBytes($plainFile)

$aes = New-Object System.Security.Cryptography.AesCryptoServiceProvider
$aes.KeySize = 256
$aes.Key = $encKey
$aes.Mode = [System.Security.Cryptography.CipherMode]::CBC
$aes.Padding = [System.Security.Cryptography.PaddingMode]::PKCS7
$aes.GenerateIV()
$iv = $aes.IV
$encryptor = $aes.CreateEncryptor()
$cipher = $encryptor.TransformFinalBlock($plainBytes, 0, $plainBytes.Length)
$encryptor.Dispose()
$aes.Dispose()

$toMac = New-Object byte[] ($iv.Length + $cipher.Length)
[Array]::Copy($iv, 0, $toMac, 0, $iv.Length)
[Array]::Copy($cipher, 0, $toMac, $iv.Length, $cipher.Length)

$hmac = New-Object System.Security.Cryptography.HMACSHA256
$hmac.Key = $macKey
$tag = $hmac.ComputeHash($toMac)
$hmac.Dispose()

$magic = [System.Text.Encoding]::ASCII.GetBytes("HDBAK1")
$out = New-Object byte[] ($magic.Length + $iv.Length + $tag.Length + $cipher.Length)
[Array]::Copy($magic, 0, $out, 0, $magic.Length)
[Array]::Copy($iv, 0, $out, $magic.Length, $iv.Length)
[Array]::Copy($tag, 0, $out, $magic.Length + $iv.Length, $tag.Length)
[Array]::Copy($cipher, 0, $out, $magic.Length + $iv.Length + $tag.Length, $cipher.Length)

[System.IO.File]::WriteAllBytes($target, $out)
Remove-Item $plainFile -Force

if ($KeepDays -gt 0) {
    $cutoff = (Get-Date).AddDays(-$KeepDays)
    Get-ChildItem $dir -Filter "*.hdbackup" |
        Where-Object { $_.LastWriteTime -lt $cutoff } |
        Remove-Item -Force
}

Write-Host "Готово: $target"
