# Developing Chorus Desktop

## Toolchain

Use Rust 1.100.1, pinned in `rust-toolchain.toml`, with rustfmt and Clippy. Install Rust through [rustup](https://rustup.rs/). The Cargo lockfile is committed. GPUI Kit requires a native build toolchain, and GStreamer requires native development libraries. See the [Kit prerequisites](https://gpui-kit.com/docs/installation/) and [GStreamer downloads](https://gstreamer.freedesktop.org/download/).

### macOS (Intel and Apple Silicon)

- macOS 15 or newer and Xcode with Metal compiler tools. Xcode 26.3 was used on Intel.
- Install both the official universal GStreamer 1.28.9 runtime and development framework packages. Use the SDK's package configuration tool and libraries.

```sh
xcode-select -p
xcrun --find metal
sdk=/Library/Frameworks/GStreamer.framework/Versions/1.0
export PATH="$sdk/bin:$PATH"
export PKG_CONFIG_PATH="$sdk/lib/pkgconfig"
export RUSTFLAGS="-C link-arg=-Wl,-rpath,$sdk/lib"
pkg-config --modversion gstreamer-1.0
```

### Windows (x64)

Use 64-bit Windows, Visual Studio Build Tools with the Desktop development with C++ workload and Windows SDK, CMake, Git Bash, and the MSVC Rust toolchain. Install the official GStreamer 1.28.9 MSVC x86_64 installer with the development installation type; make the SDK's `bin` directory available on PATH and set `PKG_CONFIG_PATH` to the SDK's `lib/pkgconfig`. Install a compatible pkg-config utility if the SDK does not provide one. Verify `pkg-config --modversion gstreamer-1.0` in the terminal used to build.

### Linux (x64 and ARM64)

Ubuntu 24.04 is the CI baseline. Install the GPUI and GStreamer native development dependencies:

```sh
sudo apt-get update
sudo apt-get install -y gcc g++ clang cmake pkg-config libfontconfig-dev libwayland-dev \
  libwebkit2gtk-4.1-dev libxkbcommon-x11-dev libx11-xcb-dev \
  libssl-dev libzstd-dev libasound2-dev libvulkan1 vulkan-validationlayers \
  libgstreamer1.0-dev libgstreamer-plugins-base1.0-dev \
  gstreamer1.0-plugins-base gstreamer1.0-plugins-good gstreamer1.0-tools
```

Use a graphical Wayland or X11 session with a functioning Vulkan driver to run the UI. Other distributions need equivalent native packages.

## Developer commands

From `desktop/`:

| Operation | Command |
| --- | --- |
| Run native window | `./bin/cargo run --locked` |
| Format | `cargo fmt` |
| Run headless regressions | `./bin/cargo test --locked` |
| Build | `./bin/cargo build --locked` |
| Full local verification | `./bin/verify` |

The verification entry point runs formatting, Clippy, tests and the native build. The test fixtures use generated audio and temporary synthetic account databases. They require no music catalog, backend, network service, credentials or real accounts. A separate native run is needed for UI or physical output-device validation. Configure diagnostic filtering with `RUST_LOG`.

The Cargo manifest records Desktop's independent minor and milestone. The versioned CLI wrapper uses the full repository commit count for the patch and injects the commit SHA; a dirty working tree gets the `-dev` suffix. Direct Cargo or IDE builds fall back to the manifest version with `-dev` and an unknown SHA. Fetch complete Git history for versioned builds.

## Release boundaries

The verification workflow builds on each target architecture using GitHub-hosted runners. It exercises headless native tests and does not rely on an interactive display or personal machine. Installer construction, GPU/display verification, screen reader tests, output device changes, signing, notarization and binary redistribution license inventory remain real-platform/release work.
