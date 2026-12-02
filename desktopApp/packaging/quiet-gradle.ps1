param([Parameter(ValueFromRemainingArguments=$true)][string[]]$Tasks)
$ErrorActionPreference = 'Stop'
if (!$Tasks) { $Tasks = @(':desktopApp:createDistributable') }
$proc = [Diagnostics.Process]::GetCurrentProcess()
$oldPriority = $proc.PriorityClass
$oldMask = $proc.ProcessorAffinity.ToInt64()
$oldOpts = $env:JAVA_TOOL_OPTIONS
try {
    $proc.PriorityClass = 'BelowNormal'
    $first = $oldMask -band (-$oldMask)
    $proc.ProcessorAffinity = [IntPtr]$first
    $env:JAVA_TOOL_OPTIONS = ($oldOpts + ' -XX:ActiveProcessorCount=1 -XX:CICompilerCount=2 -XX:+UseSerialGC').Trim()
    & "$PSScriptRoot\..\..\gradlew.bat" --no-daemon --max-workers=1 --no-parallel --console=plain '-Pkotlin.compiler.execution.strategy=in-process' '-Dorg.gradle.jvmargs=-Xmx2304m -XX:ActiveProcessorCount=1 -XX:CICompilerCount=2 -XX:+UseSerialGC -Dfile.encoding=UTF-8' @Tasks
    $code = $LASTEXITCODE
} finally {
    $proc.ProcessorAffinity = [IntPtr]$oldMask
    $proc.PriorityClass = $oldPriority
    $env:JAVA_TOOL_OPTIONS = $oldOpts
}
exit $code
