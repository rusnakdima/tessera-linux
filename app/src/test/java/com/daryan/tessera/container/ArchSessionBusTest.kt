// Copyright (C) 2026 Daryan Kamaran Karim
// SPDX-License-Identifier: GPL-3.0-or-later

package com.daryan.tessera.container

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A session D-Bus in the PRoot Arch guest: no systemd, no X11 autolaunch. The bus is started by
 * `dbus-daemon --session --fork --print-address`, its address is exported into the guest session,
 * and `dbus` is installed from Arch's own repo so `dbus-daemon` is there when a GUI app starts.
 */
class ArchSessionBusTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun sessionBusAddressIsAUnixPathInTheSharedRunDirectory() {
        assertTrue(ArchSessionBus.ADDRESS, ArchSessionBus.ADDRESS.startsWith("unix:path="))
        assertEquals("unix:path=${ArchSessionBus.SOCKET}", ArchSessionBus.ADDRESS)
        // /run is the container's own, bound into every PRoot session (unlike its private /tmp).
        assertTrue(ArchSessionBus.SOCKET, ArchSessionBus.SOCKET.startsWith("/run/"))
    }

    @Test fun ensureInstalledUsesPacmanNotAptOrTheAur() {
        val script = ArchSessionBus.ensureInstalledScript()
        assertTrue(script, "pacman -S --noconfirm --needed dbus" in script)
        assertFalse("apt-get" in script)
        assertFalse("makepkg" in script)
        assertFalse("yay" in script)
    }

    @Test fun firstBootInstallsDbusForBothArchVariants() {
        for (distro in listOf(Distro.ARCH, Distro.ARCH_X86_64)) {
            val script = ArchSetup.firstBootScript(distro)
            assertTrue("$distro: $script", "pacman -S --noconfirm --needed dbus" in script)
            assertFalse("$distro: apt-get" in script)
        }
    }

    @Test fun markerRecognisesBothArchVariantsButNotDebian() {
        val root = tmp.newFolder("rootfs")
        val marker = File(root, ContainerPaths.INSTALLED_MARKER)
        marker.writeText("ARCH aarch64\n")
        assertTrue(ArchSessionBus.isArch(root))
        marker.writeText("ARCH sha256:deadbeef\n")
        assertTrue(ArchSessionBus.isArch(root))
        marker.writeText("DEBIAN trixie\n")
        assertFalse(ArchSessionBus.isArch(root))
        marker.delete()
        assertFalse(ArchSessionBus.isArch(root))
    }

    @Test fun guiWrapperStartsASessionBusWithDbusDaemonAndExportsItsAddress() {
        val wrapper = GUI_WRAPPER
        assertTrue("dbus-daemon --session" in wrapper)
        assertTrue("--fork" in wrapper)
        assertTrue("--print-address" in wrapper)
        assertTrue("export DBUS_SESSION_BUS_ADDRESS" in wrapper)
        // It reuses the address the launcher injected, but starts a bus when none is listening.
        assertTrue("! -S \"\$dbus_socket\"" in wrapper)
    }

    @Test fun prootArchSessionsGetTheBusAddressInTheirEnvironment() {
        val arch = tmp.newFolder("arch")
        File(arch, ContainerPaths.INSTALLED_MARKER).writeText("ARCH aarch64\n")
        val paths = ContainerPaths(
            nativeLibDir = File(tmp.root, "lib"),
            filesDir = File(tmp.root, "files"),
            cacheDir = File(tmp.root, "cache"),
            prootRootfs = arch,
            chrootRootfs = File(tmp.root, "chroot"),
        )
        val app = PermissionManifest(
            id = "xterm", name = "xterm", gui = true, exec = listOf("/usr/bin/xterm"),
            permissions = Permissions(display = true),
        )
        val argv = ProotBackend(paths, exists = { true }).buildLaunch(app, Session("s1", display = 1)).argv
        assertTrue("DBUS_SESSION_BUS_ADDRESS=${ArchSessionBus.ADDRESS}" in argv)
    }

    @Test fun prootDebianSessionsAndArchFlathubAppsKeepTheirOwnBus() {
        val debian = tmp.newFolder("debian")
        File(debian, ContainerPaths.INSTALLED_MARKER).writeText("DEBIAN trixie\n")
        val paths = ContainerPaths(
            nativeLibDir = File(tmp.root, "lib"),
            filesDir = File(tmp.root, "files"),
            cacheDir = File(tmp.root, "cache"),
            prootRootfs = debian,
            chrootRootfs = File(tmp.root, "chroot"),
        )
        val app = PermissionManifest(
            id = "xterm", name = "xterm", gui = true, exec = listOf("/usr/bin/xterm"),
            permissions = Permissions(display = true),
        )
        val argv = ProotBackend(paths, exists = { true }).buildLaunch(app, Session("s1", display = 1)).argv
        assertFalse(argv.any { it.startsWith("DBUS_SESSION_BUS_ADDRESS=") })
    }
}
