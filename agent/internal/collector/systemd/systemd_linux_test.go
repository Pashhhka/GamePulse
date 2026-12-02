package systemd

import (
	"context"
	"errors"
	"io"
	"math"
	"net"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
	"github.com/godbus/dbus/v5"
)

func TestRuntimeStatus(t *testing.T) {
	for _, tc := range []struct {
		name, load, active, sub, typ string
		want                         metrics.RuntimeStatus
	}{
		{"running", "loaded", "active", "running", "simple", metrics.Running},
		{"inactive", "loaded", "inactive", "dead", "simple", metrics.Stopped},
		{"failed", "loaded", "failed", "failed", "simple", metrics.Stopped},
		{"starting", "loaded", "activating", "start", "simple", metrics.Unknown},
		{"stopping", "loaded", "deactivating", "stop", "simple", metrics.Unknown},
		{"finished oneshot", "loaded", "active", "exited", "oneshot", metrics.Stopped},
		{"other active exited", "loaded", "active", "exited", "forking", metrics.Unknown},
		{"not found", "not-found", "inactive", "dead", "", metrics.Unknown},
	} {
		t.Run(tc.name, func(t *testing.T) {
			unit := props(map[string]any{"LoadState": tc.load, "ActiveState": tc.active, "SubState": tc.sub})
			service := props(map[string]any{"Type": tc.typ})
			if got := runtimeStatus(unit, service); got != tc.want {
				t.Fatalf("status = %s, want %s", got, tc.want)
			}
		})
	}
}

func TestCollectDistinguishesUnloadedUnitFromMissingUnitAndBusErrors(t *testing.T) {
	notLoaded := dbus.Error{Name: noSuchUnit}
	missing := errors.New("no unit file")
	denied := dbus.Error{Name: "org.freedesktop.DBus.Error.AccessDenied"}
	for _, tc := range []struct {
		name, fileState string
		lookup, fileErr error
		want            metrics.RuntimeStatus
		wantFileLookup  bool
	}{
		{"unloaded", "disabled", notLoaded, nil, metrics.Stopped, true},
		{"missing", "", notLoaded, missing, metrics.Unknown, true},
		{"access denied", "", denied, nil, metrics.Unknown, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			bus := &fakeBus{lookup: tc.lookup, fileState: tc.fileState, fileErr: tc.fileErr}
			collector := fixtureCollector(bus, "")
			got, status, err := collector.Collect(t.Context(), "game@instance.service")
			if status != tc.want || (err != nil) != (status == metrics.Unknown) || got.CPUUsage != nil || got.MemoryUsedBytes != nil ||
				bus.name != "game@instance.service" || bus.queriedFile != tc.wantFileLookup || bus.closed != 1 {
				t.Fatalf("result = %+v %s %v, bus = %+v", got, status, err, bus)
			}
		})
	}
}

func TestCollectNormalizesResourcesAndResetsCPUAcrossSourcesAndRuns(t *testing.T) {
	directory := t.TempDir()
	writeCounter(t, directory, "cpu.stat", "usage_usec 260000000\n")
	writeCounter(t, directory, "memory.stat", "file 300\ninactive_file 300\n")
	writeCounter(t, directory, "memory.current", "1000\n")
	bus := &fakeBus{unit: runningUnit(1), service: props(map[string]any{
		"ControlGroup": "/system.slice/game.service", "CPUUsageNSec": uint64(1_000_000_000), "MemoryCurrent": uint64(1100),
	})}
	collector := fixtureCollector(bus, directory)
	host := 100.0
	collector.hostTime = func(context.Context) (float64, error) { return host, nil }
	check := func(wantCPU *float64, wantRAM uint64) {
		t.Helper()
		got, state, err := collector.Collect(t.Context(), "game.service")
		if state != metrics.Running || err != nil || got.MemoryUsedBytes == nil || *got.MemoryUsedBytes != wantRAM ||
			(wantCPU == nil) != (got.CPUUsage == nil) || (wantCPU != nil && *got.CPUUsage != *wantCPU) {
			t.Fatalf("unexpected sample: %+v %s %v", got, state, err)
		}
	}
	check(nil, 800)
	host += 64
	bus.service["CPUUsageNSec"] = dbus.MakeVariant(uint64(2_000_000_000))
	expected := 1.5625
	check(&expected, 800)

	// The CPU source changes. The first fallback snapshot has no CPU percentage.
	host += 64
	bus.service["CPUUsageNSec"] = dbus.MakeVariant(uint64(math.MaxUint64))
	delete(bus.service, "MemoryCurrent")
	check(nil, 700)
	host += 64
	writeCounter(t, directory, "cpu.stat", "usage_usec 261000000\n")
	check(&expected, 700)

	// Restart even though the new process has higher counters, then simulate a reset.
	host += 64
	bus.unit = runningUnit(2)
	writeCounter(t, directory, "cpu.stat", "usage_usec 262000000\n")
	check(nil, 700)
	host += 64
	writeCounter(t, directory, "cpu.stat", "usage_usec 1000\n")
	check(nil, 700)
	host += 64
	writeCounter(t, directory, "cpu.stat", "usage_usec 1001000\n")
	check(&expected, 700)
}

