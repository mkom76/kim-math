$ErrorActionPreference = 'Stop'
$bundled = Get-ChildItem -Path 'C:/Program Files/WindowsApps/OpenAI.CodexPrimaryRuntime.*/dependencies/python/python.exe' -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1
if ($bundled) { $pythonExe = $bundled.FullName } else { $pythonExe = (Get-Command python -ErrorAction Stop).Source }
$env:PYTHONIOENCODING = 'utf-8'
& $pythonExe (Join-Path $PSScriptRoot 'control.py')
