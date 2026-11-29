// Copyright (C) 2026 Daryan Kamaran Karim
// SPDX-License-Identifier: GPL-3.0-or-later

package com.daryan.tessera.store

import com.daryan.tessera.container.Distro
import com.daryan.tessera.container.isArch
import com.daryan.tessera.container.shellQuote

/**
 * How one package manager runs a [QueueJob] and reads its output. [InstallQueue] picks the
 * implementation for the container's [Distro], so no apt command is ever emitted on Arch.
 */
interface PackageScript {
    /** The shell script that runs [job] as root. */
    fun script(job: QueueJob): String

    /**
     * Progress and a short message for one line of output, or null if it says nothing new.
     * The progress is 0..1 when the tool reports one. An implementation may keep the little
     * state its lines need: [InstallQueue] runs one job at a time, so lines arrive in order.
     */
    fun parseProgress(line: String): Pair<Float?, String>?

    /** Why a job that ended with [code] failed, from its last [lines] of output. */
    fun failure(lines: List<String>, code: Int): String

    companion object {
        /** The scripts [distro]'s package manager needs: pacman for both Arch variants. */
        fun forDistro(distro: Distro): PackageScript = if (distro.isArch) PacmanScript else AptScript
    }
}

/**
 * Debian's apt, as [InstallQueue] has always run it: two phases with machine-readable progress,
 * and Debian 13's sources at a low priority for derivatives that dropped what Tessera needs.
 */
object AptScript : PackageScript {
    /** The last phase of the job being parsed; a job always starts with a phase marker. */
    private val progress = AptProgress()

    @Synchronized
    override fun parseProgress(line: String): Pair<Float?, String>? = progress.feed(line)

    override fun failure(lines: List<String>, code: Int): String =
        lines.lastOrNull { it.startsWith("E:") }
            ?: lines.lastOrNull { "error: " in it }?.let { it.substring(it.indexOf("error: ")) }
            ?: lines.lastOrNull()
            ?: "apt failed ($code)"

    /** apt in two phases with machine-readable progress; markers tell [AptProgress] which. */
    override fun script(job: QueueJob): String {
        val opts = "-o APT::Status-Fd=1 -o Dpkg::Use-Pty=0 -o Dpkg::Progress-Fancy=0"
        val install = job.action == QueueAction.INSTALL
        val pick = install && (job.optional.isNotEmpty() || job.fallback || job.packages.any { '|' in it })
        val pkgs = if (pick) "\$pkgs" else job.packages.joinToString(" ")
        fun list(l: List<String>) = l.joinToString(" ") { shellQuote(it) }
        // A package the lists can install: a candidate, not just a name something refers to
        // (apt-cache show succeeds for those; Kali's libfuse2 is one).
        val helpers = if (!pick) "" else
            "has() { LC_ALL=C apt-cache policy \"\$1\" 2>/dev/null | grep -q '^ *Candidate: [^(]'; }; " +
                "pick() { for a in \$(printf '%s' \"\$1\" | tr '|' ' '); do " +
                "if has \"\$a\"; then echo \"\$a\"; return 0; fi; done; return 1; }; "
        // Debian 13's sources for what the system lacks, once; taken out again if they can't
        // be read, so a failed download doesn't break the system's apt.
        val fallback = if (!pick || !job.fallback) "" else
            "lack=; for p in ${list(job.packages)}; do pick \"\$p\" >/dev/null || lack=\"\$lack \${p%%|*}\"; done; " +
                "if [ -n \"\$lack\" ] && [ ! -e ${InstallQueue.FALLBACK_SOURCE} ]; then " +
                "echo \"Not in this system's sources:\$lack. Adding Debian 13's for them\"; " +
                "[ -e $DEBIAN_KEYRING ] || apt-get install -y --no-install-recommends $opts debian-archive-keyring; " +
                "if [ -e $DEBIAN_KEYRING ]; then " +
                "printf '%s\n' ${shellQuote(FALLBACK_SOURCES)} > ${InstallQueue.FALLBACK_SOURCE}; " +
                "mkdir -p ${InstallQueue.FALLBACK_PIN.substringBeforeLast('/')}; " +
                "printf '%s\n' ${shellQuote(FALLBACK_PREFERENCES)} > ${InstallQueue.FALLBACK_PIN}; " +
                "apt-get update $opts || { echo \"Couldn't read Debian's sources; going on without them\"; " +
                "rm -f ${InstallQueue.FALLBACK_SOURCE} ${InstallQueue.FALLBACK_PIN}; apt-get update $opts; }; " +
                "else echo \"Debian's keyring isn't here, so its sources can't be added\"; fi; fi; "
        // After apt-get update, so the lists it checks are current. A required package the
        // lists lack goes to apt as named, which then says so.
        val filter = if (!pick) "" else {
            val (optional, required) = job.packages.partition { it in job.optional }
            "pkgs=; " +
                (if (required.isEmpty()) "" else "for p in ${list(required)}; do a=\$(pick \"\$p\") || a=\${p%%|*}; pkgs=\"\$pkgs \$a\"; done; ") +
                (if (optional.isEmpty()) "" else "for p in ${list(optional)}; do if a=\$(pick \"\$p\"); then pkgs=\"\$pkgs \$a\"; " +
                    "else echo \"Skipping \$p: this system has no such package\"; fi; done; ") +
                "[ -n \"\$pkgs\" ] || exit 0; "
        }
        val main = when (job.action) {
            QueueAction.INSTALL -> "apt-get install -y --no-install-recommends $opts $pkgs"
            QueueAction.REMOVE -> "apt-get remove -y $opts $pkgs"
        }
        // A package setup step that was interrupted (or stumbled) leaves dpkg half done and
        // apt failing; finish what's pending and try once more before calling it failed.
        val retry = "{ echo 'Finishing interrupted package setup and trying again'; dpkg --configure -a; $main; }"
        return "export DEBIAN_FRONTEND=noninteractive; " +
            (if (install) "echo '##phase update'; apt-get update $opts || exit \$?; " else "") +
            helpers + fallback + filter + "echo '##phase main'; $main || $retry"
    }