func TestCollectResetsOnStopAndSuppressesInconsistentObservation(t *testing.T) {
	bus := &fakeBus{unit: runningUnit(1), service: props(map[string]any{"CPUUsageNSec": uint64(10)})}
	collector := fixtureCollector(bus, "")
	_, _, _ = collector.Collect(t.Context(), "game.service")
	bus.unit["ActiveState"] = dbus.MakeVariant("inactive")
	if got, status, err := collector.Collect(t.Context(), "game.service"); status != metrics.Stopped || err != nil || got.CPUUsage != nil || collector.previous != nil {
		t.Fatalf("stopped sample = %+v %s %v", got, status, err)
	}
	bus.unit = runningUnit(2)
	bus.final = runningUnit(3)
	bus.unitReads = 0
	if got, status, err := collector.Collect(t.Context(), "game.service"); status != metrics.Running || err != nil ||
		got.CPUUsage != nil || got.MemoryUsedBytes != nil || collector.previous != nil {
		t.Fatalf("inconsistent sample = %+v %s %v", got, status, err)
	}
	bus.final = nil
	if got, state, err := collector.Collect(t.Context(), "game.service"); state != metrics.Running || err != nil || got.CPUUsage != nil || collector.previous == nil {
		t.Fatalf("first stable sample = %+v %s %v", got, state, err)
	}
}

func TestCollectKeepsStateAndRAMOnPartialFailureAndRetriesFailedBus(t *testing.T) {
	directory := t.TempDir()
	writeCounter(t, directory, "memory.stat", "inactive_file 20\n")
	bus := &fakeBus{unit: runningUnit(1), service: props(map[string]any{
		"ControlGroup": "/system.slice/game.service", "MemoryCurrent": uint64(100), "CPUUsageNSec": uint64(1),
	})}
	collector := fixtureCollector(bus, directory)
	connects := 0
	collector.open = func(context.Context) (unitBus, error) {
		connects++
		if connects == 1 {
			return nil, errors.New("D-Bus unavailable")
		}
		return bus, nil
	}
	collector.hostTime = func(context.Context) (float64, error) { return 0, errors.New("host CPU unavailable") }
	if _, status, err := collector.Collect(t.Context(), "game.service"); status != metrics.Unknown || err == nil {
		t.Fatalf("failed bus = %s %v", status, err)
	}
	if got, status, err := collector.Collect(t.Context(), "game.service"); status != metrics.Running || err == nil ||
		got.CPUUsage != nil || got.MemoryUsedBytes == nil || *got.MemoryUsedBytes != 80 || bus.closed != 1 {
		t.Fatalf("partial sample = %+v %s %v", got, status, err)
	}
	bus.serviceErr = errors.New("service properties unavailable")
	if got, status, err := collector.Collect(t.Context(), "game.service"); status != metrics.Running || err == nil || got.MemoryUsedBytes != nil {
		t.Fatalf("unit state with missing accounting = %+v %s %v", got, status, err)
	}
}

func TestCpuPercentageRejectsInvalidDeltas(t *testing.T) {
	prior := cpuSample{usage: 1_000_000_000, host: 100}
	for _, now := range []cpuSample{
		{usage: 0, host: 101},
		{usage: 1_000_000_000, host: 100},
		{usage: 3_000_000_000, host: 101},
		{usage: 1_000_000_000, host: math.NaN()},
	} {
		if got := cpuPercentage(prior, now); got != nil {
			t.Fatalf("invalid sample produced %v", *got)
		}
	}
	if got := cpuPercentage(prior, cpuSample{usage: prior.usage, host: 101}); got == nil || *got != 0 {
		t.Fatalf("valid idle sample = %v", got)
	}
}

