# Master Companion: tells the dock which song Spotify plays on this PC, so the dock hardly has to ask
# Spotify's servers. Reads Windows' own media controls, only for Spotify, and only talks to your phone.
#
#   powershell -ExecutionPolicy Bypass -File now_playing.ps1
#
# The first time it asks for the address and token from Settings > Macro pad in the app.
#
#   -Install   also start it with Windows, without a window
#   -Remove    stop doing that, and forget the address and token
#   -Setup     ask for the address and token again
#   -Once      send the song once and say what the phone answered
param (
    [switch]$Setup,
    [string]$Ip,
    [string]$Token,
    [int]$Port = 0,
    [switch]$Install,
    [switch]$Remove,
    [switch]$Once,
    [switch]$Hidden      # Used by the shortcut: there is nobody to ask.
)
Set-StrictMode -Version 2
$ErrorActionPreference = 'Stop'

$LookEvery = 1       # Seconds between looks at the player. This stays on the PC and costs next to nothing.
$RepeatEvery = 15    # Seconds after which the phone hears the same again. It takes 40 of silence as "PC is off".
$UnseenEvery = 60    # The same while the app isn't on the phone's screen. Nobody misses anything then.
$GiveUpWait = 30     # Longest pause between attempts while the phone can't be reached.
$LargestCover = 45000 # Bytes. The phone refuses messages over 64 KB, and Base64 adds a third.

$ConfigFile = Join-Path $env:APPDATA 'MasterCompanion\now_playing.json'

# ---- Settings ------------------------------------------------------------------------------------

function Read-Config {
    if (-not (Test-Path -LiteralPath $ConfigFile)) { return $null }
    try {
        $c = Get-Content -LiteralPath $ConfigFile -Raw -Encoding UTF8 | ConvertFrom-Json
        # Only this Windows user can read the token.
        $secure = ConvertTo-SecureString $c.token
        $plain = (New-Object System.Management.Automation.PSCredential 'x', $secure).GetNetworkCredential().Password
        return @{ Ip = [string]$c.ip; Port = [int]$c.port; Token = $plain }
    } catch { return $null }
}

function Save-Config($Config) {
    New-Item -ItemType Directory -Force -Path (Split-Path $ConfigFile) | Out-Null
    $token = ConvertTo-SecureString $Config.Token -AsPlainText -Force | ConvertFrom-SecureString
    @{ ip = $Config.Ip; port = $Config.Port; token = $token } | ConvertTo-Json | Set-Content -LiteralPath $ConfigFile -Encoding UTF8
}

function Get-ShortcutFile { Join-Path ([Environment]::GetFolderPath('Startup')) 'Master Companion now playing.lnk' }

function Install-Startup {
    $link = (New-Object -ComObject WScript.Shell).CreateShortcut((Get-ShortcutFile))
    $link.TargetPath = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
    $link.Arguments = "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$PSCommandPath`" -Hidden"
    $link.WindowStyle = 7
    $link.Save()
}

# ---- What Spotify plays --------------------------------------------------------------------------

function Initialize-Media {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    Add-Type -AssemblyName System.Drawing
    $script:AsTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
        $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
    } | Select-Object -First 1
    $ns = 'Windows.Media.Control.GlobalSystemMediaTransportControlsSession'
    $script:ManagerType = [Type]::GetType("${ns}Manager, Windows.Media.Control, ContentType=WindowsRuntime", $true)
    $script:PropertiesType = [Type]::GetType("${ns}MediaProperties, Windows.Media.Control, ContentType=WindowsRuntime", $true)
    $script:StreamType = [Type]::GetType('Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType=WindowsRuntime', $true)
    $inputType = [Type]::GetType('Windows.Storage.Streams.IInputStream, Windows.Storage.Streams, ContentType=WindowsRuntime', $true)
    $script:AsStream = [System.IO.WindowsRuntimeStreamExtensions].GetMethod('AsStreamForRead', [Type[]]@($inputType))
    Connect-Media
}

function Connect-Media { $script:Manager = Wait-For ($ManagerType::RequestAsync()) $ManagerType }

# PowerShell has no "await" for Windows' own calls.
function Wait-For($Operation, [Type]$Type) {
    $task = $AsTask.MakeGenericMethod($Type).Invoke($null, @($Operation))
    if (-not $task.Wait(3000)) { throw 'Windows did not answer in time.' }
    $task.Result
}

# Browsers and other players are none of the phone's business.
function Test-Spotify([string]$App) { $App -match '^Spotify(\.exe$|AB\.SpotifyMusic_)' }

function Get-SpotifySession {
    foreach ($s in $Manager.GetSessions()) { if (Test-Spotify $s.SourceAppUserModelId) { return $s } }
    return $null
}

# Windows notes the position now and then, together with the time it was true.
function Get-Position([double]$PositionMs, [double]$EndMs, [bool]$Playing, [DateTimeOffset]$Updated, [DateTimeOffset]$Now) {
    $age = ($Now - $Updated).TotalMilliseconds
    if ($Playing -and $age -gt 0 -and $age -lt 86400000) { $PositionMs += $age }
    if ($EndMs -gt 0) { $PositionMs = [Math]::Min($PositionMs, $EndMs) }
    [long][Math]::Max($PositionMs, 0)
}

