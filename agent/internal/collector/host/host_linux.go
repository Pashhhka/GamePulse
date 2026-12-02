package host

import (
	"context"
	"fmt"
	"math"

	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
	"github.com/shirou/gopsutil/v4/cpu"
	"github.com/shirou/gopsutil/v4/disk"
	"github.com/shirou/gopsutil/v4/mem"
)

type Collector struct {
	times    func(context.Context, bool) ([]cpu.TimesStat, error)
	memory   func(context.Context) (*mem.VirtualMemoryStat, error)
	disk     func(context.Context, string) (*disk.UsageStat, error)
	previous *cpu.TimesStat
}

func New() *Collector {
	return &Collector{times: cpu.TimesWithContext, memory: mem.VirtualMemoryWithContext, disk: disk.UsageWithContext}
}

func (c *Collector) Collect(ctx context.Context) (metrics.Host, []error) {
	var result metrics.Host
	var failures []error

	times, err := c.times(ctx, false)
	switch {
	case err != nil:
		failures = append(failures, fmt.Errorf("host CPU: %w", err))
	case len(times) != 1:
		failures = append(failures, fmt.Errorf("host CPU: expected one aggregate counter"))
	default:
		if c.previous != nil {
			result.CPUUsage = percentage(*c.previous, times[0])
		}
		c.previous = &times[0]
	}

	ram, err := c.memory(ctx)
	switch {
	case err != nil:
		failures = append(failures, fmt.Errorf("host RAM: %w", err))
	case ram == nil || ram.Total == 0 || ram.Available > ram.Total || ram.Total > 1<<53:
		failures = append(failures, fmt.Errorf("host RAM: invalid counters"))
	default:
		used := ram.Total - ram.Available
		result.MemoryUsedBytes, result.MemoryTotalBytes = &used, &ram.Total
	}

	usage, err := c.disk(ctx, "/")
	switch {
	case err != nil:
		failures = append(failures, fmt.Errorf("host disk: %w", err))
	case usage == nil || usage.Total == 0 || usage.Used > usage.Total || usage.Total > 1<<53:
		failures = append(failures, fmt.Errorf("host disk: invalid counters"))
	default:
		result.DiskUsedBytes, result.DiskTotalBytes = &usage.Used, &usage.Total
	}
	return result, failures
}

func percentage(previous, current cpu.TimesStat) *float64 {
	busy := func(t cpu.TimesStat) float64 {
		// Linux already includes guest time in user and nice.
		return t.User + t.Nice + t.System + t.Irq + t.Softirq + t.Steal
	}
	busyDelta := busy(current) - busy(previous)
	idleDelta := (current.Idle + current.Iowait) - (previous.Idle + previous.Iowait)
	total := busyDelta + idleDelta
	if total <= 0 || busyDelta < 0 || idleDelta < 0 || math.IsNaN(total) || math.IsInf(total, 0) {
		return nil
	}
	value := 100 * (busyDelta / total)
	return &value
}
