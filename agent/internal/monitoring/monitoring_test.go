package monitoring

import (
	"context"
	"io"
	"log/slog"
	"net/http"
	"testing"
	"testing/synctest"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/client"
	"github.com/Pashhhka/GamePulse/agent/internal/config"
	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
)

func TestMonitoringAppliesIntervalsCancelsCollectionAndResumes(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, cancel := context.WithCancel(t.Context())
		defer cancel()
		live := config.NewLive(ctx)
		sent := make(chan metrics.Packet, 10)
		collecting := make(chan struct{}, 1)
		finished := make(chan error, 1)
		go func() {
			finished <- run(ctx, live, func(_ context.Context, packet metrics.Packet) error {
				sent <- packet
				return nil
			}, func() collectFunc {
				return func(work context.Context, name string, p *metrics.Packet) {
					if name == "blocking" {
						collecting <- struct{}{}
						<-work.Done()
					}
					zero := uint64(0)
					p.Host.MemoryUsedBytes = &zero
				}
			}, quietLog())
		}()

		synctest.Wait()
		if len(sent) != 0 {
			t.Fatal("unconfirmed config produced a packet")
		}
		live.Apply(settings(1, 5, true, "first"))
		first, second := <-sent, <-sent
		if second.CollectedAt.Sub(first.CollectedAt) != 5*time.Second || *second.Host.MemoryUsedBytes != 0 {
			t.Fatalf("unexpected cadence or measurement: %+v, %+v", first, second)
		}
		live.Apply(settings(2, 7, true, "blocking"))
		<-collecting
		live.Apply(settings(3, 7, false, "blocking"))
		synctest.Wait()
		if len(sent) != 0 {
			t.Fatal("paused or canceled collection sent a packet")
		}
		live.Apply(settings(4, 7, true, "replacement"))
		next, last := <-sent, <-sent
		if next.ConfigVersion != 4 || last.CollectedAt.Sub(next.CollectedAt) != 7*time.Second {
			t.Fatalf("configuration did not change: %+v, %+v", next, last)
		}
		cancel()
		if err := <-finished; err != nil {
			t.Fatal(err)
		}
	})
}

func TestMonitoringBackoffUsesNewMeasurementsAndConflictRequestsRefresh(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, cancel := context.WithCancel(t.Context())
		defer cancel()
		live := config.NewLive(ctx)
		live.Apply(settings(1, 5, true, "first"))
		var packets []metrics.Packet
		finished := make(chan error, 1)
		go func() {
			finished <- run(ctx, live, func(_ context.Context, packet metrics.Packet) error {
				packets = append(packets, packet)
				switch len(packets) {
				case 1:
					return &client.HTTPError{Status: 429, RetryAfter: 8 * time.Second}
				case 2:
					return &client.HTTPError{Status: 409, Code: "CONFIG_VERSION_MISMATCH"}
				default:
					return &client.HTTPError{Status: http.StatusUnauthorized}
				}
			}, func() collectFunc { return func(context.Context, string, *metrics.Packet) {} }, quietLog())
		}()
		<-live.Refresh()
		synctest.Wait()
		if len(packets) != 2 || packets[1].CollectedAt.Sub(packets[0].CollectedAt) != 8*time.Second {
			t.Fatalf("expected two fresh packets with Retry-After: %+v", packets)
		}
		live.Apply(settings(2, 5, true, "updated"))
		if err := <-finished; err == nil {
			t.Fatal("revoked credentials did not stop monitoring")
		}
	})
}

func settings(version, interval int, enabled bool, name string) config.Config {
	return config.Config{Version: version, IntervalSeconds: interval, MonitoringEnabled: &enabled,
		GameType: "GENERIC", RuntimeType: "DOCKER", RuntimeConfig: map[string]string{"containerName": name}}
}

func quietLog() *slog.Logger { return slog.New(slog.NewTextHandler(io.Discard, nil)) }
