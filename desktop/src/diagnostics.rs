use std::io::{self, Write};
use std::sync::atomic::{AtomicUsize, Ordering::Relaxed};
use std::sync::{Arc, mpsc};
use std::time::Duration;

use tracing::{Level, Metadata};
use tracing_appender::non_blocking::{NonBlocking, NonBlockingBuilder, WorkerGuard};
use tracing_subscriber::{EnvFilter, fmt::MakeWriter};

const MAX_LINE_BYTES: usize = 4096;
const CAPACITY: usize = 256;
const RESERVE: usize = 32;

#[derive(Default)]
struct Counters {
    pending: AtomicUsize,
    dropped: [AtomicUsize; 5],
    oversized: AtomicUsize,
    written: AtomicUsize,
    failed: AtomicUsize,
    flush_failed: AtomicUsize,
}

/// Independent process counters. Concurrent reads can straddle a write.
#[derive(Debug)]
pub struct Pressure {
    pub capacity: usize,
    pub reserved: usize,
    pub pending: usize,
    pub dropped: [(Level, usize); 5],
    pub oversized: usize,
    pub appender_drops: usize,
    pub written: usize,
    pub failed: usize,
    pub flush_failed: usize,
}

pub struct Diagnostics {
    writer: LogWriter,
    guard: WorkerGuard,
}

impl Diagnostics {
    pub fn snapshot(&self) -> Pressure {
        let c = &self.writer.counters;
        Pressure {
            capacity: CAPACITY,
            reserved: RESERVE,
            pending: c.pending.load(Relaxed),
            dropped: [
                Level::ERROR,
                Level::WARN,
                Level::INFO,
                Level::DEBUG,
                Level::TRACE,
            ]
            .map(|level| (level, c.dropped[index(level)].load(Relaxed))),
            oversized: c.oversized.load(Relaxed),
            appender_drops: self.writer.output.error_counter().dropped_lines(),
            written: c.written.load(Relaxed),
            failed: c.failed.load(Relaxed),
            flush_failed: c.flush_failed.load(Relaxed),
        }
    }

    pub fn shutdown(self) {
        drain(self.guard);
    }
}

fn index(level: Level) -> usize {
    match level {
        Level::ERROR => 0,
        Level::WARN => 1,
        Level::INFO => 2,
        Level::DEBUG => 3,
        Level::TRACE => 4,
    }
}

#[derive(Clone)]
struct LogWriter {
    output: NonBlocking,
    counters: Arc<Counters>,
    level: Level,
}

impl<'a> MakeWriter<'a> for LogWriter {
    type Writer = Self;
    fn make_writer(&'a self) -> Self {
        self.clone()
    }
    fn make_writer_for(&'a self, meta: &Metadata<'_>) -> Self {
        Self {
            level: *meta.level(),
            ..self.clone()
        }
    }
}

impl Write for LogWriter {
    fn write(&mut self, line: &[u8]) -> io::Result<usize> {
        let c = &self.counters;
        let limit = if self.level <= Level::WARN {
            CAPACITY
        } else {
            CAPACITY - RESERVE
        };
        // Reserve before try_send. The worker releases the slot before touching stdout.
        if line.len() > MAX_LINE_BYTES {
            c.oversized.fetch_add(1, Relaxed);
        } else if c
            .pending
            .try_update(Relaxed, Relaxed, |n| (n < limit).then_some(n + 1))
            .is_ok()
        {
            return self.output.write(line);
        }
        c.dropped[index(self.level)].fetch_add(1, Relaxed);
        Ok(line.len())
    }

    fn flush(&mut self) -> io::Result<()> {
        self.output.flush()
    }
}

struct Sink<W>(W, Arc<Counters>);

impl<W: Write> Write for Sink<W> {
    fn write(&mut self, line: &[u8]) -> io::Result<usize> {
        self.1.pending.fetch_sub(1, Relaxed);
        // Complete partial writes here so accounting happens once per appender record.
        let result = self.0.write_all(line);
        let counter = if result.is_ok() {
            &self.1.written
        } else {
            &self.1.failed
        };
        counter.fetch_add(1, Relaxed);
        result.map(|_| line.len())
    }

