package enrollment

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"io"
	"os"
	"strings"
	"syscall"
	"unsafe"

	"github.com/Pashhhka/GamePulse/agent/internal/client"
)

func ReadToken(ctx context.Context, input *os.File, prompt io.Writer, tokenStdin bool) (string, error) {
	if !tokenStdin {
		fd := input.Fd()
		var original syscall.Termios
		if _, _, errno := syscall.Syscall(syscall.SYS_IOCTL, fd, syscall.TCGETS, uintptr(unsafe.Pointer(&original))); errno != 0 {
			return "", errors.New("enrollment requires a terminal or --token-stdin")
		}
		hidden := original
		hidden.Lflag &^= syscall.ECHO
		if _, _, errno := syscall.Syscall(syscall.SYS_IOCTL, fd, syscall.TCSETS, uintptr(unsafe.Pointer(&hidden))); errno != 0 {
			return "", errors.New("cannot hide terminal input")
		}
		defer syscall.Syscall(syscall.SYS_IOCTL, fd, syscall.TCSETS, uintptr(unsafe.Pointer(&original)))
		fmt.Fprint(prompt, "Enrollment token: ")
		defer fmt.Fprintln(prompt)
	}
	result := make(chan string, 1)
	go func() {
		value, _ := bufio.NewReader(io.LimitReader(input, 128)).ReadString('\n')
		result <- strings.TrimSpace(value)
	}()
	select {
	case <-ctx.Done():
		return "", errors.New("enrollment cancelled")
	case token := <-result:
		if !client.ValidToken(token) {
			return "", errors.New("invalid enrollment token format")
		}
		return token, nil
	}
}
