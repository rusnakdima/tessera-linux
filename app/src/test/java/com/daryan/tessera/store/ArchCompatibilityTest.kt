// Copyright (C) 2026 Daryan Kamaran Karim
// SPDX-License-Identifier: GPL-3.0-or-later

package com.daryan.tessera.store

import com.daryan.tessera.BackendMode
import com.daryan.tessera.container.Distro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Store badges are a pure function of the catalog entry and the active system. */
class ArchCompatibilityTest {
    private fun app(
        id: String = "arch:extra:something",
        pkg: String = "something",
        name: String = "Something",
        source: StoreSource = StoreSource.ARCH,
    ) = StoreApp(
        id = id, pkg = pkg, name = name, summary = "desc", description = "",
        categories = emptyList(), component = "extra", source = source,
    )

    private fun classify(
        a: StoreApp,
        distro: Distro = Distro.ARCH_X86_64,
        mode: BackendMode = BackendMode.PROOT,
    ) = ArchCompatibility.classify(a, distro, mode)

    @Test fun unknownAppsGetNoBadgeRatherThanAGuess() {
        assertNull(classify(app()))
        assertNull(classify(app(name = "Reflector", pkg = "reflector")))
    }

    @Test fun classificationOnlyAppliesToArchInProot() {
        val dillo = app(id = "arch:extra:dillo", pkg = "dillo", name = "Dillo")
        assertNull(classify(dillo, Distro.DEBIAN))
        assertNull(classify(dillo, Distro.ARCH, BackendMode.CHROOT))
        assertNull(classify(dillo, Distro.ARCH_X86_64, BackendMode.DROIDSPACES))
        assertTrue(classify(dillo, Distro.ARCH)?.category == ArchCompat.LIMITED)
    }

    @Test fun flathubAppsAreNeverClassified() {
        assertNull(classify(app(id = "org.mozilla.firefox", pkg = "org.mozilla.firefox", name = "Firefox", source = StoreSource.FLATHUB)))
        assertNull(classify(app(id = "org.example.Tool", pkg = "org.example.Tool", name = "Tool", source = StoreSource.FLATHUB)))
    }

    @Test fun cliToolsAndPrebuiltHelpersAreVerified() {
        listOf("bash", "htop", "python3", "git", "curl", "gcc", "make", "yay", "yay-bin", "paru", "paru-bin").forEach { pkg ->
            val verdict = classify(app(pkg = pkg, name = pkg))
            assertEquals(pkg, ArchCompat.VERIFIED, verdict?.category)
            assertTrue(verdict!!.reason.contains("Verified"))
            assertFalse(verdict.blocksInstall)
        }
    }

    @Test fun dilloIsLimitedBecauseItHasNoJavaScript() {
        val verdict = classify(app(id = "arch:extra:dillo", pkg = "dillo", name = "Dillo"))!!
        assertEquals(ArchCompat.LIMITED, verdict.category)
        assertEquals("Works, but has no JavaScript — JS-heavy sites won't load", verdict.reason)
        assertFalse(verdict.blocksInstall)
    }

    @Test fun multiProcessBrowsersAreIncompatibleByNamePattern() {
        listOf("Firefox", "Firefox ESR", "Chromium", "Zen Browser", "Librewolf", "Google Chrome").forEach { name ->
            val verdict = classify(app(pkg = name.lowercase().replace(' ', '-'), name = name, source = StoreSource.AUR))!!
            assertEquals(name, ArchCompat.INCOMPATIBLE, verdict.category)
            assertEquals("Multi-process browser — real pages will crash on Android (SELinux memfd)", verdict.reason)
            // A browser install is a guess by the user, so warn and confirm rather than hard-block.
            assertFalse(verdict.blocksInstall)
        }
    }

    @Test fun systemdNeedsAreHardBlocked() {
        val pkg = classify(app(pkg = "systemd", name = "systemd"))
        assertEquals(ArchCompat.INCOMPATIBLE, pkg?.category)
        assertEquals("Needs systemd — PRoot has no systemd as PID 1", pkg!!.reason)
        assertTrue(pkg.blocksInstall)

        val byName = classify(app(pkg = "foo-service", name = "Foo systemd service", source = StoreSource.AUR))
        assertEquals(ArchCompat.INCOMPATIBLE, byName?.category)
        assertEquals("Needs systemd — PRoot has no systemd as PID 1", byName!!.reason)
        assertTrue(byName.blocksInstall)
    }

    @Test fun kernelAndSetuidProgramsAreIncompatibleWithTheirOwnReasons() {
        listOf("docker", "docker-engine", "podman", "virtualbox", "qemu", "libvirt").forEach { pkg ->
            val verdict = classify(app(pkg = pkg, name = pkg))!!
            assertEquals(pkg, ArchCompat.INCOMPATIBLE, verdict.category)
            assertEquals("Needs kernel features — PRoot is not a real kernel (no Docker, VMs or modules)", verdict.reason)
            assertFalse(verdict.blocksInstall)
        }
        val sudo = classify(app(pkg = "sudo", name = "sudo"))!!
        assertEquals(ArchCompat.INCOMPATIBLE, sudo.category)
        assertEquals("Needs real root or setuid — PRoot can't provide it", sudo.reason)
        assertFalse(sudo.blocksInstall)
    }

    @Test fun browserRuleWinsOverTheVerifiedHelperList() {
        // AUR helpers are fine, but a name saying "firefox" is not: the crash is at runtime.
        val verdict = classify(app(pkg = "yay", name = "Firefox helper"))!!
        assertEquals(ArchCompat.INCOMPATIBLE, verdict.category)
    }

    @Test fun diagnosticsCoverTheVerifiedEnvelopeAndItsLimits() {
        val lines = ArchCompatibility.capabilityLines()
        assertTrue(lines.any { "pacman" in it && "AUR" in it })
        assertTrue(lines.any { "JavaScript" in it })
        assertTrue(lines.any { "systemd" in it })
        assertTrue(lines.any { "memfd" in it })
        assertTrue("The guide link must point at the README section", ArchCompatibility.README_ANCHOR.endsWith("#arch-in-proot-what-works-and-what-doesnt"))
    }
}
