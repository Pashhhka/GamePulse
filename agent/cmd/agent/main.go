package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"io"
	"log/slog"
	"os"
	"os/signal"
	"syscall"

	"github.com/Pashhhka/GamePulse/agent/internal/client"
	"github.com/Pashhhka/GamePulse/agent/internal/config"
	"github.com/Pashhhka/GamePulse/agent/internal/control"
	"github.com/Pashhhka/GamePulse/agent/internal/enrollment"
	"github.com/Pashhhka/GamePulse/agent/internal/monitoring"
	"github.com/Pashhhka/GamePulse/agent/internal/state"
)

var version = "dev+unknown"

func main() {
	ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	code := execute(ctx, os.Args[1:], os.Stdin, os.Stdout, os.Stderr)
	cancel()
	os.Exit(code)
}

func run(args []string, stdout, stderr io.Writer) int {
	return execute(context.Background(), args, os.Stdin, stdout, stderr)
}

func execute(ctx context.Context, args []string, input *os.File, stdout, stderr io.Writer) int {
	if len(args) == 0 || (len(args) == 1 && (args[0] == "--help" || args[0] == "-h")) {
		fmt.Fprintln(stdout, "Usage: gamepulse-agent enroll|run [options], --version, --help")
		fmt.Fprintln(stdout, "Use enroll --help or run --help for options.")
		return 0
	}
	if len(args) == 1 && args[0] == "--version" {
		fmt.Fprintln(stdout, "gamepulse-agent "+version)
		return 0
	}
	command := args[0]
	if command != "enroll" && command != "run" {
		fmt.Fprintln(stderr, "unknown command; see --help")
		return 2
	}

	flags := flag.NewFlagSet(command, flag.ContinueOnError)
	flags.SetOutput(stderr)
	data := flags.String("data-dir", "", "private Linux directory for this agent instance (required)")
	debug := flags.Bool("debug", false, "show heartbeat diagnostics")
	var address string
	var localHTTP, tokenStdin, replace bool
	if command == "enroll" {
		flags.StringVar(&address, "backend", "", "Backend origin (required)")
		flags.BoolVar(&localHTTP, "allow-local-http", false, "allow HTTP only for a literal loopback origin")
		flags.BoolVar(&tokenStdin, "token-stdin", false, "read the enrollment token from redirected stdin")
		flags.BoolVar(&replace, "replace", false, "replace local credentials after Backend revocation")
	}
	if err := flags.Parse(args[1:]); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return 0
		}
		return 2
	}
	if flags.NArg() != 0 || *data == "" || (command == "enroll" && address == "") {
		fmt.Fprintln(stderr, "missing required option or unexpected argument; see command --help")
		return 2
	}
	level := slog.LevelInfo
	if *debug {
		level = slog.LevelDebug
	}
	log := slog.New(slog.NewTextHandler(stderr, &slog.HandlerOptions{Level: level}))
	directory, err := state.Open(*data)
	if err != nil {
		log.Error("cannot open agent data", "reason", err)
		return 1
	}
	defer directory.Close()
	log.Info("agent command started", "command", command)
	defer log.Info("agent command finished", "command", command)

	if command == "enroll" {
		err = enroll(ctx, directory, input, stderr, address, localHTTP, tokenStdin, replace, log)
	} else {
		err = runAgent(ctx, directory, log)
	}
	if err != nil {
		log.Error("agent command failed", "reason", err)
		return 1
	}
	return 0
}

func enroll(ctx context.Context, directory *state.Directory, input *os.File, prompt io.Writer, address string,
	localHTTP, tokenStdin, replace bool, log *slog.Logger) error {
	if _, err := directory.Load(); !errors.Is(err, os.ErrNotExist) && !replace {
		return errors.New("local state exists; use run, or revoke access and enroll with --replace")
	}
	backend, err := client.New(address, localHTTP)
	if err != nil {
		return err
	}
	machine, err := enrollment.MachineID()
	if err != nil {
		return err
	}
	token, err := enrollment.ReadToken(ctx, input, prompt, tokenStdin)
	if err != nil {
		return err
	}
	response, err := backend.Enroll(ctx, token, machine, version)
	if err != nil {
		return fmt.Errorf("%w; do not retry enrollment automatically", err)
	}
	s := state.State{Backend: address, LocalHTTP: localHTTP, AgentID: response.AgentID, Token: response.AgentToken}
	if response.Config.Validate() == nil {
		s.Config = &response.Config
	}
	if err := directory.Save(s); err != nil {
		return fmt.Errorf("cannot store issued credentials; revoke and issue a new enrollment token: %w", err)
	}
	log.Info("enrollment completed and credentials saved", "agentId", s.AgentID)
	if s.Config != nil {
		log.Info("initial configuration saved", "version", s.Config.Version)
	} else {
		log.Warn("initial configuration rejected; run will try to fetch it")
	}
	return nil
}

func runAgent(ctx context.Context, directory *state.Directory, log *slog.Logger) error {
	s, err := directory.Load()
	if err != nil {
		return err
	}
	backend, err := client.New(s.Backend, s.LocalHTTP)
	if err != nil {
		return err
	}
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	live := config.NewLive(ctx)
	result := make(chan error, 2)
	go func() { result <- control.Run(ctx, backend, directory, s, version, log, live) }()
	go func() { result <- monitoring.Run(ctx, live, backend, s.Token, log) }()
	first := <-result
	cancel()
	second := <-result
	if first != nil {
		return first
	}
	return second
}
