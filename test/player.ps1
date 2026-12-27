# A silent player that Windows lists like any other, so tests never touch the user's own players.
param($File, [int]$Seconds = 70, [switch]$Paused)
[void][Windows.Media.Playback.MediaPlayer, Windows.Media, ContentType = WindowsRuntime]
$p = New-Object Windows.Media.Playback.MediaPlayer
$p.Source = [Windows.Media.Core.MediaSource, Windows.Media, ContentType = WindowsRuntime]::CreateFromUri([Uri]$File)
$p.Play()
if ($Paused) { Start-Sleep 2; $p.Pause() }
Start-Sleep $Seconds
$p.Dispose()
