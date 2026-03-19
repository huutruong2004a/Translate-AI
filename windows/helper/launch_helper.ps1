Param(
  [string]$ExePath = "$PSScriptRoot\helper.exe"
)
if (Test-Path $ExePath) {
  Start-Process -FilePath $ExePath
} else {
  Write-Host "helper.exe not found at $ExePath"
}
