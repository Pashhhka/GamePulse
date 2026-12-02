package docker

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"

	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
)

func TestCollectUsesVersionedOneShotStatsAndResetsOnReplacement(t *testing.T) {
	var mode atomic.Int32
	var samples atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/version":
			fmt.Fprint(w, `{"ApiVersion":"1.54","MinAPIVersion":"1.44"}`)
		case "/v1.53/containers/test-container/json":
			id := "old"
			if mode.Load() == 1 {
				id = "replacement"
			}
			fmt.Fprintf(w, `{"Id":%q,"Name":"/test-container","State":{"Running":%t}}`, id, mode.Load() != 2)
		case "/v1.53/containers/old/stats", "/v1.53/containers/replacement/stats":
			if r.URL.Query().Get("stream") != "false" || r.URL.Query().Get("one-shot") != "true" {
				w.WriteHeader(http.StatusBadRequest)
				return
			}
			counter := samples.Add(1)
			fmt.Fprintf(w, `{"cpu_stats":{"cpu_usage":{"total_usage":%d},"system_cpu_usage":%d},"memory_stats":{"usage":500,"stats":{"inactive_file":100}}}`,
				counter*10, counter*200)
		default:
			w.WriteHeader(http.StatusNotFound)
		}
	}))
	defer srv.Close()
	collector := &Collector{http: &http.Client{Transport: transportFunc(func(req *http.Request) (*http.Response, error) {
		req.URL.Host = srv.Listener.Addr().String()
		return http.DefaultTransport.RoundTrip(req)
	})}}
	ctx := context.Background()
	initial, status, err := collector.Collect(ctx, "test-container")
	if err != nil || status != metrics.Running || initial.CPUUsage != nil || *initial.MemoryUsedBytes != 400 {
		t.Fatalf("first stats: %+v %s %v", initial, status, err)
	}
	next, _, err := collector.Collect(ctx, "test-container")
	if err != nil || next.CPUUsage == nil || *next.CPUUsage != 5 {
		t.Fatalf("expected 5%% of host CPUs: %+v %v", next, err)
	}
	mode.Store(1)
	replacement, _, err := collector.Collect(ctx, "test-container")
	if err != nil || replacement.CPUUsage != nil {
		t.Fatalf("replacement inherited CPU baseline: %+v %v", replacement, err)
	}
	mode.Store(2)
	stopped, status, err := collector.Collect(ctx, "test-container")
	if err != nil || status != metrics.Stopped || stopped.MemoryUsedBytes != nil {
		t.Fatalf("stopped container: %+v %s %v", stopped, status, err)
	}
	_, status, err = collector.Collect(ctx, "not-found")
	if err == nil || status != metrics.Unknown {
		t.Fatalf("missing container: %s %v", status, err)
	}
}

func TestMemoryNormalizesCgroupsAndPreservesUnavailable(t *testing.T) {
	usage := uint64(100)
	for _, key := range []string{"total_inactive_file", "inactive_file"} {
		if value := memoryUsed(memoryStats{Usage: &usage, Stats: map[string]uint64{key: 25}}); *value != 75 {
			t.Fatalf("%s: got %d", key, *value)
		}
	}
	if memoryUsed(memoryStats{}) != nil {
		t.Fatal("missing Docker memory should stay missing")
	}
}

type transportFunc func(*http.Request) (*http.Response, error)

func (f transportFunc) RoundTrip(req *http.Request) (*http.Response, error) { return f(req) }
