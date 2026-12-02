package host

import (
	"context"
	"errors"
	"testing"

	"github.com/shirou/gopsutil/v4/cpu"
	"github.com/shirou/gopsutil/v4/disk"
	"github.com/shirou/gopsutil/v4/mem"
)

func TestCollectUsesLinuxCountersAndKeepsPartialResult(t *testing.T) {
	calls := 0
	collector := &Collector{
		times: func(context.Context, bool) ([]cpu.TimesStat, error) {
			calls++
			return []cpu.TimesStat{{User: float64(10 * calls), Idle: float64(30 * calls), Guest: float64(5 * calls)}}, nil
		},
		memory: func(context.Context) (*mem.VirtualMemoryStat, error) {
			return &mem.VirtualMemoryStat{Total: 1000, Available: 600}, nil
		},
		disk: func(_ context.Context, path string) (*disk.UsageStat, error) {
			if path != "/" {
				t.Fatalf("unexpected disk: %s", path)
			}
			return nil, errors.New("fixture unavailable")
		},
	}
	initial, failures := collector.Collect(context.Background())
	if initial.CPUUsage != nil || initial.DiskUsedBytes != nil || len(failures) != 1 {
		t.Fatalf("expected partial first sample: %+v, %v", initial, failures)
	}
	next, _ := collector.Collect(context.Background())
	if *next.CPUUsage != 25 || *next.MemoryTotalBytes != 1000 || *next.MemoryUsedBytes != 400 {
		t.Fatalf("unexpected CPU or RAM: %+v", next)
	}
	if got := percentage(cpu.TimesStat{User: 2, Idle: 3}, cpu.TimesStat{User: 1, Idle: 4}); got != nil {
		t.Fatalf("CPU counter reset produced a value: %v", *got)
	}
}
