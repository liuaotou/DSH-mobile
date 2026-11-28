# T-36: generate a self-signed TLS certificate with SAN for the address the phone uses.
# Usage:
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\gen-dev-cert.ps1 -DnsName 10.230.58.72
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\gen-dev-cert.ps1 -DnsName 10.230.58.72,dsh.local
# Outputs (into -OutDir):
#   dshm-local.pem      certificate  -> dsh web --tls-cert
#   dshm-local-key.pem  private key  -> dsh web --tls-key
#   dshm-local.pfx      install this on the phone as a CA (password printed below)
# Notes:
#   * openssl (Git for Windows) is used when available: it writes PEM directly.
#   * Without openssl we fall back to New-SelfSignedCertificate + Export-PfxCertificate,
#     which CANNOT write a PEM private key by itself; the script prints the two commands
#     that finish the job (openssl pkcs12, or certutil). It never writes a fake PEM.
param(
    [string]$CommonName = "dshm-local",
    [string[]]$DnsName = @(),
    [string]$OutDir = "artifacts\certs",
    [string]$PfxPassword = "dshm-dev",
    [int]$Days = 825
)

$ErrorActionPreference = "Stop"
if (-not $DnsName -or $DnsName.Count -eq 0) {
    throw "Pass -DnsName with the IP/host the phone will use, e.g. -DnsName 10.230.58.72"
}

New-Item -ItemType Directory -Force $OutDir | Out-Null
$certPem = Join-Path $OutDir "dshm-local.pem"
$keyPem  = Join-Path $OutDir "dshm-local-key.pem"
$pfx     = Join-Path $OutDir "dshm-local.pfx"

$sanParts = @()
foreach ($n in $DnsName) {
    if ([string]::IsNullOrWhiteSpace($n)) { continue }
    if ($n -match '^\d{1,3}(\.\d{1,3}){3}$') { $sanParts += "IP:$n" } else { $sanParts += "DNS:$n" }
}
$san = $sanParts -join ","
$openssl = Get-Command openssl -ErrorAction SilentlyContinue

if ($openssl) {
    Write-Host "Using openssl: $($openssl.Source)" -ForegroundColor Cyan
    & openssl req -x509 -newkey rsa:2048 -nodes -sha256 -days $Days `
        -keyout $keyPem -out $certPem `
        -subj "/CN=$CommonName" -addext "subjectAltName=$san"
    if ($LASTEXITCODE -ne 0) { throw "openssl req failed" }
    & openssl pkcs12 -export -out $pfx -inkey $keyPem -in $certPem -passout "pass:$PfxPassword" -name $CommonName
    if ($LASTEXITCODE -ne 0) { throw "openssl pkcs12 failed" }
    Write-Host "OK" -ForegroundColor Green
} else {
    Write-Host "openssl not found; falling back to New-SelfSignedCertificate" -ForegroundColor Yellow
    $names = @($DnsName) + @($CommonName)
    $cert = New-SelfSignedCertificate -Subject "CN=$CommonName" -DnsName $names `
        -CertStoreLocation "Cert:\CurrentUser\My" -HashAlgorithm SHA256 `
        -KeyAlgorithm RSA -KeyLength 2048 -KeyExportPolicy Exportable `
        -NotAfter (Get-Date).AddDays($Days)
    Export-PfxCertificate -Cert $cert -FilePath $pfx -Password (ConvertTo-SecureString -String $PfxPassword -AsPlainText -Force) | Out-Null
    # Public cert as PEM can be produced with .NET; the private key cannot (no PKCS#8 writer in .NET Framework).
    $certBytes = $cert.Export([System.Security.Cryptography.X509Certificates.X509ContentType]::Cert)
    $b64 = [Convert]::ToBase64String($certBytes, [System.Base64FormattingOptions]::InsertLineBreaks)
    $pem = "-----BEGIN CERTIFICATE-----`r`n$b64`r`n-----END CERTIFICATE-----`r`n"
    [System.IO.File]::WriteAllText((Join-Path (Resolve-Path $OutDir) "dshm-local.pem"), $pem, (New-Object System.Text.ASCIIEncoding))
    Write-Host "Wrote $certPem (cert only) and $pfx" -ForegroundColor Yellow
    Write-Host "The PRIVATE KEY was not written as PEM (no openssl). Finish with one of:" -ForegroundColor Yellow
    Write-Host "  openssl pkcs12 -in `"$pfx`" -nocerts -nodes -out `"$keyPem`" -passin pass:$PfxPassword"
    Write-Host "  (then: openssl rsa -in `"$keyPem`" -out `"$keyPem`" )"
    Write-Host "Install the .pfx on the phone as a CA certificate, or install openssl and re-run." -ForegroundColor Yellow
    $san
}

Write-Host ""
Write-Host "cert : $((Resolve-Path $certPem).Path)"
Write-Host "key  : $keyPem"
Write-Host "pfx  : $((Resolve-Path $pfx).Path)   password: $PfxPassword"
Write-Host "SAN  : $san"
Write-Host "next : node ...\bin.js web --host <ip> --port 3443 --tls-cert <cert> --tls-key <key>"
Write-Host "WARN : keep the .key and .pfx out of git; certificates under artifacts\certs are fine to regenerate." -ForegroundColor Yellow
