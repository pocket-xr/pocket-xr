# Signs the programs in a PC helper folder with the Certum open source certificate, and checks the result.
#   .\pc-helper\sign-bundle.ps1 -Folder pc-helper\dist\PocketXR-PC-Setup [-Thumbprint ABC...]
# First log in to SimplySign Desktop with the code from the phone app: the certificate is only there while it is
# connected, 30 minutes at a time. The private key stays with Certum. This never sees a password or a code.
#
# Smart App Control blocks every unsigned program file, so ALVR's and FFmpeg's are signed too. Certum allows that (29
# December 2026) while their licences permit it, their authors and licences stay listed, and nothing suggests we wrote
# them: make-bundle.py's READ ME.txt says so. A file its own maker signed keeps that signature.
param(
    [Parameter(Mandatory)][string]$Folder,
    [string]$Thumbprint = "",
    [string]$TimestampServer = "http://time.certum.pl"
)
$ErrorActionPreference = "Stop"
$codeSigning = "1.3.6.1.5.5.7.3.3"

$certs = @(Get-ChildItem Cert:\CurrentUser\My | Where-Object {
    $_.HasPrivateKey -and $_.NotAfter -gt (Get-Date) -and $_.NotBefore -le (Get-Date) -and
    $_.EnhancedKeyUsageList.ObjectId -contains $codeSigning
})
if ($Thumbprint) {
    $certs = @($certs | Where-Object { $_.Thumbprint -eq ($Thumbprint -replace '\s', '') })
} else {
    $certs = @($certs | Where-Object { $_.Subject -like "*Open Source Developer*" })
}
if ($certs.Count -eq 0) { throw "No signing certificate found. Is SimplySign Desktop connected?" }
if ($certs.Count -gt 1) { throw "More than one signing certificate found. Pick one with -Thumbprint: $($certs.Thumbprint -join ', ')" }
$cert = $certs[0]
Write-Host "Signing as $($cert.Subject), valid until $($cert.NotAfter.ToString('yyyy-MM-dd'))"

$files = @(Get-ChildItem -LiteralPath $Folder -Recurse -File | Where-Object { $_.Extension -in ".exe", ".dll" })
if ($files.Count -eq 0) { throw "No programs found in $Folder" }
foreach ($item in $files) {
    $file = $item.FullName
    $before = Get-AuthenticodeSignature -LiteralPath $file
    if ($before.Status -eq "Valid") {
        Write-Host "Already signed by $($before.SignerCertificate.GetNameInfo('SimpleName', $false)): $($item.Name)"
        continue
    }
    # Anything else, such as a signature that no longer matches its file, means the file isn't what its maker released.
    if ($before.Status -ne "NotSigned") { throw "$($item.Name) has a bad signature: $($before.Status) $($before.StatusMessage)" }
    for ($try = 1; ; $try++) {
        $problem = ""
        try {
            Set-AuthenticodeSignature -LiteralPath $file -Certificate $cert -HashAlgorithm SHA256 -IncludeChain NotRoot `
                -TimestampServer $TimestampServer | Out-Null
        } catch { $problem = $_.Exception.Message }
        # Read it back from the file. Without a time stamp the signature would stop working when the certificate ends.
        $signature = Get-AuthenticodeSignature -LiteralPath $file
        if ($signature.Status -eq "Valid" -and $signature.SignerCertificate.Thumbprint -eq $cert.Thumbprint -and
            $signature.TimeStamperCertificate) { break }
        if ($try -ge 3) { throw "$($item.Name) is not signed properly: $($signature.Status) $($signature.StatusMessage) $problem" }
        Start-Sleep -Seconds 5
    }
    Write-Host "Signed and time stamped: $($item.Name)"
}
