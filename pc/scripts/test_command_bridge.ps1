# Checks the dock from the PC. Example:
#   .\test_command_bridge.ps1 -Ip 192.168.1.42 -Token <token from the app> -Action play_pause
param (
    [string]$Ip = "127.0.0.1",
    [Parameter(Mandatory = $true)][string]$Token,
    [string]$Action = "status"
)
$base = "http://${Ip}:8420"
$headers = @{ "X-Auth-Token" = $Token }
if ($Action -eq "status") {
    Invoke-RestMethod "$base/status" -Headers $headers -TimeoutSec 5
} else {
    $body = @{ action = $Action; params = @{} } | ConvertTo-Json
    Invoke-RestMethod "$base/command" -Method Post -Headers $headers -Body $body -ContentType "application/json" -TimeoutSec 10
}
