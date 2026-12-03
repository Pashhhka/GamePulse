package metrics

import "time"

type Host struct {
	CPUUsage         *float64 `json:"cpuUsage,omitempty"`
	MemoryUsedBytes  *uint64  `json:"memoryUsedBytes,omitempty"`
	MemoryTotalBytes *uint64  `json:"memoryTotalBytes,omitempty"`
	DiskUsedBytes    *uint64  `json:"diskUsedBytes,omitempty"`
	DiskTotalBytes   *uint64  `json:"diskTotalBytes,omitempty"`
}

type Runtime struct {
	CPUUsage        *float64 `json:"cpuUsage,omitempty"`
	MemoryUsedBytes *uint64  `json:"memoryUsedBytes,omitempty"`
}

type RuntimeStatus string

const (
	Running RuntimeStatus = "RUNNING"
	Stopped RuntimeStatus = "STOPPED"
	Unknown RuntimeStatus = "UNKNOWN"
)

type GameStatus string

const (
	GameNotApplicable GameStatus = "NOT_APPLICABLE"
	GameUnknown       GameStatus = "UNKNOWN"
	GameAvailable     GameStatus = "AVAILABLE"
	GameUnavailable   GameStatus = "UNAVAILABLE"
)

type Game struct {
	PlayersOnline *int32 `json:"playersOnline,omitempty"`
	PlayersMax    *int32 `json:"playersMax,omitempty"`
}

type Packet struct {
	ConfigVersion       int           `json:"configVersion"`
	CollectedAt         time.Time     `json:"collectedAt"`
	Host                Host          `json:"hostMetrics"`
	Runtime             Runtime       `json:"runtimeMetrics"`
	RuntimeStatus       RuntimeStatus `json:"runtimeStatus"`
	Game                *Game         `json:"gameMetrics,omitempty"`
	GameInterfaceStatus GameStatus    `json:"gameInterfaceStatus"`
}
