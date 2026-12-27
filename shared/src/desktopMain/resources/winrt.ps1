$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
trap {
    [Console]::Error.WriteLine($_.Exception.GetBaseException().Message)
    exit 1
}
[Console]::InputEncoding = [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)
$payload = [Console]::In.ReadToEnd()
if ($env:CHICKENDAY_OPERATION -eq 'ocr') {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    $asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
        $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation' + [char]96 + '1'
    } | Select-Object -First 1
    function AwaitResult($op, $type) {
        $task = $asTask.MakeGenericMethod($type).Invoke($null, @($op))
        $task.Wait()
        $task.Result
    }
    $sf = [Windows.Storage.StorageFile,Windows.Storage,ContentType=WindowsRuntime]
    $file = AwaitResult ($sf::GetFileFromPathAsync($payload)) $sf
    $stream = AwaitResult ($file.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType,Windows.Storage.Streams,ContentType=WindowsRuntime])
    try {
        $decoderType = [Windows.Graphics.Imaging.BitmapDecoder,Windows.Graphics.Imaging,ContentType=WindowsRuntime]
        $decoder = AwaitResult ($decoderType::CreateAsync($stream)) $decoderType
        $bitmap = AwaitResult ($decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap,Windows.Graphics.Imaging,ContentType=WindowsRuntime])
        $engine = [Windows.Media.Ocr.OcrEngine,Windows.Foundation,ContentType=WindowsRuntime]::TryCreateFromUserProfileLanguages()
        if (!$engine) { throw '请安装系统文字识别语言包' }
        $result = AwaitResult ($engine.RecognizeAsync($bitmap)) ([Windows.Media.Ocr.OcrResult,Windows.Foundation,ContentType=WindowsRuntime])
        [Console]::Write(($result.Lines.Text -join [Environment]::NewLine))
    } finally { $stream.Dispose() }
    return
}
$manager = [Windows.UI.Notifications.ToastNotificationManager,Windows.UI.Notifications,ContentType=WindowsRuntime]
$notifier = $manager::CreateToastNotifier('ChickenDay.Desktop')
try {
    $setting = $notifier.get_Setting().ToString()
} catch {
    # A new unpackaged application can schedule toasts before its first delivery creates a settings entry.
    if ($_.Exception.GetBaseException().HResult -ne -2147023728) { throw }
    $setting = 'Unspecified'
}
if ($env:CHICKENDAY_OPERATION -eq 'permission') { [Console]::Write($setting); return }
if ($env:CHICKENDAY_OPERATION -ne 'schedule') { throw 'Unknown operation' }
if ($setting -notin @('Enabled', 'Unspecified')) { throw 'Windows 通知未启用' }
$batch = ConvertFrom-Json -InputObject $payload
if ($batch.profile -notmatch '^[A-Za-z0-9_-]{6}$') { throw 'Invalid profile' }
$rows = @($batch.rows)
$wanted = @{}
foreach ($row in $rows) { if ($null -ne $row) { $wanted[$row.id] = $row } }
foreach ($scheduled in $notifier.GetScheduledToastNotifications()) {
    if (!$scheduled.Id.StartsWith($batch.profile)) { continue }
    if ($wanted.ContainsKey($scheduled.Id)) { $wanted.Remove($scheduled.Id) }
    else { $notifier.RemoveFromSchedule($scheduled) }
}
foreach ($row in $wanted.Values) {
    $when = [DateTimeOffset]::FromUnixTimeSeconds([long]$row.time)
    if ($when -le [DateTimeOffset]::Now) { continue }
    try {
        $xml = [Windows.Data.Xml.Dom.XmlDocument,Windows.Data.Xml.Dom.XmlDocument,ContentType=WindowsRuntime]::new()
        $xml.LoadXml($row.xml)
        $toast = [Windows.UI.Notifications.ScheduledToastNotification,Windows.UI.Notifications,ContentType=WindowsRuntime]::new($xml, $when)
        $toast.Id = $row.id
        $notifier.AddToSchedule($toast)
    } catch {
        [Console]::Error.WriteLine("Toast $($row.id) skipped: $($_.Exception.GetBaseException().Message)")
    }
}
