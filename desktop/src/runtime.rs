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
}

impl ApplicationRuntime {
    pub fn new() -> std::io::Result<Self> {
        let runtime = Builder::new_multi_thread().enable_all().build()?;
        let tasks = ApplicationTasks {
            handle: runtime.handle().clone(),
            cancellation: CancellationToken::new(),
            tracker: TaskTracker::new(),
        };
        Ok(Self { runtime, tasks })
    }

    pub fn tasks(&self) -> ApplicationTasks {
        self.tasks.clone()
    }

    pub fn shutdown(self) {
        self.tasks.cancellation.cancel();
        self.tasks.tracker.close();
        self.runtime.shutdown_timeout(Duration::from_secs(1));
    }
}

impl ApplicationTasks {
    pub fn initialize_media(&self) {
        let cancellation = self.cancellation.clone();
        self.tracker.spawn_on(
            async move {
                // Plugin discovery can perform blocking I/O on first launch.
                let initialization = tokio::task::spawn_blocking(gstreamer::init);
                tokio::select! {
                    _ = cancellation.cancelled() => {}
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
