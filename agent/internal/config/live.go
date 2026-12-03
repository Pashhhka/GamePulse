package config

import (
	"context"
	"sync"
)

// Live coordinates applied settings between the two independent loops.
type Live struct {
	parent context.Context
	mu     sync.Mutex
	config Config
	work   context.Context
	cancel context.CancelFunc

	changed chan struct{}
	refresh chan struct{}
}

func NewLive(ctx context.Context) *Live {
	return &Live{parent: ctx, changed: make(chan struct{}), refresh: make(chan struct{}, 1)}
}

func (l *Live) Snapshot() (Config, context.Context, <-chan struct{}) {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.config, l.work, l.changed
}

func (l *Live) Apply(c Config) {
	l.mu.Lock()
	defer l.mu.Unlock()
	if (c.GameType != "GENERIC" && c.GameType != "MINECRAFT") || !*c.MonitoringEnabled || (c.RuntimeType != "DOCKER" && c.RuntimeType != "SYSTEMD") {
		l.suspend()
		return
	}
	if l.work != nil && l.config.Version == c.Version {
		return
	}
	l.suspend()
	l.config = c
	l.work, l.cancel = context.WithCancel(l.parent)
	l.notify()
}

func (l *Live) Suspend() {
	l.mu.Lock()
	defer l.mu.Unlock()
	l.suspend()
}

func (l *Live) RequestRefresh(work context.Context) {
	l.mu.Lock()
	defer l.mu.Unlock()
	if l.work != work {
		return
	}
	l.suspend()
	select {
	case l.refresh <- struct{}{}:
	default:
	}
}

func (l *Live) Refresh() <-chan struct{} {
	return l.refresh
}

func (l *Live) suspend() {
	if l.work != nil {
		l.cancel()
		l.work = nil
		l.notify()
	}
}

func (l *Live) notify() {
	close(l.changed)
	l.changed = make(chan struct{})
}
