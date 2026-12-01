package config

import (
	"errors"
	"regexp"
	"time"
)

var (
	dockerName = regexp.MustCompile("^[a-zA-Z0-9][a-zA-Z0-9_.-]+$")
	unitName   = regexp.MustCompile("^[a-zA-Z0-9_.:-]+(@[a-zA-Z0-9_.:-]+)?[.]service$")
)

type Minecraft struct {
	Address     string `json:"address"`
	Port        int    `json:"port"`
	RCONEnabled bool   `json:"rconEnabled"`
	RCONPort    *int   `json:"rconPort"`
}

type Config struct {
	GameType          string            `json:"gameType"`
	Version           int               `json:"version"`
	IntervalSeconds   int               `json:"intervalSeconds"`
	MonitoringEnabled *bool             `json:"monitoringEnabled"`
	RuntimeType       string            `json:"runtimeType"`
	RuntimeConfig     map[string]string `json:"runtimeConfig"`
	GameConfig        *Minecraft        `json:"gameConfig"`
	UpdatedAt         time.Time         `json:"updatedAt"`
}

func (c Config) Validate() error {
	if c.Version < 1 || c.IntervalSeconds < 5 || c.IntervalSeconds > 60 ||
		c.MonitoringEnabled == nil || c.UpdatedAt.IsZero() || len(c.RuntimeConfig) != 1 {
		return errors.New("invalid configuration metadata")
	}
	switch c.RuntimeType {
	case "DOCKER":
		name := c.RuntimeConfig["containerName"]
		if len(name) > 255 || !dockerName.MatchString(name) {
			return errors.New("invalid Docker selector")
		}
	case "SYSTEMD":
		name := c.RuntimeConfig["unitName"]
		if len(name) > 255 || !unitName.MatchString(name) {
			return errors.New("invalid systemd selector")
		}
	default:
		return errors.New("invalid runtime type")
	}
	switch c.GameType {
	case "GENERIC":
		if c.GameConfig != nil {
			return errors.New("unexpected game settings")
		}
	case "MINECRAFT":
		g := c.GameConfig
		if g == nil || (g.Address != "127.0.0.1" && g.Address != "::1") ||
			!port(g.Port) || g.RCONEnabled != (g.RCONPort != nil) ||
			(g.RCONPort != nil && !port(*g.RCONPort)) {
			return errors.New("invalid Minecraft settings")
		}
	default:
		return errors.New("invalid game type")
	}
	return nil
}

func port(p int) bool { return p >= 1 && p <= 65535 }
