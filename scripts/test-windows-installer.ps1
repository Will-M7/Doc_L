param(
    [Parameter(Mandatory)][ValidatePattern('^\d+\.\d+\.\d+$')][string]$Version
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
if ($env:OS -ne 'Windows_NT') { throw 'Esta prueba requiere Windows.' }

$repo = Split-Path $PSScriptRoot -Parent
$installer = Join-Path $repo "dist\Estudio-Documental-$Version-Setup.exe"
$installedDirectory = Join-Path $env:ProgramFiles 'Estudio Documental'
$launcher = Join-Path $installedDirectory 'Estudio Documental.exe'
$startMenu = Join-Path $env:ProgramData 'Microsoft\Windows\Start Menu\Programs\Estudio Documental\Estudio Documental.lnk'
$desktop = Join-Path ([Environment]::GetFolderPath('CommonDesktopDirectory')) 'Estudio Documental.lnk'
$logs = Join-Path $repo 'target\windows-install-test'
New-Item -ItemType Directory -Path $logs -Force | Out-Null
$installLog = Join-Path $logs 'install.log'
$uninstallLog = Join-Path $logs 'uninstall.log'
$registryRoots = @(
    'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*',
    'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*'
)
function Find-TestInstallation {
    @(Get-ItemProperty $registryRoots -ErrorAction SilentlyContinue |
        Where-Object { $_.PSObject.Properties['DisplayName'] -and $_.DisplayName -eq 'Estudio Documental' -and $_.PSObject.Properties['DisplayVersion'] -and $_.DisplayVersion -eq $Version })
}

$file = Get-Item -LiteralPath $installer
if ($file.Length -le 40MB) { throw 'El instalador debe pesar más de 40 MB.' }
if ((Test-Path $installedDirectory) -or @(Find-TestInstallation).Count -gt 0) {
    throw 'La prueba requiere un runner limpio; ya existe esta instalación.'
}

$config = @(Get-ChildItem (Join-Path $repo 'target\windows-package-*\installer-temp\config\ui.wxf'))
if ($config.Count -ne 1) { throw 'No se encontró la configuración del asistente.' }
$ui = Get-Content -LiteralPath $config[0].FullName -Raw
if ($ui -notmatch 'WixUI_InstallDir' -or $ui -notmatch 'WixUILicenseRtf') {
    throw 'El asistente no incluye la licencia y la elección de carpeta.'
}
Copy-Item $config[0].FullName (Join-Path $logs 'wizard-ui.wxf')
Add-Type -AssemblyName System.Windows.Forms
$license = Join-Path $config[0].DirectoryName 'TERMINOS_Y_CONDICIONES.txt'
$licenseView = New-Object System.Windows.Forms.RichTextBox
try {
    $licenseView.LoadFile($license)
    foreach ($text in @('TÉRMINOS Y CONDICIONES','contraseñas','© 2026')) {
        if (-not $licenseView.Text.Contains($text)) { throw "La licencia del asistente perdió caracteres: $text" }
    }
    $expectedLicense = [IO.File]::ReadAllText((Join-Path $repo 'installer\TERMINOS_Y_CONDICIONES.txt'), [Text.Encoding]::UTF8)
    $expectedLicense = [regex]::Replace($expectedLicense.TrimStart([char]0xfeff), '\s+', ' ').Trim()
    $renderedLicense = [regex]::Replace($licenseView.Text.TrimStart([char]0xfeff), '\s+', ' ').Trim()
    if ($renderedLicense -cne $expectedLicense) {
        $licenseView.Text | Set-Content (Join-Path $logs 'rendered-license.txt') -Encoding utf8
        throw 'La licencia renderizada no conserva exactamente los caracteres del original.'
    }
    Copy-Item $license (Join-Path $logs 'wizard-license.rtf')
} finally { $licenseView.Dispose() }

# Inspect actual top-level windows as well as the process: a JVM error dialog must fail the test.
Add-Type @'
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Text;
public static class InstallerTestWindows {
    public sealed class Window { public string Title; public string ClassName; }
    private delegate bool Callback(IntPtr window, IntPtr data);
    [DllImport("user32.dll")] private static extern bool EnumWindows(Callback callback, IntPtr data);
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr window, out uint pid);
    [DllImport("user32.dll", CharSet=CharSet.Unicode)] private static extern int GetWindowText(IntPtr window, StringBuilder text, int count);
    [DllImport("user32.dll", CharSet=CharSet.Unicode)] private static extern int GetClassName(IntPtr window, StringBuilder text, int count);
    public static Window[] Visible(int processId) {
        var windows = new List<Window>();
        EnumWindows((window, data) => {
            uint pid; GetWindowThreadProcessId(window, out pid);
            if (pid == processId && IsWindowVisible(window)) {
                var title = new StringBuilder(1024); var className = new StringBuilder(256);
                GetWindowText(window, title, title.Capacity); GetClassName(window, className, className.Capacity);
                windows.Add(new Window { Title = title.ToString(), ClassName = className.ToString() });
            }
            return true;
        }, IntPtr.Zero);
        return windows.ToArray();
    }
}
'@

