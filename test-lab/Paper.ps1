param(
    [Parameter(Mandatory, Position = 0)]
    [ValidateSet('Start', 'Stop', 'Status')]
    [string]$Action,

    [Parameter(Mandatory, Position = 1)]
    [ValidateSet('Systemd', 'Docker')]
    [string]$Runtime,

    [switch]$AcceptEula
)

$ErrorActionPreference = 'Stop'
$paperHome = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'GamePulse-TestLab/paper'
$jar = Join-Path $paperHome 'paper-1.21.11-132.jar'
$sha256 = '5FFEF465EEEB5F2A3C23A24419D97C51AFD7DBB4923FF42DF9A3F58BBA1CCFBA'
$unit = 'gamepulse-paper.service'
$unitPath = "/run/systemd/system/$unit"
$systemdData = '/home/gamepulse/.local/share/gamepulse-paper'
$dockerData = Join-Path $paperHome 'docker-data'
$properties = @(
    'server-port=25565'
    'enable-status=true'
    'online-mode=true'
    'max-players=5'
    'view-distance=4'
    'simulation-distance=4'
)

function Invoke-TestLab {
    param([string]$Account, [string[]]$Command)
    & wsl.exe -d GamePulse-TestLab -u $Account --exec @Command
    if ($LASTEXITCODE -ne 0) { throw "$($Command[0]) failed in GamePulse-TestLab (exit $LASTEXITCODE)." }
}

function Get-TestLabPath {
    param([string]$Path)
    (Invoke-TestLab gamepulse @('wslpath', '-a', (Resolve-Path -LiteralPath $Path).Path)).Trim()
}

if ($Action -eq 'Start') {
    if (!(Test-Path -LiteralPath $jar)) {
        New-Item -ItemType Directory -Path $paperHome -Force | Out-Null
        $url = 'https://fill-data.papermc.io/v1/objects/5ffef465eeeb5f2a3c23a24419d97c51afd7dbb4923ff42df9a3f58bba1ccfba/paper-1.21.11-132.jar'
        curl.exe --fail --silent --show-error --location --user-agent 'GamePulse TestLab (https://github.com/Pashhhka/GamePulse)' --output "$jar.part" $url
        if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath "$jar.part").Hash -ne $sha256) {
            throw 'Paper download failed or SHA-256 did not match.'
        }
        Move-Item -LiteralPath "$jar.part" -Destination $jar
    }
    if ((Get-FileHash -LiteralPath $jar).Hash -ne $sha256) { throw 'Paper SHA-256 does not match.' }
}

if ($Runtime -eq 'Systemd') {
    $fragment = (Invoke-TestLab gamepulse @('systemctl', 'show', $unit, '-p', 'FragmentPath', '--value')).Trim()
    if ($fragment -and $fragment -ne $unitPath) { throw "$unit already belongs to $fragment." }

    switch ($Action) {
        'Start' {
            Invoke-TestLab gamepulse @('install', '-d', '-m', '0700', $systemdData)
            if ($AcceptEula) {
                & wsl.exe -d GamePulse-TestLab -u gamepulse --cd $systemdData --exec sh -c 'echo eula=true > eula.txt'
                if ($LASTEXITCODE -ne 0) { throw 'Could not save the accepted Minecraft EULA.' }
            }
            Invoke-TestLab gamepulse @('grep', '-qx', 'eula=true', "$systemdData/eula.txt")
            Invoke-TestLab gamepulse @('install', '-m', '0644', (Get-TestLabPath $jar), "$systemdData/paper.jar")
            $settings = ($properties + 'server-ip=127.0.0.1') -join "`n"
            Invoke-TestLab gamepulse @('sh', '-c', 'test -e "$1/server.properties" || printf "%s\n" "$2" > "$1/server.properties"', 'sh', $systemdData, $settings)
            $source = Get-TestLabPath (Join-Path $PSScriptRoot "systemd/$unit")
            Invoke-TestLab root @('install', '-m', '0644', $source, $unitPath)
            Invoke-TestLab root @('systemctl', 'daemon-reload')
            Invoke-TestLab root @('systemctl', 'start', $unit)
        }
        'Stop' {
            if ($fragment -eq $unitPath) { Invoke-TestLab root @('systemctl', 'stop', $unit) }
        }
        'Status' {
            Invoke-TestLab gamepulse @('systemctl', 'status', $unit, '--no-pager', '--lines=8')
        }
    }
    return
}

$env:GAMEPULSE_PAPER_JAR = $jar
$env:GAMEPULSE_PAPER_DOCKER_DATA = $dockerData
$compose = Join-Path $PSScriptRoot 'compose.paper.yaml'
switch ($Action) {
    'Start' {
        New-Item -ItemType Directory -Path $dockerData -Force | Out-Null
        $eula = Join-Path $dockerData 'eula.txt'
        if ($AcceptEula) { Set-Content -LiteralPath $eula -Encoding ascii -Value 'eula=true' }
        if (!(Test-Path -LiteralPath $eula) -or 'eula=true' -notin (Get-Content -LiteralPath $eula)) {
            throw 'Accept the Minecraft EULA before starting Paper.'
        }
        $config = Join-Path $dockerData 'server.properties'
        if (!(Test-Path -LiteralPath $config)) {
            Set-Content -LiteralPath $config -Encoding ascii -Value $properties
        }
        docker compose -p gamepulse-paper -f $compose up -d
    }
    'Stop' { docker compose -p gamepulse-paper -f $compose down }
    'Status' { docker compose -p gamepulse-paper -f $compose ps -a }
}
if ($LASTEXITCODE -ne 0) { throw "Docker Compose failed (exit $LASTEXITCODE)." }