# Returns the message for the phone, or one that says Spotify is closed.
function Get-Song {
    $session = Get-SpotifySession
    if ($null -eq $session) { return @{ closed = $true } }
    $p = Wait-For ($session.TryGetMediaPropertiesAsync()) $PropertiesType
    if ($null -eq $p -or [string]::IsNullOrWhiteSpace($p.Title)) { return @{ closed = $true } }
    $info = $session.GetPlaybackInfo()
    $time = $session.GetTimelineProperties()
    $playing = "$($info.PlaybackStatus)" -eq 'Playing'
    $end = $time.EndTime.TotalMilliseconds
    $song = @{
        title = "$($p.Title)"; artist = "$($p.Artist)"; album = "$($p.AlbumTitle)"; playing = $playing
        durationMs = [long]$end
        positionMs = Get-Position $time.Position.TotalMilliseconds $end $playing $time.LastUpdatedTime ([DateTimeOffset]::Now)
    }
    if ($null -ne $info.IsShuffleActive) { $song.shuffle = [bool]$info.IsShuffleActive }
    switch ("$($info.AutoRepeatMode)") { 'None' { $song.repeat = 'off' } 'Track' { $song.repeat = 'one' } 'List' { $song.repeat = 'all' } }
    $song
}

# The cover as a small JPEG in Base64, or nothing.
function Get-Cover {
    $session = Get-SpotifySession
    if ($null -eq $session) { return $null }
    $p = Wait-For ($session.TryGetMediaPropertiesAsync()) $PropertiesType
    if ($null -eq $p -or $null -eq $p.Thumbnail) { return $null }
    $source = Wait-For ($p.Thumbnail.OpenReadAsync()) $StreamType
    $stream = $AsStream.Invoke($null, @($source))
    try { $jpeg = ConvertTo-Cover $stream } finally { $stream.Dispose() }
    if ($null -eq $jpeg) { return $null }
    # The song may have changed while the picture loaded, so say which one it belongs to.
    @{ title = "$($p.Title)"; artist = "$($p.Artist)"; image = [Convert]::ToBase64String($jpeg) }
}

function ConvertTo-Cover([IO.Stream]$Stream) {
    $picture = [Drawing.Image]::FromStream($Stream)
    try {
        $encoder = [Drawing.Imaging.ImageCodecInfo]::GetImageEncoders() | Where-Object { $_.MimeType -eq 'image/jpeg' }
        foreach ($try in @(@(640, 88), @(480, 85), @(320, 80), @(240, 70))) {
            $scale = [Math]::Min(1, $try[0] / [Math]::Max($picture.Width, $picture.Height))
            $small = New-Object Drawing.Bitmap ([int][Math]::Max(1, $picture.Width * $scale)), ([int][Math]::Max(1, $picture.Height * $scale))
            $out = New-Object IO.MemoryStream
            $options = New-Object Drawing.Imaging.EncoderParameters 1
            try {
                $g = [Drawing.Graphics]::FromImage($small)
                $g.InterpolationMode = 'HighQualityBicubic'
                $g.DrawImage($picture, 0, 0, $small.Width, $small.Height)
                $g.Dispose()
                $options.Param[0] = New-Object Drawing.Imaging.EncoderParameter ([Drawing.Imaging.Encoder]::Quality), ([long]$try[1])
                $small.Save($out, $encoder, $options)
                if ($out.Length -le $LargestCover) { return , $out.ToArray() }
            } finally { $options.Dispose(); $out.Dispose(); $small.Dispose() }
        }
        return $null
    } finally { $picture.Dispose() }
}

# ---- The phone -----------------------------------------------------------------------------------

