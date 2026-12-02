package docker

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
)

const (
	socket = "/var/run/docker.sock"
	// The collector uses stats one-shot as available in Engine API 1.41.
	minAPIMinor = 41
	maxAPIMinor = 53
)

type Collector struct {
	http        *http.Client
	version     string
	previousID  string
	previousCPU cpuStats
}

type cpuStats struct {
	CPU struct {
		Total uint64 `json:"total_usage"`
	} `json:"cpu_usage"`
	System uint64 `json:"system_cpu_usage"`
}

type memoryStats struct {
	Usage *uint64           `json:"usage"`
	Stats map[string]uint64 `json:"stats"`
}

func New() *Collector {
	dialer := &net.Dialer{Timeout: 2 * time.Second}
	transport := &http.Transport{
		DialContext: func(ctx context.Context, _, _ string) (net.Conn, error) {
			return dialer.DialContext(ctx, "unix", socket)
		},
		IdleConnTimeout: 30 * time.Second,
	}
	return &Collector{http: &http.Client{
		Transport: transport, Timeout: 4 * time.Second,
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}}
}

func (c *Collector) Collect(ctx context.Context, name string) (metrics.Runtime, metrics.RuntimeStatus, error) {
	if c.version == "" {
		if err := c.negotiate(ctx); err != nil {
			return metrics.Runtime{}, metrics.Unknown, err
		}
	}
	var container struct {
		ID    string `json:"Id"`
		Name  string `json:"Name"`
		State *struct {
			Running *bool `json:"Running"`
		} `json:"State"`
	}
	if err := c.get(ctx, c.version+"/containers/"+url.PathEscape(name)+"/json", &container); err != nil {
		c.version = ""
		c.previousID = ""
		return metrics.Runtime{}, metrics.Unknown, err
	}
	if container.ID == "" || container.Name != "/"+name || container.State == nil || container.State.Running == nil {
		c.previousID = ""
		return metrics.Runtime{}, metrics.Unknown, fmt.Errorf("Docker returned unexpected container identity or state")
	}
	if !*container.State.Running {
		c.previousID = ""
		return metrics.Runtime{}, metrics.Stopped, nil
	}

	var stats struct {
		CPU    cpuStats    `json:"cpu_stats"`
		Memory memoryStats `json:"memory_stats"`
	}
	path := c.version + "/containers/" + url.PathEscape(container.ID) + "/stats?stream=false&one-shot=true"
	if err := c.get(ctx, path, &stats); err != nil {
		c.version = ""
		c.previousID = ""
		return metrics.Runtime{}, metrics.Unknown, err
	}
	result := metrics.Runtime{MemoryUsedBytes: memoryUsed(stats.Memory)}
	if container.ID == c.previousID {
		result.CPUUsage = percentage(c.previousCPU, stats.CPU)
	}
	c.previousID, c.previousCPU = container.ID, stats.CPU
	return result, metrics.Running, nil
}

func (c *Collector) negotiate(ctx context.Context) error {
	var version struct {
		Max string `json:"ApiVersion"`
		Min string `json:"MinAPIVersion"`
	}
	if err := c.get(ctx, "/version", &version); err != nil {
		return err
	}
	chosen := min(apiMinor(version.Max), maxAPIMinor)
	if chosen < minAPIMinor || chosen < apiMinor(version.Min) {
		return fmt.Errorf("Docker Engine API version is unsupported")
	}
	c.version = "/v1." + strconv.Itoa(chosen)
	return nil
}

func apiMinor(version string) int {
	major, minor, found := strings.Cut(version, ".")
	if !found || major != "1" {
		return -1
	}
	number, err := strconv.Atoi(minor)
	if err != nil {
		return -1
	}
	return number
}

func (c *Collector) get(ctx context.Context, path string, out any) error {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, "http://docker"+path, nil)
	if err != nil {
		return err
	}
	resp, err := c.http.Do(req)
	if err != nil {
		return fmt.Errorf("Docker Engine unavailable: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("Docker Engine returned HTTP %d", resp.StatusCode)
	}
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(out); err != nil {
		return fmt.Errorf("Docker response could not be decoded: %w", err)
	}
	return nil
}

func percentage(previous, current cpuStats) *float64 {
	if previous.System == 0 || current.System <= previous.System || current.CPU.Total < previous.CPU.Total {
		return nil
	}
	busy := current.CPU.Total - previous.CPU.Total
	total := current.System - previous.System
	if busy > total {
		return nil
	}
	value := 100 * float64(busy) / float64(total)
	return &value
}

func memoryUsed(stats memoryStats) *uint64 {
	if stats.Usage == nil {
		return nil
	}
	used := *stats.Usage
	cache, ok := stats.Stats["total_inactive_file"]
	if !ok || cache >= used {
		cache = stats.Stats["inactive_file"]
	}
	if cache < used {
		used -= cache
	}
	if used > 1<<53 {
		return nil
	}
	return &used
}
