package state

import (
	"encoding/json"
	"errors"
	"io"
	"os"
	"path/filepath"
	"regexp"
	"syscall"

	"github.com/Pashhhka/GamePulse/agent/internal/client"
	"github.com/Pashhhka/GamePulse/agent/internal/config"
)

var uuid = regexp.MustCompile("^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
var windowsMount = regexp.MustCompile("^/mnt/[a-zA-Z](/|$)")

type State struct {
	Backend   string         `json:"backend"`
	LocalHTTP bool           `json:"localHTTP"`
	AgentID   string         `json:"agentId"`
	Token     string         `json:"token"`
	Config    *config.Config `json:"config"`
}

type Directory struct {
	path string
	lock *os.File
}

func Open(path string) (*Directory, error) {
	abs, err := filepath.Abs(path)
	if err != nil || windowsMount.MatchString(abs) {
		return nil, errors.New("data directory must be on the Linux filesystem")
	}
	if err = os.MkdirAll(abs, 0700); err != nil {
		return nil, err
	}
	resolved, err := filepath.EvalSymlinks(abs)
	if err != nil || windowsMount.MatchString(resolved) {
		return nil, errors.New("data directory must be on the Linux filesystem")
	}
	info, err := os.Lstat(resolved)
	if err != nil || !info.IsDir() || info.Mode().Perm() != 0700 {
		return nil, errors.New("data directory must have mode 0700")
	}
	lock, err := os.OpenFile(filepath.Join(resolved, ".lock"), os.O_CREATE|os.O_RDWR|syscall.O_NOFOLLOW|syscall.O_NONBLOCK, 0600)
	if err != nil {
		return nil, err
	}
	info, err = lock.Stat()
	if err != nil || !info.Mode().IsRegular() || info.Mode().Perm() != 0600 {
		lock.Close()
		return nil, errors.New("invalid data directory lock")
	}
	if err = syscall.Flock(int(lock.Fd()), syscall.LOCK_EX|syscall.LOCK_NB); err != nil {
		lock.Close()
		return nil, errors.New("data directory is already in use")
	}
	return &Directory{path: resolved, lock: lock}, nil
}

func (d *Directory) Close() error { return d.lock.Close() }

func (d *Directory) Load() (State, error) {
	var result State
	file, err := os.OpenFile(filepath.Join(d.path, "state.json"), os.O_RDONLY|syscall.O_NOFOLLOW|syscall.O_NONBLOCK, 0)
	if err != nil {
		return result, err
	}
	defer file.Close()
	info, err := file.Stat()
	if err != nil || !info.Mode().IsRegular() || info.Mode().Perm() != 0600 || info.Size() > 64<<10 {
		return result, errors.New("invalid state file or permissions")
	}
	decoder := json.NewDecoder(io.LimitReader(file, 64<<10))
	decoder.DisallowUnknownFields()
	// Retired settings are accepted only in existing local state files.
	type cachedGame struct {
		config.Minecraft
		LegacyRCONEnabled json.RawMessage `json:"rconEnabled"`
		LegacyRCONPort    json.RawMessage `json:"rconPort"`
	}
	type cachedConfig struct {
		config.Config
		Game *cachedGame `json:"gameConfig"`
	}
	cached := struct {
		*State
		Config *cachedConfig `json:"config"`
	}{State: &result}
	if decoder.Decode(&cached) != nil || decoder.Decode(new(any)) != io.EOF {
		return State{}, errors.New("invalid local agent state")
	}
	if cached.Config != nil {
		result.Config = &cached.Config.Config
		if cached.Config.Game != nil {
			result.Config.GameConfig = &cached.Config.Game.Minecraft
		}
	}
	if err := validate(result); err != nil {
		return State{}, err
	}
	return result, nil
}

func (d *Directory) Save(s State) error {
	if err := validate(s); err != nil {
		return err
	}
	file, err := os.CreateTemp(d.path, ".state-*")
	if err != nil {
		return err
	}
	defer os.Remove(file.Name())
	defer file.Close()
	if err := json.NewEncoder(file).Encode(s); err != nil {
		return err
	}
	if err := file.Sync(); err != nil {
		return err
	}
	if err := file.Close(); err != nil {
		return err
	}
	if err := os.Rename(file.Name(), filepath.Join(d.path, "state.json")); err != nil {
		return err
	}
	dir, err := os.Open(d.path)
	if err != nil {
		return err
	}
	defer dir.Close()
	return dir.Sync()
}

func validate(s State) error {
	if !uuid.MatchString(s.AgentID) || !client.ValidToken(s.Token) {
		return errors.New("invalid local agent credentials")
	}
	if _, err := client.New(s.Backend, s.LocalHTTP); err != nil {
		return err
	}
	if s.Config != nil {
		return s.Config.Validate()
	}
	return nil
}
