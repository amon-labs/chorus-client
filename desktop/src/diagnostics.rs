use std::io::{self, Write};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, mpsc};
use std::time::Duration;

use tracing_appender::non_blocking::{NonBlocking, NonBlockingBuilder, WorkerGuard};
use tracing_subscriber::EnvFilter;

const MAX_LINE_BYTES: usize = 4096;

#[derive(Clone)]
struct LogWriter {
    output: NonBlocking,
    oversized: Arc<AtomicUsize>,
}

impl Write for LogWriter {
    fn write(&mut self, line: &[u8]) -> io::Result<usize> {
        // The fmt layer submits one formatted event per write. Keep whole records only.
        if line.len() > MAX_LINE_BYTES {
            self.oversized.fetch_add(1, Ordering::Relaxed);
            return Ok(line.len());
        }
        self.output.write(line)
    }

    fn flush(&mut self) -> io::Result<()> {
        self.output.flush()
    }
}

fn writer(sink: impl Write + Send + 'static, capacity: usize) -> (LogWriter, WorkerGuard) {
    let (output, guard) = NonBlockingBuilder::default()
        .buffered_lines_limit(capacity)
        .lossy(true)
        .finish(sink);
    (
        LogWriter {
            output,
            oversized: Arc::default(),
        },
        guard,
    )
}

pub(super) fn init() -> impl FnOnce() {
    let (writer, guard) = writer(io::stdout(), 256);
    let dropped = writer.output.error_counter();
    let oversized = writer.oversized.clone();
    tracing_subscriber::fmt()
        .log_internal_errors(false)
        .with_env_filter(
            EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info")),
        )
        .with_writer(move || writer.clone())
        .init();

    move || {
        let dropped = dropped.dropped_lines();
        let oversized = oversized.load(Ordering::Relaxed);
        if dropped != 0 || oversized != 0 {
            tracing::warn!(dropped, oversized, "Diagnostic records discarded");
        }
        drain(guard);
    }
}

fn drain(guard: WorkerGuard) {
    // In 0.2.6, WorkerGuard itself prints to stdout if its shutdown enqueue times
    // out. A stalled stdout must not hold the process open on that fallback.
    let (done, wait) = mpsc::channel();
    std::thread::spawn(move || {
        drop(guard);
        let _ = done.send(());
    });
    let _ = wait.recv_timeout(Duration::from_millis(250));
}

#[cfg(test)]
mod tests {
    use super::*;

    struct StalledSink {
        entered: mpsc::Sender<()>,
        release: mpsc::Receiver<()>,
        delivered: mpsc::Sender<Vec<u8>>,
    }

    impl Write for StalledSink {
        fn write(&mut self, line: &[u8]) -> io::Result<usize> {
            if line == b"first" {
                self.entered.send(()).unwrap();
                self.release.recv_timeout(Duration::from_secs(5)).unwrap();
                return Err(io::Error::other("sink unavailable"));
            }
            self.delivered.send(line.to_vec()).unwrap();
            Ok(line.len())
        }

        fn flush(&mut self) -> io::Result<()> {
            Ok(())
        }
    }

    #[test]
    fn stalled_sink_drops_overflow_and_recovers_after_write_error() {
        let (entered, ready) = mpsc::channel();
        let (release, blocked) = mpsc::channel();
        let (delivered, received) = mpsc::channel();
        let (mut writer, guard) = writer(
            StalledSink {
                entered,
                release: blocked,
                delivered,
            },
            1,
        );
        writer.write_all(b"first").unwrap();
        ready.recv_timeout(Duration::from_secs(3)).unwrap();
        writer.write_all(&[0; MAX_LINE_BYTES + 1]).unwrap();
        let subscriber = tracing_subscriber::fmt()
            .with_ansi(false)
            .with_writer({
                let output = writer.clone();
                move || output.clone()
            })
            .finish();
        tracing::subscriber::with_default(subscriber, || {
            tracing::info!(operation = 42, "second");
        });
        writer.write_all(b"overflow").unwrap();
        assert_eq!(writer.oversized.load(Ordering::Relaxed), 1);
        assert_eq!(writer.output.error_counter().dropped_lines(), 1);
        release.send(()).unwrap();
        let line = received.recv_timeout(Duration::from_secs(3)).unwrap();
        assert!(
            String::from_utf8(line)
                .unwrap()
                .contains("second operation=42")
        );
        drain(guard);
    }

    #[test]
    fn shutdown_returns_while_sink_is_still_blocked() {
        let (entered, ready) = mpsc::channel();
        let (release, blocked) = mpsc::channel();
        let (delivered, _) = mpsc::channel();
        let (mut writer, guard) = writer(
            StalledSink {
                entered,
                release: blocked,
                delivered,
            },
            1,
        );
        writer.write_all(b"first").unwrap();
        ready.recv_timeout(Duration::from_secs(3)).unwrap();
        let start = std::time::Instant::now();
        drain(guard);
        release.send(()).unwrap();
        assert!(start.elapsed() < Duration::from_millis(900));
    }
}