    private const val DEBIAN_KEYRING = "/usr/share/keyrings/debian-archive-keyring.gpg"

    private val FALLBACK_SOURCES = """
        Types: deb
        URIs: http://deb.debian.org/debian
        Suites: trixie trixie-updates
        Components: main
        Signed-By: $DEBIAN_KEYRING
    """.trimIndent()

    /**
     * Below 100: a package comes from Debian only when the system has none of its own, and
     * what's installed is never "upgraded" to Debian's.
     */
    private val FALLBACK_PREFERENCES = """
        Explanation: Tessera: Debian 13 only for what this system has no package for
        Package: *
        Pin: origin deb.debian.org
        Pin-Priority: 50
    """.trimIndent()
}

/**
 * Arch Linux's pacman, and the AUR's two-phase build: `makepkg` refuses root, so the package is
 * built as `user` (with base-devel and git) and installed as root with `pacman -U`. Pacman has
 * no machine-readable progress, so the latest line is the progress text. The cache is never
 * cleared automatically; `pacman -Scc` would only follow an explicit user request.
 */
object PacmanScript : PackageScript {
    /** Where AUR packages are cloned and built; wiped before each build. */
    const val AUR_DIR = "/tmp/tessera-aur"

    /**
     * Debian's fakeroot source, pinned to the version [the AUR's fakeroot-tcp package](https://aur.archlinux.org/packages/fakeroot-tcp)
     * ships. PRoot does not implement SYSV IPC `msgget()`, so makepkg's stock fakeroot dies with
     * "while creating message channels: Function not implemented". This source builds with
     * `--with-ipc=tcp` (TCP loopback instead of SYSV IPC) using only gcc/make/autotools, so no
     * fakeroot is needed to build fakeroot — which breaks the usual chicken-and-egg problem.
     */
    private const val FAKEROOT_VERSION = "2.1.4"
    private const val FAKEROOT_SOURCE = "fakeroot_2.1.4.orig.tar.xz"
    private const val FAKEROOT_URL =
        "https://deb.debian.org/debian/pool/main/f/fakeroot/fakeroot_2.1.4.orig.tar.xz"
    private const val FAKEROOT_SHA256 = "0822bd5a9f0cf19d2ba0546b88b0432d4d3d9917db62c57b74044ccadba06e49"

    override fun script(job: QueueJob): String = when {
        job.aur && job.action == QueueAction.INSTALL -> aurScript(job)
        job.action == QueueAction.INSTALL -> "pacman -S --noconfirm --needed " + quote(job.packages)
        else -> "pacman -Rns --noconfirm " + quote(job.packages)
    }

    /** Pacman prints no percentage: [InstallQueue] shows its latest line as the progress text. */
    override fun parseProgress(line: String): Pair<Float?, String>? = null

    override fun failure(lines: List<String>, code: Int): String =
        lines.lastOrNull { "==> ERROR:" in it }
            ?: lines.lastOrNull { "error:" in it }
            ?: lines.lastOrNull()
            ?: "pacman failed ($code)"

    private fun quote(packages: List<String>) = packages.joinToString(" ") { shellQuote(it) }

