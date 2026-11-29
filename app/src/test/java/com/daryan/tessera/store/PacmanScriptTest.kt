// Copyright (C) 2026 Daryan Kamaran Karim
// SPDX-License-Identifier: GPL-3.0-or-later

package com.daryan.tessera.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PacmanScriptTest {
    @Test fun repoInstallUsesPacmanWithoutApt() {
        val job = QueueJob(
            id = 1, title = "Firefox", packages = listOf("firefox"),
            action = QueueAction.INSTALL, iconFile = null,
        )
        val script = PacmanScript.script(job)
        assertTrue("pacman -S --noconfirm --needed firefox" in script)
        assertFalse("apt-get" in script)
        // The cache is never cleared behind the user's back.
        assertFalse("-Scc" in script)
        val remove = PacmanScript.script(job.copy(action = QueueAction.REMOVE))
        assertTrue("pacman -Rns --noconfirm firefox" in remove)
        assertFalse("apt-get" in remove)
    }

    @Test fun aurBuildRunsAsUserAndInstallsAsRoot() {
        val job = QueueJob(
            id = 2, title = "yay", packages = listOf("yay"),
            action = QueueAction.INSTALL, iconFile = null, aur = true,
        )
        val script = PacmanScript.script(job)
        assertTrue("runuser -u user -- makepkg -d" in script)
        assertTrue("pacman -U --noconfirm" in script)
        assertTrue("base-devel" in script && "git" in script)
        assertFalse("apt-get" in script)
        // The build tree is the user's, cloned from the AUR's pkgbase.
        assertTrue("mkdir -p ${PacmanScript.AUR_DIR}" in script && "chown user:user ${PacmanScript.AUR_DIR}" in script)
        assertTrue("git clone --depth 1 https://aur.archlinux.org/yay.git" in script)
    }

    @Test fun aurPkgbaseIsShellQuoted() {
        val job = QueueJob(
            id = 4, title = "evil", packages = listOf("evil; rm -rf /"),
            action = QueueAction.INSTALL, iconFile = null, aur = true,
        )
        val script = PacmanScript.script(job)
        assertTrue("'https://aur.archlinux.org/evil; rm -rf /.git'" in script)
        assertTrue("${PacmanScript.AUR_DIR}/'evil; rm -rf /'" in script)
    }

    @Test fun aurBuildInstallsDependenciesAsRootWithoutSudo() {
        val job = QueueJob(
            id = 5, title = "yay", packages = listOf("yay"),
            action = QueueAction.INSTALL, iconFile = null, aur = true,
        )
        val script = PacmanScript.script(job)
        // Root install jobs skip enter.sh's user setup; chown would fail without this.
        assertTrue("id -u user >/dev/null 2>&1 || useradd" in script)
        assertTrue(script.indexOf("id -u user") < script.indexOf("chown user:user"))
        // sudo's PAM check fails in the container, so no sudo at any point.
        assertFalse("sudo" in script)
        assertFalse("sudoers" in script)
        // Dependencies come from the PKGBUILD and are installed as root before the build.
        assertTrue("makepkg --printsrcinfo" in script)
        assertTrue("pacman -S --noconfirm --needed \$deps" in script)
        assertTrue(script.indexOf("pacman -S --noconfirm --needed \$deps") < script.indexOf("makepkg -d"))
    }

    @Test fun aurFailureKeepsMakepkgOutput() {
        val lines = listOf("==> ERROR: package is only available for x86_64", "makepkg failed")
        assertEquals("==> ERROR: package is only available for x86_64",
            PacmanScript.failure(lines, 2))
    }

    @Test fun debianStillUsesAptScript() {
        val job = QueueJob(
            id = 3, title = "x", packages = listOf("x"),
            action = QueueAction.INSTALL, iconFile = null,
        )
        assertEquals(InstallQueue.script(job), AptScript.script(job))
    }

    @Test fun aurScriptLeavesBuildDirectoryBeforeDeletingIt() {
        val job = QueueJob(
            id = 6, title = "yay", packages = listOf("yay"),
            action = QueueAction.INSTALL, iconFile = null, aur = true,
        )
        val script = PacmanScript.script(job)
        assertTrue("cd /" in script)
        assertTrue(script.indexOf("cd /") < script.indexOf("rm -rf ${PacmanScript.AUR_DIR}"))
    }

    @Test fun zenPrebuiltJobDoesNotFallIntoTheAurBuildPipeline() {
        // Routing sets aur=false and supplies a root script, so PacmanScript's plain repo path
        // is the fallback if a script ever goes missing: never a makepkg/fakeroot build.
        val job = QueueJob(
            id = 7, title = "Zen Browser", packages = listOf("zen-browser"),
            action = QueueAction.INSTALL, iconFile = null,
        )
        val script = PacmanScript.script(job)
        assertTrue("pacman -S --noconfirm --needed zen-browser" in script)
        assertFalse("makepkg" in script)
        assertFalse("fakeroot" in script)
    }

    @Test fun aurFakerootUsesAFixedSourceDirOutsideTheWipedBuildTree() {
        // mktemp -d can land under a directory the build later removes (or PRoot's own temp
        // root), leaving "cd: no such file or directory". Use a dedicated, stable path and
        // never rm it from the exit trap: that also avoids PRoot's can't-chmod cleanup error.
        val job = QueueJob(
            id = 11, title = "yay", packages = listOf("yay"),
            action = QueueAction.INSTALL, iconFile = null, aur = true,
        )
        val script = PacmanScript.script(job)
        assertFalse("mktemp" in script)
        assertTrue("FROOT_SRC=/tmp/tessera-fakeroot-src" in script)
        assertTrue("mkdir -p \"\$FROOT_SRC\"" in script)
        assertTrue("cd \"\$FROOT_SRC\"" in script)
        assertTrue(script.indexOf("FROOT_SRC=/tmp/tessera-fakeroot-src") < script.indexOf("rm -rf ${PacmanScript.AUR_DIR}"))
    }

    @Test fun aurBuildInstallsTcpFakerootBeforeMakepkg() {
        // PRoot does not implement SYSV IPC msgget(), so makepkg's stock fakeroot dies with
        // "Function not implemented". Build the TCP variant from Debian's pinned source with
        // gcc/make (which needs no fakeroot), install it over /usr/bin/fakeroot, and let
        // makepkg pick it up from PATH. This breaks the fakeroot-tcp chicken-and-egg problem.
        val job = QueueJob(
            id = 8, title = "yay", packages = listOf("yay"),
            action = QueueAction.INSTALL, iconFile = null, aur = true,
        )
        val script = PacmanScript.script(job)
        assertTrue("--with-ipc=tcp" in script)
        assertTrue("fakeroot_2.1.4.orig.tar.xz" in script)
        assertTrue("0822bd5a9f0cf19d2ba0546b88b0432d4d3d9917db62c57b74044ccadba06e49" in script)
        assertTrue("sha256sum -c" in script)
        assertTrue("./bootstrap" in script && "./configure" in script && "make install" in script)
        assertTrue(script.indexOf("--with-ipc=tcp") < script.indexOf("makepkg -d"))
        // Installing it must happen after all pacman -S calls, or a dep could restore the
        // SYSV version; and makepkg must run in the cloned build dir, not the fakeroot source.
        assertTrue(script.lastIndexOf("pacman -S") < script.indexOf("--with-ipc=tcp"))
        assertTrue(script.lastIndexOf("cd ${PacmanScript.AUR_DIR}/yay") > script.indexOf("--with-ipc=tcp"))
    }

    @Test fun aurFakerootExtractionSurvivesProotChmodWarnings() {
        // PRoot cannot replay GNU tar's deferred directory chmod ("Cannot change mode ... No
        // such file or directory"), but every source file is still extracted. Tolerate only
        // that tar exit status and then verify the tree, so a real extraction failure still
        // fails the build.
        val job = QueueJob(
            id = 10, title = "yay", packages = listOf("yay"),
            action = QueueAction.INSTALL, iconFile = null, aur = true,
        )
        val script = PacmanScript.script(job)
        assertTrue("tar -xf fakeroot_2.1.4.orig.tar.xz ||" in script)
        assertTrue("fakeroot-2.1.4/configure.ac" in script)
        assertTrue("fakeroot source did not extract" in script)
        assertTrue(script.indexOf("fakeroot source did not extract") < script.indexOf("./bootstrap"))
    }

    @Test fun aurBuildDisablesSystemdHooksButKeepsErrors() {
        // libalpm's systemd/dbus hooks fail without PID 1 in PRoot. They are moved aside for
        // this build and restored on exit, but a real pacman failure must still fail the job.
        val job = QueueJob(
            id = 9, title = "yay", packages = listOf("yay"),
            action = QueueAction.INSTALL, iconFile = null, aur = true,
        )
        val script = PacmanScript.script(job)
        assertTrue("/usr/share/libalpm/hooks" in script)
        assertTrue("/etc/pacman.d/hooks" in script)
        assertTrue("restore_hooks" in script && "trap" in script)
        assertTrue("PRoot has no systemd" in script)
        assertTrue("set -e" in script)
        assertTrue(script.lines().none { "pacman -U" in it && "|| true" in it })
        // Repo installs and removals must not carry any of this AUR-only machinery.
        val repo = PacmanScript.script(job.copy(aur = false))
        assertFalse("--with-ipc=tcp" in repo)
        assertFalse("restore_hooks" in repo)
        val remove = PacmanScript.script(job.copy(aur = false, action = QueueAction.REMOVE))
        assertFalse("--with-ipc=tcp" in remove)
        assertFalse("restore_hooks" in remove)
    }
}
