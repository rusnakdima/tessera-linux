# Arch Linux as a first-class container — remaining tasks

Status: 2026-11-29. Branch `arch-peer-distro` (code baseline `e5beab4`), pushed to `origin/arch-peer-distro`, worktree clean.

## Where we are

**Done**
- Arch Linux ARM is a first-class peer of Debian: official ALARM aarch64 rootfs, pacman, AUR, Store catalog, GUI helpers, theming, GPU/window handling, Files/task manager, Flathub, per-distro roots, and Setup switching with in-process container rebuild. All 9 original tasks landed and were reviewed; final code commit `51393c1`.
- The six tasks for explicit **Arch Linux (x86_64)** beside **Arch Linux ARM** are implemented and unit-tested: distro identity and ABI gating, two-layer OCI rootfs install, x86_64 first boot and pacman sync, distro-dependent Store catalogs, Setup UI guards, and device verification. Design and plan remain in `docs/superpowers/specs/2026-11-25-arch-x86-and-arm-selectable-design.md` and `docs/superpowers/plans/2026-11-25-arch-x86-and-arm-selectable.md`.
- An unassisted Arch Linux (x86_64) PRoot install and first-boot `pacman -Syu` were verified on an Android 17 (API 37) Play x86_64 AVD at 1920×1080. The verified capability/limitation picture is in `README.md` ("Arch in PRoot: what works and what doesn't") and `docs/ROADMAP.md` ("Verified Arch-in-PRoot capability envelope", A.8).

**Not verified**
- ARM behavior after these changes is covered by JVM tests only; no physical ARM device was used.
- The x86_64 + chroot refusal is unit-tested, but the chroot engine segment is disabled on an unrooted device, so it could not be exercised in the UI.

**Goal**
- Let Arch be used like Debian on every supported ABI: explicit x86_64 and arm64 Setup choices, correct rootfs per ABI, pacman/AUR in both Terminal and Store, GUI/theming/GPU/window parity, Flathub, Files/task manager, and no apt/dpkg/fallback while Arch is active. Debian stays the default and its behavior is unchanged.

## Binding constraints

- `minSdk 24`, `targetSdk 28`, `compileSdk 37`, Java 17; no new Gradle dependencies; no Robolectric.
- Paths come only from `HostProbe.pathsFor(context, distro)`. The new enum value adds `files/rootfs/arch_x86_64` and `/data/local/linux/arch_x86_64`; never hardcode `debian` in shared components.
- All network reads set a descriptive `User-Agent` and run off the main thread.
- x86_64 rootfs: official `library/archlinux`, pinned index digest `sha256:375a401bb3c6376b37f40b6dfa25067db37ec78d0b7af67ae6315f43a0184a9d`, two `tar+gzip` layers, SHA-256 content addressing, no whiteout handling.
- ARM rootfs stays `https://ca.us.mirror.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz` with `.md5` verification (~830 MB).
- AUR RPC v5 base `https://aur.archlinux.org/rpc/v5`, ≥2-character search, 4000 requests/day/IP, bulk metadata preferred; `makepkg` never runs as root.
- x86_64 Arch is PRoot-only: chroot mode must be refused with a reason. ARM chroot behavior is unchanged.
- First-boot x86_64 pacman sync uses `pacman -Syu --noconfirm` only when `/var/lib/pacman/sync/core.db` is missing.

## Task status

The authoritative step-by-step requirements are in `docs/superpowers/plans/2026-11-25-arch-x86-and-arm-selectable.md`. This table is the status view.

| # | Task | Status |
|---|------|--------|
| 1 | Distro identity and ABI gating | ✅ Implemented and unit-tested (`DistroSelectionTest`) |
| 2 | Multi-layer OCI rootfs resolution and install | ✅ Implemented; both OCI layers downloaded, verified and extracted on the x86_64 AVD |
| 3 | x86_64 first boot and pacman sync | ✅ Implemented; `core.db`/`extra.db` created and the `-Syu` transaction completed on device |
| 4 | Distribution-dependent behavior and Store catalogs | ✅ Implemented; 15,598 official `core`/`extra` apps loaded on device |
| 5 | Setup UI and install guards | ✅ Implemented; ABI-aware disabling seen on device |
| 6 | Verification and documentation | ✅ JVM suite green, x86_64 AVD install/store/sync smoke passed, README and ROADMAP updated |

## Remaining gaps (device-verified limits, not code TODOs)

- Chromium/Gecko multi-process browsers (Zen, Firefox) crash their content processes because Android SELinux blocks memfd. Sandbox-off, unprivileged-user, network-pref and single-process attempts were ineffective and were reverted; no workaround is planned.
- No systemd as PID 1, no system D-Bus and no System V IPC: systemd service units cannot run, and AUR builds need the TCP fakeroot workaround.
- No kernel modules, Docker/VMs or setuid/root-required programs — PRoot is not a real kernel.
- Dillo has no JavaScript, so JS-heavy sites do not work.
- Some complex AUR packages still fail (e.g. `sl-git` with auto-split debug subpackages).
- Pinned versions (Zen 1.24.3b / Gecko 160, Dillo 3.3.0-2, fakeroot 2.1.4) need updating on upstream bumps. aarch64 pins are unit-tested only; x86_64 is the sole device-verified architecture.
- Switching the distro still stops running Linux apps and restarts Tessera; in-process switching remains queued.

## Environment notes for verification

- Windowed x86_64 AVD `tessera-play37` is available on display `:1` (`XAUTHORITY=/home/dmitriy/.Xauthority`) with 3 GB RAM; Android 17 / API 37 Play x86_64 at 1920×1080 is the device used for the capability verification recorded in `README.md` and `docs/ROADMAP.md`.
- API 37 ATD emulator has a known gfxstream/SurfaceFlinger black-screen bug; API 35 ATD AVD `tessera-35` was prepared as a fallback for visual checks.
- Current APK (code equivalent to `51393c1`): `/mnt/Other/Another/tessera-linux/.worktrees/arch-peer-distro/app/build/outputs/apk/debug/app-debug.apk`.
- Genuine arm64 Arch rootfs still requires Waydroid or an arm64 host; it cannot run on this x86_64 machine.
- ADB environment: `HOME=/tmp/opencode/home ANDROID_HOME=/tmp/opencode/android-sdk ANDROID_AVD_HOME=/tmp/opencode/avds JAVA_TOOL_OPTIONS=-Duser.home=/tmp/opencode/home`.