    fn flush(&mut self) -> io::Result<()> {
        self.0.flush().inspect_err(|_| {
            self.1.flush_failed.fetch_add(1, Relaxed);
        })
    }
}

fn diagnostics(sink: impl Write + Send + 'static) -> Diagnostics {
    let counters = Arc::new(Counters::default());
    let (output, guard) = NonBlockingBuilder::default()
        .buffered_lines_limit(CAPACITY)
        .lossy(true)
        .finish(Sink(sink, counters.clone()));
    Diagnostics {
        writer: LogWriter {
            output,
            counters,
            level: Level::INFO,
        },
        guard,
    }
}

pub fn init() -> Diagnostics {
    let logs = diagnostics(io::stdout());
    tracing_subscriber::fmt()
        .log_internal_errors(false)
        .with_env_filter(
            EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info")),
        )
        .with_writer(logs.writer.clone())
        .init();
    logs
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
    fn pressure_and_reserve_remain_visible_while_sink_is_stalled() {
        let (entered, ready) = mpsc::channel();
        let (release, blocked) = mpsc::channel();
        let (delivered, received) = mpsc::channel();
        let mut logs = diagnostics(StalledSink {
            entered,
            release: blocked,
            delivered,
        });
        logs.writer.write_all(b"first").unwrap();
        ready.recv_timeout(Duration::from_secs(3)).unwrap();
        logs.writer.write_all(&[0; MAX_LINE_BYTES + 1]).unwrap();
        let subscriber = tracing_subscriber::fmt()
            .with_ansi(false)
            .with_max_level(Level::TRACE)
            .with_writer(logs.writer.clone())
            .finish();
        tracing::subscriber::with_default(subscriber, || {
            let dispatch = tracing::dispatcher::get_default(Clone::clone);
            std::thread::scope(|scope| {
                for _ in 0..8 {
                    scope.spawn(|| {
                        tracing::dispatcher::with_default(&dispatch, || {
                            for _ in 0..64 {
                                tracing::info!("routine");
                            }
                        })
                    });
                }
            });
            assert_eq!(logs.snapshot().pending, CAPACITY - RESERVE);
            for _ in 0..100 {
                tracing::debug!("noise");
            }
            tracing::trace!("trace");
            tracing::warn!(operation = 42, "warning");
            for _ in 0..100 {
                tracing::error!("error");
            }
            tracing::warn!("overflow");
        });
        let snapshot = logs.snapshot();
        assert_eq!(snapshot.pending, snapshot.capacity);
        assert_eq!(
            snapshot.dropped,
            [
                (Level::ERROR, 69),
                (Level::WARN, 1),
                (Level::INFO, 289),
                (Level::DEBUG, 100),
                (Level::TRACE, 1),
            ]
        );
        assert_eq!(
            (
                snapshot.oversized,
                snapshot.appender_drops,
                snapshot.written
            ),
            (1, 0, 0)
        );
        release.send(()).unwrap();
        for i in 0..256 {
            let line =
                String::from_utf8(received.recv_timeout(Duration::from_secs(3)).unwrap()).unwrap();
            assert!(line.contains(match i {
                0..224 => "routine",
                224 => "warning operation=42",
                _ => "ERROR",
            }));
        }
        let counters = logs.writer.counters.clone();
        logs.shutdown();
        assert_eq!(counters.pending.load(Relaxed), 0);
        assert_eq!(counters.failed.load(Relaxed), 1);
        assert_eq!(counters.written.load(Relaxed), 256);
    }

    #[test]
    fn shutdown_returns_while_sink_is_still_blocked() {
        let (entered, ready) = mpsc::channel();
        let (release, blocked) = mpsc::channel();
        let (delivered, _) = mpsc::channel();
        let mut logs = diagnostics(StalledSink {
            entered,
            release: blocked,
            delivered,
        });
        logs.writer.write_all(b"first").unwrap();
        ready.recv_timeout(Duration::from_secs(3)).unwrap();
        let start = std::time::Instant::now();
        logs.shutdown();
        release.send(()).unwrap();
        assert!(start.elapsed() < Duration::from_millis(900));
    }
}