$result = [ordered]@{ version = $Version; installerBytes = $file.Length; installExitCode = $null;
    shortcutsVerified = $false; launchVerified = $false; applicationExitCode = $null;
    uninstallExitCode = $null; uninstallVerified = $false }
$process = $null
$windowProcess = $null
function Get-InstalledProcesses {
    @(Get-CimInstance Win32_Process | Where-Object {
        $_.ExecutablePath -and $_.ExecutablePath.StartsWith($installedDirectory + '\', [StringComparison]::OrdinalIgnoreCase)
    })
}
$oldAppData = $env:APPDATA
$env:APPDATA = Join-Path ([IO.Path]::GetTempPath()) ('ed-installed-smoke-' + [guid]::NewGuid())
try {
    $installation = Start-Process -FilePath $installer -ArgumentList "/qn /norestart /L*v `"$installLog`"" -Wait -PassThru
    $result.installExitCode = $installation.ExitCode
    if ($installation.ExitCode -ne 0) { throw "La instalación falló: $($installation.ExitCode)." }
    foreach ($path in @($launcher, $startMenu, $desktop, (Join-Path $installedDirectory 'runtime\bin\server\jvm.dll'))) {
        if (-not (Test-Path -LiteralPath $path)) { throw "No se creó: $path" }
    }
    $shell = New-Object -ComObject WScript.Shell
    foreach ($path in @($startMenu, $desktop)) {
        $shortcut = $shell.CreateShortcut($path)
        if ($shortcut.TargetPath -ne $launcher) { throw "Acceso directo incorrecto: $path" }
    }
    $result.shortcutsVerified = $true
    $process = Start-Process -FilePath $launcher -PassThru `
        -RedirectStandardOutput (Join-Path $logs 'application.stdout.log') `
        -RedirectStandardError (Join-Path $logs 'application.stderr.log')
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    $ready = $false
    do {
        Start-Sleep -Milliseconds 500
        $process.Refresh()
        $installedProcesses = @(Get-InstalledProcesses)
        if ($installedProcesses.Count -eq 0) { throw 'La aplicación terminó durante el arranque.' }
        $windows = @($installedProcesses | ForEach-Object {
            $ownerId = $_.ProcessId
            foreach ($window in [InstallerTestWindows]::Visible($ownerId)) {
                [pscustomobject]@{ ProcessId = $ownerId; Title = $window.Title; ClassName = $window.ClassName }
            }
        })
        if (@($windows | Where-Object { $_.ClassName -eq '#32770' -or $_.Title -match '(?i)error|exception|failed' }).Count -gt 0) {
            throw 'Se detectó una ventana de error al arrancar el ejecutable instalado.'
        }
        $mainWindows = @($windows | Where-Object { $_.Title -eq 'Estudio Documental' })
        $ready = $mainWindows.Count -gt 0
        if ($ready) { $windowProcess = Get-Process -Id $mainWindows[0].ProcessId }
    } while (-not $ready -and [DateTime]::UtcNow -lt $deadline)
    $installedProcesses | Select-Object ProcessId, ParentProcessId, ExecutablePath | ConvertTo-Json | Set-Content (Join-Path $logs 'processes.json') -Encoding utf8
    $windows | ConvertTo-Json | Set-Content (Join-Path $logs 'windows.json') -Encoding utf8
    if (-not $ready) { throw 'No apareció la ventana principal de JavaFX.' }
    Start-Sleep -Seconds 8
    $windowProcess.Refresh()
    if ($windowProcess.HasExited -or -not $windowProcess.Responding) { throw 'La aplicación instalada no sigue respondiendo.' }
    if (@([InstallerTestWindows]::Visible($windowProcess.Id) | Where-Object { $_.ClassName -eq '#32770' -or $_.Title -match '(?i)error|exception|failed' }).Count -gt 0) {
        throw 'La aplicación mostró una ventana de error.'
    }
    python -c "import os,sqlite3,pathlib; p=pathlib.Path(os.environ['APPDATA'])/'DocumentStudio'/'studio.db'; c=sqlite3.connect(p.as_uri()+'?mode=ro',uri=True); assert c.execute('SELECT COUNT(*) FROM variable_definition').fetchone()[0]==48; assert c.execute('SELECT COUNT(*) FROM api_credential').fetchone()[0]==0"
    if ($LASTEXITCODE -ne 0) { throw 'La aplicación instalada no inicializó sus datos locales correctamente.' }
    $result.launchVerified = $true
    if (-not $windowProcess.CloseMainWindow() -or -not $windowProcess.WaitForExit(15000)) { throw 'La aplicación no cerró limpiamente.' }
    if (-not $process.WaitForExit(15000)) { throw 'El lanzador no terminó tras cerrar la aplicación.' }
    $result.applicationExitCode = $process.ExitCode
    if ($process.ExitCode -ne 0) { throw "El cierre devolvió: $($process.ExitCode)." }
} finally {
    try {
        Get-InstalledProcesses | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
        $entries = @(Find-TestInstallation)
        if ($entries.Count -gt 1) { throw 'Se encontró más de una instalación de prueba.' }
        if ($entries.Count -eq 1) {
            $productCode = $entries[0].PSChildName
            if ($productCode -notmatch '^\{[0-9A-Fa-f-]{36}\}$') { throw 'El registro no contiene un ProductCode MSI válido.' }
            $uninstall = Start-Process -FilePath 'msiexec.exe' -ArgumentList "/x $productCode /qn /norestart /L*v `"$uninstallLog`"" -Wait -PassThru
            $result.uninstallExitCode = $uninstall.ExitCode
            if ($uninstall.ExitCode -ne 0) { throw "La desinstalación falló: $($uninstall.ExitCode)." }
        } elseif ($result.installExitCode -eq 0) { throw 'La instalación no se registró en Aplicaciones instaladas.' }
        foreach ($path in @($launcher, $startMenu, $desktop)) {
            if (Test-Path -LiteralPath $path) { throw "La desinstalación dejó: $path" }
        }
        if (@(Find-TestInstallation).Count -ne 0) { throw 'La desinstalación dejó su registro.' }
        $result.uninstallVerified = $true
    } finally {
        $env:APPDATA = $oldAppData
        $result | ConvertTo-Json | Set-Content (Join-Path $logs 'result.json') -Encoding utf8
    }
}
$result | ConvertTo-Json
Write-Output 'Instalación silenciosa, accesos directos, arranque, cierre y desinstalación: OK.'