function Send-ToPhone($Config, [string]$Path, $Message) {
    # As bytes, because PowerShell would otherwise send accented letters in the wrong encoding.
    $body = [Text.Encoding]::UTF8.GetBytes((ConvertTo-Json $Message -Compress))
    Invoke-RestMethod "http://$($Config.Ip):$($Config.Port)$Path" -Method Post -Headers @{ 'X-Auth-Token' = $Config.Token } `
        -Body $body -ContentType 'application/json; charset=utf-8' -TimeoutSec 4 -MaximumRedirection 0 -UseBasicParsing
}

function Get-Refusal($ErrorRecord) {
    $response = $ErrorRecord.Exception | Select-Object -ExpandProperty Response -ErrorAction SilentlyContinue
    if ($null -eq $response) { return 0 }
    [int]$response.StatusCode
}

# True when the phone has to hear about it now: another song, play or pause, a jump, or it's simply time.
function Test-News($Old, $New, [double]$SecondsSince, [bool]$Watched = $true) {
    if ($null -eq $Old -or $SecondsSince -ge $(if ($Watched) { $RepeatEvery } else { $UnseenEvery })) { return $true }
    foreach ($key in 'closed', 'title', 'artist', 'album', 'playing', 'shuffle', 'repeat', 'durationMs') { if ($Old[$key] -ne $New[$key]) { return $true } }
    if ($New['closed']) { return $false }
    $expected = $Old['positionMs'] + $(if ($Old['playing']) { $SecondsSince * 1000 } else { 0 })
    [Math]::Abs($New['positionMs'] - $expected) -gt 1500
}

function Start-Loop($Config, [switch]$Once) {
    $last = $null; $clock = [Diagnostics.Stopwatch]::StartNew(); $wait = $LookEvery; $state = ''; $coverFor = ''; $watched = $true
    while ($true) {
        $say = $state
        try { $song = Get-Song } catch {
            # Windows' media service restarts now and then, for example after sleep.
            try { Connect-Media } catch { }
            if ($Once) { Write-Host "Windows didn't say what is playing: $_"; return }
            Start-Sleep -Seconds 5
            continue
        }
        try {
            # A closed Spotify is said once. After that the phone may as well sleep.
            $quiet = $song['closed'] -and $null -ne $last -and $last['closed']
            if (-not $quiet -and (Test-News $last $song $clock.Elapsed.TotalSeconds $watched)) {
                $answer = Send-ToPhone $Config '/now-playing' $song
                $last = $song; $clock.Restart(); $wait = $LookEvery
                $watched = $answer.PSObject.Properties['watched'] -eq $null -or $answer.watched
                $say = if ($song['closed']) { 'Spotify is closed on this PC' } else { "$($song.artist) - $($song.title)" }
                $id = "$($song['artist'])|$($song['title'])"
                if ($answer.cover -and $coverFor -ne $id) {
                    Start-Sleep -Milliseconds 800 # Windows changes the title a moment before the picture.
                    $cover = Get-Cover
                    if ($null -ne $cover) { Send-ToPhone $Config '/now-playing/cover' $cover | Out-Null }
                    # Once per song is enough, whatever came of it.
                    $coverFor = $id
                }
            }
        } catch {
            $last = $null
            $wait = [Math]::Min([Math]::Max($wait * 2, 2), $GiveUpWait)
            $say = switch (Get-Refusal $_) {
                401 { 'The phone refused the token. Copy it again from Settings > Macro pad.' }
                404 { 'The app on the phone is too old for this. Update it.' }
                0 { "Can't reach the phone at $($Config.Ip). Trying again." }
                default { "The phone answered with error $_." }
            }
        }
        if ($say -ne $state) { $state = $say; Write-Host "$(Get-Date -Format HH:mm:ss)  $say" }
        if ($Once) { return }
        Start-Sleep -Seconds $wait
    }
}

# ---- Start ---------------------------------------------------------------------------------------

if ($MyInvocation.InvocationName -eq '.') { return } # Loaded by the tests.

if ($PSVersionTable.PSVersion.Major -ne 5) {
    Write-Host 'Use Windows PowerShell for this ("powershell", not "pwsh"). The newer one can''t reach the media controls.'
    exit 1
}
if ($Remove) {
    Remove-Item -LiteralPath (Get-ShortcutFile), $ConfigFile -ErrorAction SilentlyContinue
    Write-Host 'Removed. If it is still running, it stops when you sign out of Windows.'
    exit 0
}
$config = Read-Config
$new = $Setup -or $Ip -or $Token -or $Port -or $null -eq $config
if ($new) {
    if ($Hidden) { exit 1 }
    if ($null -eq $config) { $config = @{ Ip = ''; Port = 8420; Token = '' } }
    if ($Port) { $config.Port = $Port }
    if ($Ip) { $config.Ip = $Ip }
    if ($Token) { $config.Token = $Token }
    if ($Setup -or -not $config.Ip) { $config.Ip = Read-Host 'Address of the phone, from Settings > Macro pad, like 192.168.1.42' }
    if ($Setup -or -not $config.Token) { $config.Token = Read-Host 'Access token, from the same page' }
    # The app copies the address as http://192.168.1.42:8420.
    $config.Ip = $config.Ip.Trim() -replace '^https?://', '' -replace '[:/].*$', ''
    $config.Token = $config.Token.Trim()
}
if ($config.Token -notmatch '^[A-Za-z0-9]+$') { Write-Host 'That token looks wrong. Copy it from Settings > Macro pad.'; exit 1 }
if ($config.Ip -notmatch '^[A-Za-z0-9.\-]+$') { Write-Host 'That address looks wrong. It should be like 192.168.1.42.'; exit 1 }
if ($new) { Save-Config $config }
if ($Install) { Install-Startup; Write-Host 'It now starts with Windows.' }

# Straight to the phone: a proxy could neither reach it nor should it see the token.
[Net.WebRequest]::DefaultWebProxy = $null

# Two of them would only talk over each other.
$mutex = New-Object Threading.Mutex $false, 'MasterCompanionNowPlaying'
$mine = try { $mutex.WaitOne(0) } catch [Threading.AbandonedMutexException] { $true }
if (-not $mine -and -not $Once) { Write-Host 'It is already running.'; exit 0 }
try {
    Initialize-Media
    Start-Loop $config -Once:$Once
} finally { if ($mine) { $mutex.ReleaseMutex() } }
