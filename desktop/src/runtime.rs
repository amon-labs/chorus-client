use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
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
    media_started: Arc<AtomicBool>,
}

impl ApplicationRuntime {
    pub fn new() -> std::io::Result<Self> {
        let runtime = Builder::new_multi_thread().enable_all().build()?;
        let tasks = ApplicationTasks {
            handle: runtime.handle().clone(),
            cancellation: CancellationToken::new(),
            tracker: TaskTracker::new(),
            media_started: Arc::new(AtomicBool::new(false)),
        };
        Ok(Self { runtime, tasks })
    }

    pub fn tasks(&self) -> ApplicationTasks {
        self.tasks.clone()
    }

    pub fn shutdown(self) {
        self.tasks.cancellation.cancel();
        self.tasks.tracker.close();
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
    pub fn handle(&self) -> &Handle {
        &self.handle
    }

    /// Consumer cancellation must never reach siblings or the process.
    pub fn child_token(&self) -> CancellationToken {
        self.cancellation.child_token()
    }

    pub fn spawn<F>(&self, future: F) -> tokio::task::JoinHandle<F::Output>
    where
        F: std::future::Future + Send + 'static,
        F::Output: Send + 'static,
    {
        self.tracker.spawn_on(future, &self.handle)
    }

    pub fn initialize_media(&self) {
        if self
            .media_started
            .compare_exchange(false, true, Ordering::SeqCst, Ordering::SeqCst)
            .is_err()
        {
            return;
        }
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
                        Ok(Err(error)) => tracing::error!(%error, "Media runtime initialization failed"),
                        Err(error) => tracing::error!(%error, "Media initialization task failed"),
                    }
                }
            },
            &self.handle,
        );
    }

    pub fn register_shutdown(&self, app: &mut App) {
        let cancellation = self.cancellation.clone();
        let tracker = self.tracker.clone();
        app.on_app_quit(move |_| {
            cancellation.cancel();
            tracker.close();
            let tracker = tracker.clone();
            async move {
                tracker.wait().await;
                tracing::info!("Application tasks stopped");
            }
        })
        .detach();
    }
}
