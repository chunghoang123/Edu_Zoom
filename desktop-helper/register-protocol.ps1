$ErrorActionPreference = "Stop"

$helperDir = $PSScriptRoot
$scriptPath = Join-Path $helperDir "eduzoom_helper.py"
$pythonPath = (Get-Command python).Source

# Ưu tiên pythonw.exe để không bật cửa sổ đen console mỗi khi giáo viên bấm Share
$pythonwPath = Join-Path (Split-Path $pythonPath) "pythonw.exe"
$runner = if (Test-Path $pythonwPath) { $pythonwPath } else { $pythonPath }

$regRoot = "HKCU:\Software\Classes\eduzoom"
$cmdKey = "$regRoot\shell\open\command"

New-Item -Path $regRoot -Force | Out-Null
Set-ItemProperty -Path $regRoot -Name "(Default)" -Value "URL:EduZoom Helper Protocol"
Set-ItemProperty -Path $regRoot -Name "URL Protocol" -Value ""

New-Item -Path $cmdKey -Force | Out-Null
$command = "`"$runner`" `"$scriptPath`" --uri `"%1`""
Set-ItemProperty -Path $cmdKey -Name "(Default)" -Value $command

Write-Host "Đã đăng ký giao thức eduzoom:// thành công!" -ForegroundColor Green
Write-Host "Runner: $runner"
Write-Host "Script: $scriptPath"
Write-Host "Từ giờ khi giáo viên bấm Chia sẻ màn hình trên EduRoom, thanh ppInk sẽ tự bật." -ForegroundColor Cyan
