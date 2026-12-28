# Crea el instalador MSI con la plantilla main.wxs de esta carpeta. El plugin de Compose borra la carpeta de
# plantillas antes de empaquetar, por eso se llama a jpackage directamente.
# Con -Nombre SpotMusic lleva el código de la SpotMusic de PC anterior (Nuvox): la reemplaza al instalarse.
param([string]$App, [string]$Version, [string]$Salida, [string]$Nombre = 'SpotMusic-Prueba')
$uuid = if ($Nombre -eq 'SpotMusic') { '617b77cb-d472-4878-9730-7964bee4b0be' } else { '6f0c2a5e-3a5b-4c0e-9d0a-5d6c1f7e2b84' }
$env:INSTALADOR_DIR = $PSScriptRoot
# La misma carpeta de siempre: la SpotMusic anterior, al actualizarse, vuelve a abrir el programa que tenía ahí.
$carpeta = if ($Nombre -eq 'SpotMusic') { 'Programs\SpotMusic' } else { $Nombre }
$env:INSTALADOR_EN_PROGRAMS = if ($Nombre -eq 'SpotMusic') { 'si' } else { 'no' }
$ErrorActionPreference = 'Stop'
$candle = Get-ChildItem build -Recurse -Filter candle.exe -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $candle) { $candle = Get-ChildItem 'C:\Program Files (x86)\WiX Toolset*' -Recurse -Filter candle.exe | Select-Object -First 1 }
$env:PATH = "$($candle.DirectoryName);$env:PATH"
$tmp = Join-Path ([IO.Path]::GetTempPath()) 'msi-salida'
Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue
& "$env:JAVA_HOME\bin\jpackage.exe" --type msi --verbose --dest $tmp --app-image $App --resource-dir $PSScriptRoot `
  --name $Nombre --app-version $Version --vendor SpotMusic --description 'SpotMusic para PC' `
  --icon "$PSScriptRoot\..\..\composeApp\icon\circle_app_icon.ico" `
  --install-dir $carpeta --win-dir-chooser --win-per-user-install --win-shortcut --win-menu --win-menu-group SpotMusic `
  --win-upgrade-uuid $uuid
if ($LASTEXITCODE) { exit $LASTEXITCODE }
New-Item -ItemType Directory -Force (Split-Path $Salida) | Out-Null
Copy-Item (Get-ChildItem $tmp -Filter *.msi)[0].FullName $Salida