func TestWorkingSetNeverSynthesizesMissingValuesOrUnderflows(t *testing.T) {
	directory := t.TempDir()
	service := props(map[string]any{"MemoryCurrent": uint64(100)})
	if got := workingSet(service, directory); got != nil {
		t.Fatalf("missing inactive_file produced %v", *got)
	}
	writeCounter(t, directory, "memory.stat", "inactive_file 101\n")
	if got := workingSet(service, directory); got != nil {
		t.Fatalf("inconsistent memory produced %v", *got)
	}
	writeCounter(t, directory, "memory.stat", "inactive_file 100\n")
	if got := workingSet(service, directory); got == nil || *got != 0 {
		t.Fatalf("measured zero working set = %v", got)
	}
	if _, _, ok := serviceCPU(nil, directory); ok {
		t.Fatal("missing counters produced CPU")
	}
	if cgroupV2Directory("/system.slice/../other") != "" || cgroupV2Directory("/") != "" || cgroupV2Directory("relative") != "" {
		t.Fatal("accepted invalid cgroup path")
	}
}

func TestConnectBoundsHandshakeAndClosesTransport(t *testing.T) {
	socket := filepath.Join(t.TempDir(), "bus")
	listener, err := net.ListenUnix("unix", &net.UnixAddr{Name: socket, Net: "unix"})
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	if err := listener.SetDeadline(time.Now().Add(3 * time.Second)); err != nil {
		t.Fatal(err)
	}
	// The server accepts authentication bytes but never replies.
	peerResult := make(chan error, 1)
	go func() {
		peer, err := listener.AcceptUnix()
		if err == nil {
			defer peer.Close()
			peer.SetDeadline(time.Now().Add(3 * time.Second))
			_, err = io.ReadAll(peer)
		}
		peerResult <- err
	}()
	ctx, cancel := context.WithTimeout(t.Context(), 150*time.Millisecond)
	defer cancel()
	if bus, err := connect(ctx, socket); bus != nil || err == nil {
		t.Fatalf("stalled handshake = %v, %v", bus, err)
	}
	if err := <-peerResult; err != nil {
		t.Fatalf("transport was not closed: %v", err)
	}
}

type fakeBus struct {
	unit, final, service        map[string]dbus.Variant
	lookup, fileErr, serviceErr error
	fileState, name             string
	closed, unitReads           int
	queriedFile                 bool
}

func (b *fakeBus) findUnit(_ context.Context, name string) (dbus.ObjectPath, error) {
	b.name = name
	return "/test", b.lookup
}

func (b *fakeBus) unitFileState(context.Context, string) (string, error) {
	b.queriedFile = true
	return b.fileState, b.fileErr
}

func (b *fakeBus) properties(_ context.Context, _ dbus.ObjectPath, iface string) (map[string]dbus.Variant, error) {
	if iface == serviceIface {
		return b.service, b.serviceErr
	}
	b.unitReads++
	if b.unitReads%2 == 0 && b.final != nil {
		return b.final, nil
	}
	return b.unit, nil
}

func (b *fakeBus) close() { b.closed++ }

func fixtureCollector(bus *fakeBus, directory string) *Collector {
	return &Collector{
		open:     func(context.Context) (unitBus, error) { return bus, nil },
		hostTime: func(context.Context) (float64, error) { return 100, nil },
		group:    func(string) string { return directory },
	}
}

func props(input map[string]any) map[string]dbus.Variant {
	out := make(map[string]dbus.Variant, len(input))
	for name, value := range input {
		out[name] = dbus.MakeVariant(value)
	}
	return out
}

func runningUnit(run byte) map[string]dbus.Variant {
	id := make([]byte, 16)
	id[0] = run
	return props(map[string]any{"LoadState": "loaded", "ActiveState": "active", "SubState": "running", "InvocationID": id})
}

func writeCounter(t *testing.T, dir, name, data string) {
	t.Helper()
	if err := os.WriteFile(filepath.Join(dir, name), []byte(data), 0600); err != nil {
		t.Fatal(err)
	}
}
