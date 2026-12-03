param(
    [Parameter(Mandatory, Position = 0)]
    [ValidateSet('UpdateAgent', 'Check', 'StartGeneric', 'StatusGeneric', 'CleanGeneric')]
    [string]$Action
)

$ErrorActionPreference = 'Stop'
$distro = 'GamePulse-TestLab'
$account = 'gamepulse'
$agent = '/home/gamepulse/.local/bin/gamepulse-agent'
$unit = 'gamepulse-systemd-fixture.service'
$unitPath = "/run/systemd/system/$unit"
$workloadDir = '/run/gamepulse-generic-fixture'
$workload = "$workloadDir/workload.sh"

function Invoke-TestLab {
    param([string]$User, [string[]]$Command)
    & wsl.exe -d $distro -u $User --exec @Command
    if ($LASTEXITCODE -ne 0) {
        throw "GamePulse-TestLab: $($Command[0]) failed (exit $LASTEXITCODE)."
    }
}

function Get-LinuxPath {
    param([string]$Path)
    (Invoke-TestLab $account @('wslpath', '-a', (Resolve-Path -LiteralPath $Path).Path)).Trim()
}

function Assert-FixtureOwner {
    $path = (Invoke-TestLab $account @('systemctl', 'show', $unit, '-p', 'FragmentPath', '--value')).Trim()
    if ($path -and $path -ne $unitPath) {
        throw "Service name already belongs to $path."
    }
}

switch ($Action) {
    'UpdateAgent' {
        $source = Join-Path $PSScriptRoot '../agent/bin/gamepulse-agent'
        $hash = (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash
        $target = "$agent.new"
        Invoke-TestLab $account @('install', '-D', '-m', '0755', (Get-LinuxPath $source), $target)
        $copiedHash = (Invoke-TestLab $account @('sha256sum', $target)) -split '\s+'
        if ($hash -ne $copiedHash[0]) {
            Invoke-TestLab $account @('rm', '--', $target)
            throw 'Copied agent SHA-256 does not match.'
        }
        Invoke-TestLab $account @('mv', '-f', '--', $target, $agent)
        Invoke-TestLab $account @($agent, '--version')
    }
    'StartGeneric' {
        Assert-FixtureOwner
        $fixture = Get-LinuxPath (Join-Path $PSScriptRoot 'systemd')
        Invoke-TestLab root @('install', '-D', '-m', '0755', "$fixture/workload.sh", $workload)
        Invoke-TestLab root @('install', '-m', '0644', "$fixture/$unit", $unitPath)
        Invoke-TestLab root @('systemctl', 'daemon-reload')
        $path = (Invoke-TestLab $account @('systemctl', 'show', $unit, '-p', 'FragmentPath', '--value')).Trim()
        if ($path -ne $unitPath) {
            throw "Expected $unit to load from $unitPath."
        }
        Invoke-TestLab root @('systemctl', 'start', $unit)
    }
    'Check' {
        $who = (Invoke-TestLab $account @('id', '-un')).Trim()
        $pid1 = (Invoke-TestLab $account @('cat', '/proc/1/comm')).Trim()
        $cgroups = (Invoke-TestLab $account @('stat', '-fc', '%T', '/sys/fs/cgroup')).Trim()
        if ($who -ne $account -or $pid1 -ne 'systemd' -or $cgroups -ne 'cgroup2fs') {
            throw "Unexpected environment: user=$who, PID 1=$pid1, cgroups=$cgroups."
        }
        $health = Invoke-TestLab $account @('curl', '-fsS', '--max-time', '5', 'http://127.0.0.1:8080/actuator/health') | ConvertFrom-Json
        if ($health.status -ne 'UP') { throw 'Backend health is not UP.' }
        Invoke-TestLab $account @($agent, '--version')
        Write-Output "Ready: $who, $pid1, $cgroups, Backend UP"
    }
    'StatusGeneric' {
        Assert-FixtureOwner
        Invoke-TestLab $account @('systemctl', 'status', $unit, '--no-pager', '--lines=8')
    }
    'CleanGeneric' {
        Assert-FixtureOwner
        $path = (Invoke-TestLab $account @('systemctl', 'show', $unit, '-p', 'FragmentPath', '--value')).Trim()
        if ($path -eq $unitPath) {
            Invoke-TestLab root @('systemctl', 'stop', $unit)
        }
        Invoke-TestLab root @('rm', '-f', '--', $unitPath, $workload)
        Invoke-TestLab root @('sh', '-c', 'if test -d $1; then rmdir -- $1; fi', 'sh', $workloadDir)
        Invoke-TestLab root @('systemctl', 'daemon-reload')
    }
}
