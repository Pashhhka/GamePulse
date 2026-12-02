package client

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/Pashhhka/GamePulse/agent/internal/config"
	"github.com/Pashhhka/GamePulse/agent/internal/metrics"
)

const responseLimit = 64 << 10

type Client struct {
	base string
	http *http.Client
}

type HTTPError struct {
	Status     int
	Code       string
	RetryAfter time.Duration
}

func (e *HTTPError) Error() string { return fmt.Sprintf("backend returned HTTP %d", e.Status) }

type Enrollment struct {
	AgentID    string        `json:"agentId"`
	AgentToken string        `json:"agentToken"`
	Config     config.Config `json:"config"`
}

type Heartbeat struct {
	AgentVersion         string `json:"agentVersion"`
	AppliedConfigVersion *int   `json:"appliedConfigVersion"`
	ConfigStatus         string `json:"configStatus,omitempty"`
}

type Control struct {
	DesiredConfigVersion int   `json:"desiredConfigVersion"`
	MonitoringEnabled    *bool `json:"monitoringEnabled"`
}

func New(address string, localHTTP bool) (*Client, error) {
	u, err := url.Parse(address)
	if err != nil || u.Hostname() == "" || u.Opaque != "" || u.User != nil || u.ForceQuery ||
		u.RawQuery != "" || u.Fragment != "" || u.RawPath != "" ||
		(u.Path != "" && u.Path != "/") || strings.Contains(u.Host, "%") {
		return nil, errors.New("invalid Backend URL: use an origin without a path, credentials, query or fragment")
	}
	loopback := u.Hostname() == "127.0.0.1" || u.Hostname() == "::1"
	if u.Scheme != "https" && !(u.Scheme == "http" && localHTTP && loopback) {
		return nil, errors.New("Backend URL requires HTTPS; local HTTP allows only literal loopback")
	}
	transport := http.DefaultTransport.(*http.Transport).Clone()
	if loopback {
		transport.Proxy = nil
	}
	return &Client{base: u.Scheme + "://" + u.Host, http: &http.Client{
		Timeout:       10 * time.Second,
		Transport:     transport,
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}}, nil
}

func ValidToken(token string) bool {
	bytes, err := base64.RawURLEncoding.Strict().DecodeString(token)
	return err == nil && len(bytes) == 32 && len(token) == 43
}

func (c *Client) Enroll(ctx context.Context, enrollmentToken, machineID, version string) (Enrollment, error) {
	var result Enrollment
	input := map[string]string{"enrollmentToken": enrollmentToken, "machineId": machineID, "agentVersion": version}
	err := c.call(ctx, http.MethodPost, "/agent/enroll", "", input, &result)
	return result, err
}

func (c *Client) Control(ctx context.Context, token string, input Heartbeat) (Control, error) {
	var result Control
	err := c.call(ctx, http.MethodPost, "/agent/control", token, input, &result)
	if err == nil && (result.DesiredConfigVersion < 1 || result.MonitoringEnabled == nil) {
		err = ErrResponse
	}
	return result, err
}

func (c *Client) Config(ctx context.Context, token string) (config.Config, error) {
	var result config.Config
	err := c.call(ctx, http.MethodGet, "/agent/config", token, nil, &result)
	return result, err
}

func (c *Client) SendMetrics(ctx context.Context, token string, packet metrics.Packet) error {
	var result struct {
		Accepted             bool `json:"accepted"`
		DesiredConfigVersion int  `json:"desiredConfigVersion"`
		MonitoringEnabled    bool `json:"monitoringEnabled"`
	}
	err := c.call(ctx, http.MethodPost, "/agent/metrics", token, packet, &result)
	if err == nil && (!result.Accepted || result.DesiredConfigVersion != packet.ConfigVersion || !result.MonitoringEnabled) {
		return ErrResponse
	}
	return err
}

var ErrNetwork = errors.New("Backend connection failed")
var ErrResponse = errors.New("invalid Backend response")

func (c *Client) call(ctx context.Context, method, route, token string, input, output any) error {
	var body io.Reader
	if input != nil {
		raw, err := json.Marshal(input)
		if err != nil {
			return errors.New("cannot encode Backend request")
		}
		body = bytes.NewReader(raw)
	}
	req, err := http.NewRequestWithContext(ctx, method, c.base+"/api/v1"+route, body)
	if err != nil {
		return errors.New("cannot prepare Backend request")
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	req.Header.Set("Accept", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	res, err := c.http.Do(req)
	if err != nil {
		return ErrNetwork
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		failure := &HTTPError{Status: res.StatusCode, RetryAfter: retryAfter(res.Header.Get("Retry-After"), time.Now())}
		if res.StatusCode == http.StatusConflict {
			var problem struct {
				Code string `json:"code"`
			}
			if json.NewDecoder(io.LimitReader(res.Body, responseLimit)).Decode(&problem) == nil {
				failure.Code = problem.Code
			}
		}
		return failure
	}
	raw, err := io.ReadAll(io.LimitReader(res.Body, responseLimit+1))
	if err != nil {
		return ErrNetwork
	}
	if len(raw) > responseLimit {
		return ErrResponse
	}
	decoder := json.NewDecoder(bytes.NewReader(raw))
	decoder.DisallowUnknownFields()
	if decoder.Decode(output) != nil || decoder.Decode(new(any)) != io.EOF {
		return ErrResponse
	}
	return nil
}

func retryAfter(value string, now time.Time) time.Duration {
	if seconds, err := strconv.Atoi(value); err == nil && seconds >= 0 {
		return time.Duration(min(seconds, 60)) * time.Second
	}
	if date, err := http.ParseTime(value); err == nil && date.After(now) {
		return min(date.Sub(now), time.Minute)
	}
	return 0
}
