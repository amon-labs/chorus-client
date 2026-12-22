mod diagnostics;

use chorus_desktop::application;
use chorus_desktop::runtime::ApplicationRuntime;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let runtime = ApplicationRuntime::new()?;
    let flush_logs = diagnostics::init();
    application::run(runtime.tasks());
    runtime.shutdown();
    flush_logs();
    Ok(())
}