    /**
     * `pkgbase` is the one package name, and it comes from the AUR, so it's shell-quoted. The
     * clone and the build run as `user`; every dependency install and `pacman -U` run as root.
     *
     * Two PRoot limitations shape this script. First, libalpm hooks that call systemctl/dbus
     * fail without systemd as PID 1, so the hook directories are moved aside for the build and
     * restored on exit (`set -e` keeps genuine pacman failures fatal). Second, SYSV IPC is
     * unavailable, so a TCP fakeroot is built from pinned source and installed over the stock
     * one before makepkg runs (see [FAKEROOT_URL]).
     */
    private fun aurScript(job: QueueJob): String {
        require(job.packages.size == 1) {
            "An AUR install takes exactly one package, not ${job.packages.size}"
        }
        val pkgbase = job.packages.single()
        val repo = shellQuote("https://aur.archlinux.org/$pkgbase.git")
        val dir = "$AUR_DIR/${shellQuote(pkgbase)}"
        // Root install jobs skip enter.sh's user setup, so create the builder if it isn't there.
        // makepkg -s calls sudo for dependencies outside base-devel, but sudo has no working
        // PAM auth in the container. Read the exact dependencies from .SRCINFO instead.
        val deps = """runuser -u user -- makepkg --printsrcinfo | """ +
            """sed -n -E 's/^[[:space:]]*(depends|makedepends)[[:space:]]*=[[:space:]]*([^<>=]+).*/\2/p' | """ +
            """sort -u | tr '\n' ' '"""
        // A previous job may have left the shell inside $AUR_DIR; leave it before deleting it.
        return """
            set -e
            # A stable source dir, outside the build tree wiped below. A random temp dir can
            # land under a path the build removes (or PRoot's own temp root), which then makes
            # cd fail; deleting it on exit also trips PRoot's temp-dir cleanup.
            FROOT_SRC=/tmp/tessera-fakeroot-src
            # libalpm's systemd/dbus hooks fail with no PID 1 in PRoot. Move both hook
            # directories aside for this build and put them back on the way out, so real
            # pacman errors still fail the job rather than being masked.
            TESSERA_HOOKS_OFF=
            for d in /usr/share/libalpm/hooks /etc/pacman.d/hooks; do
                if [ -d "${'$'}d" ] && [ ! -e "${'$'}d.tessera-off" ]; then
                    mv "${'$'}d" "${'$'}d.tessera-off"
                    mkdir -p "${'$'}d"
                    TESSERA_HOOKS_OFF=1
                fi
            done
            restore_hooks() {
                if [ -n "${'$'}TESSERA_HOOKS_OFF" ]; then
                    for d in /usr/share/libalpm/hooks /etc/pacman.d/hooks; do
                        if [ -d "${'$'}d.tessera-off" ]; then
                            rmdir "${'$'}d" 2>/dev/null || true
                            mv "${'$'}d.tessera-off" "${'$'}d"
                        fi
                    done
                fi
            }
            cleanup() { restore_hooks || true; }
            trap cleanup EXIT
            trap 'cleanup; exit 130' INT TERM HUP
            echo 'Pacman hooks disabled for this build: PRoot has no systemd as PID 1.'
            cd /
            pacman -S --noconfirm --needed base-devel git curl
            (id -u user >/dev/null 2>&1 || useradd -m -u 10000 user)
            rm -rf $AUR_DIR && mkdir -p $AUR_DIR && chown user:user $AUR_DIR
            runuser -u user -- git clone --depth 1 $repo $dir
            cd $dir
            deps=${'$'}($deps)
            [ -z "${'$'}deps" ] || pacman -S --noconfirm --needed ${'$'}deps
            # SYSV IPC is unimplemented in PRoot, so build fakeroot for TCP loopback from
            # Debian's pinned source (gcc/make only, no fakeroot needed to build it) and
            # install it over the stock one only after all dependencies are installed, so
            # none can restore the SYSV build. makepkg then picks up the TCP one from PATH
            # with no circular AUR dependency.
            FAKEROOT_MARK=/usr/lib/libfakeroot/tessera-tcp-$FAKEROOT_VERSION
            if [ ! -f "${'$'}FAKEROOT_MARK" ]; then
                echo 'Building TCP fakeroot for PRoot (SYSV IPC is unavailable)'
                rm -rf "${'$'}FROOT_SRC" && mkdir -p "${'$'}FROOT_SRC"
                cd "${'$'}FROOT_SRC"
                if command -v curl >/dev/null 2>&1; then
                    curl -fsSL --retry 3 -o $FAKEROOT_SOURCE $FAKEROOT_URL
                else
                    wget -q -O $FAKEROOT_SOURCE $FAKEROOT_URL
                fi
                echo '$FAKEROOT_SHA256  $FAKEROOT_SOURCE' | sha256sum -c -
                # PRoot cannot replay GNU tar's deferred directory chmod ("Cannot change
                # mode ... No such file or directory"), but the source is still extracted.
                # Verify the tree so a real extraction failure still stops the build.
                tar -xf $FAKEROOT_SOURCE || echo 'tar reported PRoot chmod warnings; checking the source'
                [ -f fakeroot-$FAKEROOT_VERSION/configure.ac ] || { echo 'fakeroot source did not extract'; exit 1; }
                cd fakeroot-$FAKEROOT_VERSION
                ./bootstrap
                ./configure --prefix=/usr --libdir=/usr/lib/libfakeroot --disable-static --with-ipc=tcp
                make
                make install
                mkdir -p /usr/lib/libfakeroot
                : > "${'$'}FAKEROOT_MARK"
            fi
            # The fakeroot build changed the working directory; return to the build tree.
            cd $dir
            runuser -u user -- makepkg -d --noconfirm
            pacman -U --noconfirm $dir/*.pkg.tar.*
        """.trimIndent()
    }
}
