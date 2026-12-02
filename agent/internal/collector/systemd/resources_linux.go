package systemd

import (
	"bytes"
	"context"
	"errors"
	"math"
	"os"
	"path/filepath"
	"strconv"
	"syscall"

	"github.com/godbus/dbus/v5"
	"github.com/shirou/gopsutil/v4/cpu"
)

const cgroupRoot = "/sys/fs/cgroup"
const cgroup2Magic = 0x63677270

func cgroupV2Directory(group string) string {
	if !filepath.IsAbs(group) || group != filepath.Clean(group) || group == "/" {
		return ""
	}
	var fs syscall.Statfs_t
	if syscall.Statfs(cgroupRoot, &fs) != nil || fs.Type != cgroup2Magic {
		return ""
	}
	return filepath.Join(cgroupRoot, group)
}

func serviceCPU(service map[string]dbus.Variant, directory string) (uint64, string, bool) {
	if value, ok := property[uint64](service, "CPUUsageNSec"); ok && value != math.MaxUint64 {
		return value, "CPUUsageNSec", true
	}
	value, ok := readCounter(directory, "cpu.stat", "usage_usec")
	if !ok || value > math.MaxUint64/1000 {
		return 0, "", false
	}
	return value * 1000, "usage_usec", true
}

func workingSet(service map[string]dbus.Variant, directory string) *uint64 {
	value, ok := property[uint64](service, "MemoryCurrent")
	if !ok || value == math.MaxUint64 {
		value, ok = readCounter(directory, "memory.current", "")
	}
	cache, found := readCounter(directory, "memory.stat", "inactive_file")
	if !ok || !found || cache > value || value-cache > 1<<53 {
		return nil
	}
	used := value - cache
	return &used
}

func readCounter(directory, name, key string) (uint64, bool) {
	if directory == "" {
		return 0, false
	}
	raw, err := os.ReadFile(filepath.Join(directory, name))
	if err != nil {
		return 0, false
	}
	if key == "" {
		value, err := strconv.ParseUint(string(bytes.TrimSpace(raw)), 10, 64)
		return value, err == nil
	}
	for line := range bytes.SplitSeq(raw, []byte{'\n'}) {
		fields := bytes.Fields(line)
		if len(fields) == 2 && string(fields[0]) == key {
			value, err := strconv.ParseUint(string(fields[1]), 10, 64)
			return value, err == nil
		}
	}
	return 0, false
}

func hostCPUTime(ctx context.Context) (float64, error) {
	times, err := cpu.TimesWithContext(ctx, false)
	if err != nil {
		return 0, err
	}
	if len(times) != 1 {
		return 0, errors.New("expected one aggregate CPU counter")
	}
	t := times[0]
	// Linux already includes guest and guest_nice in user and nice.
	return t.User + t.Nice + t.System + t.Idle + t.Iowait + t.Irq + t.Softirq + t.Steal, nil
}

func cpuPercentage(previous, current cpuSample) *float64 {
	if previous.run != current.run || previous.group != current.group ||
		previous.from != current.from || current.usage < previous.usage {
		return nil
	}
	elapsed := (current.host - previous.host) * 1e9
	if elapsed <= 0 || math.IsNaN(elapsed) || math.IsInf(elapsed, 0) {
		return nil
	}
	value := 100 * float64(current.usage-previous.usage) / elapsed
	if value > 100 {
		return nil
	}
	return &value
}
