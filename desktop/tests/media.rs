use gst::prelude::*;
use gstreamer as gst;

#[test]
fn native_media_pipeline_shares_an_output_clock() -> Result<(), Box<dyn std::error::Error>> {
    gst::init()?;
    let pipeline = gst::parse::launch(
        "audiomixer name=mix ! audioconvert ! scaletempo ! fakesink sync=true \
         audiotestsrc num-buffers=8 freq=440 ! mix. \
         audiotestsrc num-buffers=8 freq=660 ! mix.",
    )?
    .downcast::<gst::Pipeline>()
    .expect("pipeline");
    pipeline.set_state(gst::State::Playing)?;
    let bus = pipeline.bus().expect("pipeline bus");
    let terminal = bus.timed_pop_filtered(
        gst::ClockTime::from_seconds(10),
        &[gst::MessageType::Eos, gst::MessageType::Error],
    );
    let clock = pipeline.clock();
    pipeline.set_state(gst::State::Null)?;
    assert!(clock.is_some(), "pipeline must select one clock");
    assert!(
        matches!(
            terminal.as_ref().map(|message| message.view()),
            Some(gst::MessageView::Eos(_))
        ),
        "expected EOS, got {terminal:?}"
    );
    Ok(())
}
