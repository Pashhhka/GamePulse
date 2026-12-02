package systemd

import (
	"context"
	"fmt"
	"net"
	"os"
	"strconv"

	"github.com/godbus/dbus/v5"
)

const (
	systemBusSocket = "/run/dbus/system_bus_socket"
	systemdName     = "org.freedesktop.systemd1"
	managerPath     = dbus.ObjectPath("/org/freedesktop/systemd1")
	managerIface    = systemdName + ".Manager"
	unitIface       = systemdName + ".Unit"
	serviceIface    = systemdName + ".Service"
	noSuchUnit      = systemdName + ".NoSuchUnit"
)

type unitBus interface {
	findUnit(context.Context, string) (dbus.ObjectPath, error)
	unitFileState(context.Context, string) (string, error)
	properties(context.Context, dbus.ObjectPath, string) (map[string]dbus.Variant, error)
	close()
}

type connection struct {
	conn       *dbus.Conn
	stopCancel func() bool
}

func openSystemBus(ctx context.Context) (unitBus, error) {
	return connect(ctx, systemBusSocket)
}

func connect(ctx context.Context, socket string) (unitBus, error) {
	var dialer net.Dialer
	transport, err := dialer.DialContext(ctx, "unix", socket)
	if err != nil {
		return nil, fmt.Errorf("connect to system D-Bus: %w", err)
	}
	if deadline, ok := ctx.Deadline(); ok {
		if err := transport.SetDeadline(deadline); err != nil {
			transport.Close()
			return nil, err
		}
	}
	conn, err := dbus.NewConn(transport, dbus.WithContext(ctx))
	if err != nil {
		transport.Close()
		return nil, err
	}
	// Also close the socket directly so cancellation interrupts a blocked write or auth.
	bus := &connection{conn: conn, stopCancel: context.AfterFunc(ctx, func() { transport.Close() })}
	if err := conn.Auth([]dbus.Auth{dbus.AuthExternal(strconv.Itoa(os.Getuid()))}); err != nil {
		bus.close()
		return nil, fmt.Errorf("authenticate to system D-Bus: %w", err)
	}
	if err := conn.Hello(); err != nil {
		bus.close()
		return nil, fmt.Errorf("register with system D-Bus: %w", err)
	}
	return bus, nil
}

func (b *connection) close() {
	b.stopCancel()
	b.conn.Close()
}

func (b *connection) findUnit(ctx context.Context, name string) (dbus.ObjectPath, error) {
	var object dbus.ObjectPath
	err := b.conn.Object(systemdName, managerPath).
		CallWithContext(ctx, managerIface+".GetUnit", 0, name).Store(&object)
	return object, err
}

func (b *connection) unitFileState(ctx context.Context, name string) (string, error) {
	var state string
	err := b.conn.Object(systemdName, managerPath).
		CallWithContext(ctx, managerIface+".GetUnitFileState", 0, name).Store(&state)
	return state, err
}

func (b *connection) properties(ctx context.Context, path dbus.ObjectPath, iface string) (map[string]dbus.Variant, error) {
	var props map[string]dbus.Variant
	err := b.conn.Object(systemdName, path).
		CallWithContext(ctx, "org.freedesktop.DBus.Properties.GetAll", 0, iface).Store(&props)
	return props, err
}
