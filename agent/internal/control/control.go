package control

import (
	"context"
	"errors"
	"log/slog"
	"math/rand/v2"
	"net/http"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/client"
	"github.com/Pashhhka/GamePulse/agent/internal/config"
	"github.com/Pashhhka/GamePulse/agent/internal/state"
)

const period = 15 * time.Second

func Run(ctx context.Context, backend *client.Client, directory *state.Directory, s state.State,
	version string, log *slog.Logger, live *config.Live) error {
	return run(ctx, backend, directory, s, version, log, live, waitContext)
}

func run(ctx context.Context, backend *client.Client, directory *state.Directory, s state.State,
	version string, log *slog.Logger, live *config.Live, wait func(context.Context, time.Duration) bool) error {
	heartbeat := client.Heartbeat{AgentVersion: version}
	if s.Config != nil {
		heartbeat.AppliedConfigVersion = &s.Config.Version
		heartbeat.ConfigStatus = "APPLIED"
	}
	fetchOnStart := true
	backoff := time.Second
	hadFailure := false
	for ctx.Err() == nil {
		control, err := backend.Control(ctx, s.Token, heartbeat)
		if err == nil {
			log.Debug("heartbeat accepted", "desiredVersion", control.DesiredConfigVersion, "monitoringEnabled", *control.MonitoringEnabled)
			if live != nil && (s.Config == nil || s.Config.Version != control.DesiredConfigVersion || !*control.MonitoringEnabled) {
				live.Suspend()
			}
			if fetchOnStart || s.Config == nil || s.Config.Version != control.DesiredConfigVersion ||
				heartbeat.ConfigStatus == "FAILED" {
				var failed bool
				failed, err = apply(ctx, backend, directory, &s, control.DesiredConfigVersion)
				if failed {
					heartbeat.ConfigStatus = "FAILED"
					log.Warn("configuration rejected; keeping last valid copy", "desiredVersion", control.DesiredConfigVersion)
				} else if err == nil {
					fetchOnStart = false
					heartbeat.AppliedConfigVersion = &s.Config.Version
					heartbeat.ConfigStatus = "APPLIED"
					log.Info("configuration active", "version", s.Config.Version)
				}
			}
			if live != nil && err == nil && heartbeat.ConfigStatus == "APPLIED" &&
				(*control.MonitoringEnabled || s.Config.Version > control.DesiredConfigVersion) {
				live.Apply(*s.Config)
			}
		}
		if ctx.Err() != nil {
			return nil
		}
		delay := period
		if err != nil {
			var failure *client.HTTPError
			if errors.As(err, &failure) && failure.Status == http.StatusUnauthorized {
				return errors.New("agent access was rejected; request a new enrollment token")
			}
			if errors.As(err, &failure) && failure.Status != http.StatusTooManyRequests && failure.Status < 500 {
				return err
			}
			if !hadFailure {
				log.Warn("Backend unavailable or response rejected", "reason", err)
			}
			hadFailure = true
			delay = min(time.Minute, backoff+rand.N(backoff/2+1))
			if failure != nil {
				delay = max(delay, failure.RetryAfter)
			}
			backoff = min(time.Minute, backoff*2)
		} else {
			if hadFailure {
				log.Info("Backend connection restored")
			}
			hadFailure = false
			backoff = time.Second
		}
		if live == nil {
			if !wait(ctx, delay) {
				return nil
			}
		} else {
			timer := time.NewTimer(delay)
			select {
			case <-ctx.Done():
				timer.Stop()
				return nil
			case <-live.Refresh():
				fetchOnStart = true
				timer.Stop()
			case <-timer.C:
			}
		}
	}
	return nil
}

func waitContext(ctx context.Context, delay time.Duration) bool {
	timer := time.NewTimer(delay)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return false
	case <-timer.C:
		return true
	}
}

func apply(ctx context.Context, backend *client.Client, directory *state.Directory, s *state.State,
	desired int) (bool, error) {
	fresh, err := backend.Config(ctx, s.Token)
	if errors.Is(err, client.ErrResponse) {
		return true, nil
	}
	if err != nil {
		return false, err
	}
	if fresh.Validate() != nil || fresh.Version < desired || (s.Config != nil && fresh.Version < s.Config.Version) {
		return true, nil
	}
	if s.Config != nil && fresh.Version == s.Config.Version {
		return false, nil
	}
	next := *s
	next.Config = &fresh
	if err := directory.Save(next); err != nil {
		return true, nil
	}
	*s = next
	return false, nil
}
