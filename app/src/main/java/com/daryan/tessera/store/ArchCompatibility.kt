// Copyright (C) 2026 Daryan Kamaran Karim
// SPDX-License-Identifier: GPL-3.0-or-later

package com.daryan.tessera.store

import com.daryan.tessera.BackendMode
import com.daryan.tessera.container.Distro
import com.daryan.tessera.container.isArch

/**
 * A Store badge for Arch in PRoot, from the capability envelope device-verified on 2026-11-29.
 * Only apps we actually have evidence about are classified; everything else gets no badge so the
 * Store never guesses. Debian, other engines and Flathub are deliberately out of scope.
 */
enum class ArchCompat(val label: String) {
    VERIFIED("Verified"),
    LIMITED("Limited"),
    INCOMPATIBLE("Incompatible"),
}

/** What the Store shows for one app: a category, a short reason, and whether install is refused. */
data class CompatibilityVerdict(
    val category: ArchCompat,
    val reason: String,
    /** Only known systemd units are hard-blocked; other incompatibilities warn and ask first. */
    val blocksInstall: Boolean = false,
)

/**
 * Data-driven classification of Store apps in Arch on PRoot. Pure: the same input always gives the
 * same verdict, which keeps the rules unit-testable and independent of Compose.
 */
object ArchCompatibility {
    const val README_ANCHOR =
        "https://github.com/daryan044/tessera-linux#arch-in-proot-what-works-and-what-doesnt"

    const val REASON_VERIFIED = "Verified working on Arch in PRoot"
    const val REASON_NO_JS = "Works, but has no JavaScript — JS-heavy sites won't load"
    const val REASON_BROWSER = "Multi-process browser — real pages will crash on Android (SELinux memfd)"
    const val REASON_SYSTEMD = "Needs systemd — PRoot has no systemd as PID 1"
    const val REASON_KERNEL = "Needs kernel features — PRoot is not a real kernel (no Docker, VMs or modules)"
    const val REASON_SETUID = "Needs real root or setuid — PRoot can't provide it"

    // Names and packages below are the ones checked on the Android 17 x86_64 AVD and written up in
    // README.md ("Arch in PRoot: what works and what doesn't"). A miss means "unknown", never a guess.
    private val VERIFIED_PKGS = setOf(
        "bash", "coreutils", "htop", "python3", "git", "curl", "gcc", "make",
        "vim", "nano", "yay", "yay-bin", "paru", "paru-bin",
    )
    private val LIMITED_PKGS = setOf("dillo")
    private val LIMITED_IDS = setOf("dillo.desktop")
    private val SYSTEMD_PKGS = setOf("systemd", "systemd-services")
    private val KERNEL_PKGS = setOf(
        "docker", "docker-engine", "docker-cli", "podman", "virtualbox", "qemu",
        "qemu-system-x86", "libvirt", "vmware",
    )
    private val SETUID_PKGS = setOf("sudo", "doas")

    private val BROWSER_NAME = Regex("(?i)(firefox|chromium|chrome|zen[- ]?browser|librewolf|waterfox|brave|vivaldi|opera|edge)")
    private val SYSTEMD_NAME = Regex("(?i)systemd")
    private val KERNEL_NAME = Regex("(?i)(docker|podman|virtualbox|qemu|libvirt|vmware)")

    /**
     * The badge for [app], or null when Arch in PRoot isn't active or nothing is known about it.
     * Flathub apps are excluded: their runtimes and launch path differ from the Arch catalogs, so
     * none of the device evidence applies to them directly.
     */
    fun classify(app: StoreApp, distro: Distro, mode: BackendMode): CompatibilityVerdict? {
        if (!distro.isArch || mode != BackendMode.PROOT || app.source == StoreSource.FLATHUB) return null
        val name = app.name
        return when {
            app.pkg in SYSTEMD_PKGS || SYSTEMD_NAME.containsMatchIn(name) ->
                CompatibilityVerdict(ArchCompat.INCOMPATIBLE, REASON_SYSTEMD, blocksInstall = true)

            BROWSER_NAME.containsMatchIn(name) || BROWSER_NAME.containsMatchIn(app.pkg) || BROWSER_NAME.containsMatchIn(app.id) ->
                CompatibilityVerdict(ArchCompat.INCOMPATIBLE, REASON_BROWSER)

            app.pkg in KERNEL_PKGS || KERNEL_NAME.containsMatchIn(name) ->
                CompatibilityVerdict(ArchCompat.INCOMPATIBLE, REASON_KERNEL)

            app.pkg in SETUID_PKGS ->
                CompatibilityVerdict(ArchCompat.INCOMPATIBLE, REASON_SETUID)

            app.pkg in LIMITED_PKGS || app.id in LIMITED_IDS || app.desktopId in LIMITED_IDS ->
                CompatibilityVerdict(ArchCompat.LIMITED, REASON_NO_JS)

            app.pkg in VERIFIED_PKGS ->
                CompatibilityVerdict(ArchCompat.VERIFIED, REASON_VERIFIED)

            else -> null
        }
    }

    /** The short capability envelope for the diagnostics panel, in working/limited/failed order. */
    fun capabilityLines(): List<String> = listOf(
        "Works: pacman, AUR source builds and pinned helpers, CLI tools, Dillo, X11 windows and session D-Bus.",
        "Limited: Dillo has no JavaScript, and some AUR builds with split debug subpackages still fail.",
        "Doesn't work: systemd services, system D-Bus, kernel features (Docker/VMs), setuid programs, and " +
            "multi-process Chromium/Gecko browsers — Android SELinux blocks the memfd shared memory their pages need.",
    )
}
