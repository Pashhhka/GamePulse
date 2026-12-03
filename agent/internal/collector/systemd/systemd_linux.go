package systemd

import (
	"context"
	"errors"
	"fmt"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
	"github.com/godbus/dbus/v5"
)

const collectionTimeout = 4 * time.Second

type Collector struct {
	open     func(context.Context) (unitBus, error)
	hostTime func(context.Context) (float64, error)
	group    func(string) string
	previous *cpuSample
}

type invocation struct {
	id    [16]byte
	start uint64
}

type cpuSample struct {
	run   invocation
	group string
	from  string
	usage uint64
	host  float64
}

func New() *Collector {
	return &Collector{open: openSystemBus, hostTime: hostCPUTime, group: cgroupV2Directory}
}

func (c *Collector) Collect(ctx context.Context, name string) (metrics.Runtime, metrics.RuntimeStatus, error) {
	// Each poll owns its connection. A failed connection is retried on the next poll.
	ctx, cancel := context.WithTimeout(ctx, collectionTimeout)
	defer cancel()
	bus, err := c.open(ctx)
	if err != nil {
		return c.unavailable(metrics.Unknown, err)
	}
	defer bus.close()

	path, err := bus.findUnit(ctx, name)
	if err != nil {
		var remote dbus.Error
		var remotePointer *dbus.Error
		if (errors.As(err, &remote) && remote.Name == noSuchUnit) ||
			(errors.As(err, &remotePointer) && remotePointer.Name == noSuchUnit) {
			if state, fileErr := bus.unitFileState(ctx, name); fileErr == nil && state != "" && state != "bad" {
				return c.unavailable(metrics.Stopped, nil)
			}
		}
		return c.unavailable(metrics.Unknown, fmt.Errorf("read systemd unit: %w", err))
	}
	unit, err := bus.properties(ctx, path, unitIface)
	if err != nil {
		return c.unavailable(metrics.Unknown, fmt.Errorf("read systemd state: %w", err))
	}
	status := runtimeStatus(unit, nil)
	if status == metrics.Stopped {
		return c.unavailable(status, nil)
	}
	active, _ := property[string](unit, "ActiveState")
	if active != "active" {
		return c.unavailable(status, nil)
	}
	service, err := bus.properties(ctx, path, serviceIface)
	if err != nil {
		return c.unavailable(status, fmt.Errorf("read systemd service properties: %w", err))
	}
	status = runtimeStatus(unit, service)
	if status != metrics.Running {
		return c.unavailable(status, nil)
	}

	run := serviceInvocation(unit, service)
	group, _ := property[string](service, "ControlGroup")
	directory := c.group(group)
	ram := workingSet(service, directory)
	sample, cpuErr := c.sampleCPU(ctx, service, directory, group, run)

	finalUnit, err := bus.properties(ctx, path, unitIface)
	if err != nil {
		return c.unavailable(metrics.Unknown, fmt.Errorf("recheck systemd state: %w", err))
	}
	finalService := service
	if run.id == ([16]byte{}) {
		finalService, err = bus.properties(ctx, path, serviceIface)
		if err != nil {
			return c.unavailable(metrics.Unknown, fmt.Errorf("recheck systemd service properties: %w", err))
		}
	}
	finalStatus := runtimeStatus(finalUnit, finalService)
	if finalStatus != metrics.Running || run != serviceInvocation(finalUnit, finalService) {
		return c.unavailable(finalStatus, nil)
	}
	var cpuUsage *float64
	if c.previous != nil && sample != nil {
		cpuUsage = cpuPercentage(*c.previous, *sample)
	}
	c.previous = sample
	return metrics.Runtime{CPUUsage: cpuUsage, MemoryUsedBytes: ram}, finalStatus, cpuErr
}

func (c *Collector) unavailable(status metrics.RuntimeStatus, err error) (metrics.Runtime, metrics.RuntimeStatus, error) {
	c.previous = nil
	return metrics.Runtime{}, status, err
}

func runtimeStatus(unit, service map[string]dbus.Variant) metrics.RuntimeStatus {
	load, _ := property[string](unit, "LoadState")
	active, _ := property[string](unit, "ActiveState")
	sub, _ := property[string](unit, "SubState")
	typ, _ := property[string](service, "Type")
	if load != "loaded" {
		return metrics.Unknown
	}
	switch {
	case active == "inactive" || active == "failed":
		return metrics.Stopped
	case active == "active" && sub == "exited" && typ == "oneshot":
		return metrics.Stopped
	case active == "active" && sub == "running":
		return metrics.Running
	default:
		return metrics.Unknown
	}
}

func serviceInvocation(unit, service map[string]dbus.Variant) invocation {
	id, _ := property[[]byte](unit, "InvocationID")
	if len(id) == 16 {
		key := [16]byte(id)
		if key != ([16]byte{}) {
			return invocation{id: key}
		}
	}
	start, _ := property[uint64](service, "ExecMainStartTimestampMonotonic")
	return invocation{start: start}
}

func (c *Collector) sampleCPU(ctx context.Context, service map[string]dbus.Variant, directory, group string,
	run invocation) (*cpuSample, error) {
	usage, source, ok := serviceCPU(service, directory)
	if !ok || run == (invocation{}) {
		return nil, nil
	}
	total, err := c.hostTime(ctx)
	if err != nil {
		return nil, fmt.Errorf("read systemd CPU denominator: %w", err)
	}
	return &cpuSample{run: run, group: group, from: source, usage: usage, host: total}, nil
}

func property[T any](props map[string]dbus.Variant, name string) (T, bool) {
	value, ok := props[name].Value().(T)
	return value, ok
}
