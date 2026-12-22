use chorus_desktop::runtime::ApplicationRuntime;
use chorus_desktop::{application, diagnostics};

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let runtime = ApplicationRuntime::new()?;
    let logs = diagnostics::init();
    application::run(runtime.tasks());
    runtime.shutdown();
    logs.shutdown();
    Ok(())
}
