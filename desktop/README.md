# Chorus Desktop

The independent native desktop client targets Windows, Linux and macOS. It uses Rust, GPUI with GPUI Kit, GStreamer and Tokio. The Apple client remains available on macOS with its own application identity.

The first milestone establishes a runnable native window, theme, application runtime, structured logging and reproducible verification. SQLite with SQLx is covered by a storage admission regression test and is ready for integration when the first account-owned consumer is introduced.

- [Development guide](DEVELOPMENT.md)
- [Architecture](ARCHITECTURE.md)
- [Technology admission and implementation history (#8)](https://github.com/amon-labs/chorus-client/issues/8)

## Quick start

Install the Rust and native platform prerequisites in the development guide, then from this directory:

```sh
./bin/cargo run --locked
./bin/verify
```

Windows contributors can run these commands in Git Bash with the MSVC toolchain and the GStreamer development SDK on the executable and package configuration paths. Direct `cargo run --locked` also works with neutral development metadata.

The initial window opens without an account or remote service.
