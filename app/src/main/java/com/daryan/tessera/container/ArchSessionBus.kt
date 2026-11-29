// Copyright (C) 2026 Daryan Kamaran Karim
// SPDX-License-Identifier: GPL-3.0-or-later

package com.daryan.tessera.container

import java.io.File

/**
 * A session D-Bus for Tessera's PRoot Arch guest (both Arch Linux ARM and x86_64). There is no
 * systemd in PRoot, so nothing starts a user bus for us: GUI toolkits that only speak D-Bus
 * (portal settings, notifications, MPRIS, AT-SPI) and apps that call `dbus-launch` would fail.
 *
 * A user bus needs no systemd — `dbus-daemon --session --fork --print-address` starts one — so
 * Tessera installs `dbus` from Arch's own repos and starts the daemon in the guest. The socket
 * lives in the container's [SOCKET] under /run: unlike /tmp, /run is the rootfs's own directory,
 * bound into every PRoot session, so one bus serves the whole active Arch container and every
 * session sees the same [ADDRESS]. The launch environment carries that address ([guestEnv] via
 * [ProotBackend]), and [GUI_WRAPPER] starts the daemon on first use when no bus is listening yet.
 */
object ArchSessionBus {
    /** Guest path of the session bus socket, in the container's shared /run. */
    const val SOCKET = "/run/tessera-session-bus"
    /** What goes into `DBUS_SESSION_BUS_ADDRESS`; [SOCKET] as a D-Bus address. */
    const val ADDRESS = "unix:path=$SOCKET"

    /**
     * The "ensure session bus" part: install `dbus` from Arch's repo when `dbus-daemon` is missing,
     * so the bus can be started at first use. `pacman -S --needed` is a no-op when it is already
     * there, and touches nothing on Debian (callers gate on [isArch]). Called from Arch first boot;
     * Setup's GUI-helper install already brings `dbus` for systems installed before this. No AUR,
     * makepkg or fakeroot is involved.
     */
    fun ensureInstalledScript(): String = """
        command -v dbus-daemon >/dev/null 2>&1 || pacman -S --noconfirm --needed dbus
    """.trimIndent()

    /** Whether the PRoot rootfs at [root] is one of the two Arch variants (from its install marker). */
    fun isArch(root: File): Boolean =
        runCatching { File(root, ContainerPaths.INSTALLED_MARKER).readText().trimStart().startsWith("ARCH") }
            .getOrDefault(false)
}
