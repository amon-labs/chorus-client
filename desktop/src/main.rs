use chorus_desktop::application;
use chorus_desktop::runtime::ApplicationRuntime;
use tracing_subscriber::EnvFilter;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    tracing_subscriber::fmt()
        .with_env_filter(
            EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info")),
        )
        .init();

    let runtime = ApplicationRuntime::new()?;
    application::run(runtime.tasks());
    runtime.shutdown();

    Ok(())
}
