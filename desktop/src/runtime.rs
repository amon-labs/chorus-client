use std::sync::{Arc, Mutex};
use std::time::Duration;

use gpui_kit::App;
use tokio::runtime::{Builder, Handle, Runtime};
use tokio_util::{sync::CancellationToken, task::TaskTracker};

/// The executable owns one process-wide Tokio runtime.
pub struct ApplicationRuntime {
    runtime: Runtime,
    tasks: ApplicationTasks,
}

/// A handle to application work that can be passed to the UI launch callback.
#[derive(Clone)]
pub struct ApplicationTasks {
    handle: Handle,
    cancellation: CancellationToken,
    tracker: TaskTracker,
    admission: Arc<Mutex<Admission>>,
}

enum Admission {
    Open,
    MediaStarted,
    Closed,
}

impl ApplicationRuntime {
    pub fn new() -> std::io::Result<Self> {
        let runtime = Builder::new_multi_thread().enable_all().build()?;
        let tasks = ApplicationTasks {
            handle: runtime.handle().clone(),
            cancellation: CancellationToken::new(),
            tracker: TaskTracker::new(),
            admission: Arc::new(Mutex::new(Admission::Open)),
        };
        Ok(Self { runtime, tasks })
    }

    pub fn tasks(&self) -> ApplicationTasks {
        self.tasks.clone()
    }

    pub fn block_on<F: std::future::Future>(&self, future: F) -> F::Output {
        self.runtime.block_on(future)
    }

    pub fn shutdown(self) {
        self.tasks.begin_shutdown();
        let tracker = self.tasks.tracker.clone();
        let shutdown_result = self.runtime.block_on(async move {
            tokio::time::timeout(Duration::from_secs(1), tracker.wait()).await
        });
        match shutdown_result {
            Ok(()) => tracing::info!("All application tasks stopped"),
            Err(_) => tracing::warn!("Application tasks did not stop within shutdown timeout"),
        }
        self.runtime.shutdown_timeout(Duration::from_millis(200));
    }
}

impl ApplicationTasks {
    /// Consumer cancellation must never reach siblings or the process.
    pub fn child_token(&self) -> CancellationToken {
        self.cancellation.child_token()
    }

    /// Spawns tracked work on the application runtime.
    /// Returns `None` if the application is shutting down and no longer admitting work.
    pub fn spawn<F>(&self, future: F) -> Option<tokio::task::JoinHandle<F::Output>>
    where
        F: std::future::Future + Send + 'static,
        F::Output: Send + 'static,
    {
        let admission = self.admission.lock().unwrap();
        if matches!(*admission, Admission::Closed) {
            return None;
        }
        Some(self.tracker.spawn_on(future, &self.handle))
    }

    pub fn initialize_media(&self) {
        let mut admission = self.admission.lock().unwrap();
        if !matches!(*admission, Admission::Open) {
            return;
        }
        *admission = Admission::MediaStarted;
        let cancellation = self.cancellation.clone();
        self.tracker.spawn_on(
            async move {
                // Plugin discovery can perform blocking I/O on first launch.
                let initialization = tokio::task::spawn_blocking(gstreamer::init);
                tokio::select! {
                    _ = cancellation.cancelled() => {
                        tracing::debug!("Media initialization cancelled before completion");
                    }
                    result = initialization => match result {
                        Ok(Ok(())) => tracing::info!(
                            version = %gstreamer::version_string(),
                            "Media runtime initialized"
                        ),
                        Ok(Err(error)) => tracing::error!(
                            domain = %error.domain().as_str(), code = error.code(),
                            "Media runtime initialization failed"
                        ),
                        Err(error) => tracing::error!(
                            cancelled = error.is_cancelled(), panicked = error.is_panic(),
                            "Media initialization task failed"
                        ),
                    }
                }
            },
            &self.handle,
        );
    }

    fn begin_shutdown(&self) {
        // Serialize closure with both spawn_on calls. Wake waiters outside the gate.
        *self.admission.lock().unwrap() = Admission::Closed;
        self.tracker.close();
        self.cancellation.cancel();
    }

    pub fn register_shutdown(&self, app: &mut App) {
        let tasks = self.clone();
        app.on_app_quit(move |_| {
            tasks.begin_shutdown();
            let tracker = tasks.tracker.clone();
            async move {
                tracker.wait().await;
                tracing::info!("Application tasks stopped");
            }
        })
        .detach();
    }
}
