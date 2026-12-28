# A silent player that Windows lists like any other, so tests never touch the user's own players.
param($File, [int]$Seconds = 70, [switch]$Paused, $Cover)
[void][Windows.Media.Playback.MediaPlayer, Windows.Media, ContentType = WindowsRuntime]
$p = New-Object Windows.Media.Playback.MediaPlayer
$s = [Windows.Media.Core.MediaSource, Windows.Media, ContentType = WindowsRuntime]::CreateFromUri([Uri]$File)
if ($Cover) {
    # A song with a name and a cover.
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    [void][Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]; [void][Windows.Storage.Streams.RandomAccessStreamReference, Windows.Storage.Streams, ContentType = WindowsRuntime]
    $wait = [WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1
    $f = $wait.MakeGenericMethod([Windows.Storage.StorageFile]).Invoke($null, @([Windows.Storage.StorageFile]::GetFileFromPathAsync($Cover))).Result
    $s = New-Object Windows.Media.Playback.MediaPlaybackItem $s; $d = $s.GetDisplayProperties(); $d.Type = 'Music'
    $d.MusicProperties.Title = 'Evening song'; $d.MusicProperties.Artist = 'An example artist'
    $d.Thumbnail = [Windows.Storage.Streams.RandomAccessStreamReference]::CreateFromFile($f); $s.ApplyDisplayProperties($d)
}
$p.Source = $s
$p.Play()
if ($Paused) { Start-Sleep 2; $p.Pause() }
Start-Sleep $Seconds
$p.Dispose()
