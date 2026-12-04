param(
    [Parameter(Mandatory)] [string]$Executable,
    [Parameter(Mandatory)] [string]$Diagnostics
)

$ErrorActionPreference = 'Stop'
$Executable = (Resolve-Path $Executable).Path
$AppDirectory = Split-Path $Executable
$env:JPACKAGE_DEBUG = 'true'
$Diagnostics = [IO.Path]::GetFullPath($Diagnostics)
$env:CHICKENDAY_DATA_DIR = Join-Path $env:RUNNER_TEMP ('chicken-windows-acceptance-' + [guid]::NewGuid())
New-Item -ItemType Directory -Path $env:CHICKENDAY_DATA_DIR, $Diagnostics -Force | Out-Null

Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Text;
public static class ChickenDayWindowsSmoke {
    public delegate bool Callback(IntPtr handle, IntPtr lParam);
    [DllImport("user32.dll")] static extern bool EnumWindows(Callback callback, IntPtr data);
    [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr handle);
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr handle, out uint pid);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(IntPtr handle, StringBuilder text, int size);
    public static string[] Titles(int processId) {
        var result = new List<string>();
        EnumWindows((handle, _) => {
            GetWindowThreadProcessId(handle, out uint pid);
            if (pid == processId && IsWindowVisible(handle)) {
                var title = new StringBuilder(256);
                GetWindowText(handle, title, title.Capacity);
                if (title.Length != 0) result.Add(title.ToString());
            }
            return true;
        }, IntPtr.Zero);
        return result.ToArray();
    }
}
'@

function Wait-For([scriptblock]$Check, [string]$Description) {
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    do {
        if (& $Check) { Write-Output $Description; return }
        if ($app.HasExited) { throw "ChickenDay exited with code $($app.ExitCode) while checking $Description" }
        Start-Sleep -Milliseconds 250
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "$Description failed"
}

function Send-Command([string]$Command) {
    $instance = Start-Process $Executable -WorkingDirectory $AppDirectory -ArgumentList $Command -PassThru
    if (!$instance.WaitForExit(10000) -or $instance.ExitCode -ne 0) {
        if (!$instance.HasExited) { $instance.Kill() }
        throw "Second instance failed to forward $Command"
    }
}

$app = Start-Process $Executable -WorkingDirectory $AppDirectory -PassThru `
    -RedirectStandardOutput (Join-Path $Diagnostics 'launcher-stdout.log') `
    -RedirectStandardError (Join-Path $Diagnostics 'launcher-stderr.log')
try {
    Wait-For { [ChickenDayWindowsSmoke]::Titles($app.Id) -contains '鸡的一日' } 'Packaged app opened the main window'
    Send-Command 'toggle'
    Wait-For { [ChickenDayWindowsSmoke]::Titles($app.Id) -notcontains '鸡的一日' } 'Show/hide command hid the window'
    Send-Command 'today'
    Wait-For { [ChickenDayWindowsSmoke]::Titles($app.Id) -contains '鸡的一日' } 'Today command reopened the window'
    Send-Command 'widget'
    Wait-For { [ChickenDayWindowsSmoke]::Titles($app.Id) -contains '今日安排 · 鸡的一日' } 'Widget command opened a separate window'
    Send-Command 'widget'
    Wait-For { [ChickenDayWindowsSmoke]::Titles($app.Id) -notcontains '今日安排 · 鸡的一日' } 'Widget command closed the separate window'
    Send-Command 'quit'
    if (!$app.WaitForExit(12000) -or $app.ExitCode -ne 0) { throw 'Packaged app did not exit cleanly' }
    Write-Output 'Packaged app exited cleanly'
} catch {
    $failure = $_
    "Process $($app.Id), session $($app.SessionId), launcher exited: $($app.HasExited)" |
        Set-Content (Join-Path $Diagnostics 'launcher-state.log')
    [ChickenDayWindowsSmoke]::Titles($app.Id) |
        Add-Content (Join-Path $Diagnostics 'launcher-state.log')
    Get-ChildItem $env:CHICKENDAY_DATA_DIR -Name |
        Add-Content (Join-Path $Diagnostics 'launcher-state.log')
    if (!$app.HasExited) {
        $jcmd = Join-Path $env:JAVA_HOME 'bin/jcmd.exe'
        & $jcmd $app.Id Thread.print 2>&1 | Out-File (Join-Path $Diagnostics 'launcher-threads.log')
        $app.Kill()
        $app.WaitForExit()
    }
    throw $failure
} finally {
    if (!$app.HasExited) { $app.Kill(); $app.WaitForExit() }
}
