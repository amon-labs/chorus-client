use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use chorus_desktop::runtime::ApplicationRuntime;

#[test]
fn runtime_tracks_and_completes_spawned_tasks() -> Result<(), Box<dyn std::error::Error>> {
    let runtime = ApplicationRuntime::new()?;
    let tasks = runtime.tasks();
    let ran = Arc::new(AtomicBool::new(false));
    let ran_clone = ran.clone();

    let handle = tasks
        .spawn(async move {
            tokio::time::sleep(Duration::from_millis(20)).await;
            ran_clone.store(true, Ordering::SeqCst);
        })
        .expect("task should be admitted");

    runtime.block_on(handle)?;
    assert!(ran.load(Ordering::SeqCst));
    runtime.shutdown();
    Ok(())
}

#[test]
fn runtime_cancellation_propagates_on_shutdown() -> Result<(), Box<dyn std::error::Error>> {
    let runtime = ApplicationRuntime::new()?;
    let tasks = runtime.tasks();
    let observed_cancellation = Arc::new(AtomicBool::new(false));
    let observed_clone = observed_cancellation.clone();
    let token = tasks.child_token();

    tasks.spawn(async move {
        tokio::select! {
            _ = token.cancelled() => {
                observed_clone.store(true, Ordering::SeqCst);
            }
            _ = tokio::time::sleep(Duration::from_secs(5)) => {}
        }
    });

    runtime.shutdown();
    assert!(observed_cancellation.load(Ordering::SeqCst));
    Ok(())
}

#[test]
fn runtime_shutdown_bounds_uncooperative_task() -> Result<(), Box<dyn std::error::Error>> {
    let runtime = ApplicationRuntime::new()?;
    let tasks = runtime.tasks();

    tasks.spawn(async move {
        tokio::time::sleep(Duration::from_secs(10)).await;
    });

    let start = std::time::Instant::now();
    runtime.shutdown();
    let elapsed = start.elapsed();
    assert!(
        elapsed < Duration::from_secs(3),
        "shutdown took too long: {elapsed:?}"
    );
    Ok(())
}

#[test]
fn media_initialization_is_idempotent() -> Result<(), Box<dyn std::error::Error>> {
    let runtime = ApplicationRuntime::new()?;
    let tasks = runtime.tasks();
    tasks.initialize_media();
    tasks.initialize_media();
    runtime.shutdown();
    Ok(())
}

#[test]
fn cancellation_flows_down_only() -> Result<(), Box<dyn std::error::Error>> {
    let runtime = ApplicationRuntime::new()?;
    let tasks = runtime.tasks();
    let window = tasks.child_token();
    let sibling = tasks.clone().child_token();
    window.cancel();
    assert!(!sibling.is_cancelled());
    let later = tasks.child_token();
    assert!(!later.is_cancelled());
    runtime.shutdown();
    assert!(sibling.is_cancelled());
    assert!(later.is_cancelled());
    assert!(tasks.child_token().is_cancelled());
    Ok(())
}

#[test]
fn task_admission_closed_on_shutdown() -> Result<(), Box<dyn std::error::Error>> {
    let runtime = ApplicationRuntime::new()?;
    let tasks = runtime.tasks();
    let admitted = tasks.spawn(async {});
    assert!(admitted.is_some());
    runtime.shutdown();
    let rejected = tasks.spawn(async {});
    assert!(rejected.is_none());
    Ok(())
}
