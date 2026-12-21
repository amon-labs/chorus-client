use gpui_kit::{
    component::{
        label::Label,
        theme::{ActiveTheme, Theme},
    },
    *,
};

use crate::runtime::ApplicationTasks;

const APPLICATION_ID: &str = "love.amon.chorus.desktop";
const APPLICATION_NAME: &str = "Chorus Desktop";
const VERSION: &str = match option_env!("CHORUS_DESKTOP_VERSION") {
    Some(version) => version,
    None => concat!(env!("CARGO_PKG_VERSION"), "-dev"),
};
const COMMIT: &str = match option_env!("CHORUS_GIT_COMMIT_SHA") {
    Some(commit) => commit,
    None => "unknown",
};

actions!(chorus, [Quit]);

struct Workspace;

impl Render for Workspace {
    fn render(&mut self, _: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        div()
            .size_full()
            .flex()
            .items_center()
            .justify_center()
            .bg(cx.theme().background)
            .child(Label::new("Chorus").text_xl())
    }
}

pub fn run(tasks: ApplicationTasks) {
    tracing::info!(
        version = VERSION,
        commit = COMMIT,
        "Starting Chorus Desktop"
    );

    gpui_kit::application()
        .with_assets(assets::Assets)
        .with_quit_mode(QuitMode::LastWindowClosed)
        .run(move |cx| {
            cx.set_app_identity(APPLICATION_ID, APPLICATION_NAME);
            gpui_kit::init(cx);
            tasks.register_shutdown(cx);
            tasks.initialize_media();

            cx.on_action(|_: &Quit, cx| cx.quit());
            #[cfg(target_os = "macos")]
            cx.bind_keys([KeyBinding::new("cmd-q", Quit, None)]);
            #[cfg(not(target_os = "macos"))]
            cx.bind_keys([KeyBinding::new("ctrl-q", Quit, None)]);
            cx.set_menus([
                Menu::new(APPLICATION_NAME).items([MenuItem::action("Quit Chorus Desktop", Quit)])
            ]);

            let options = WindowOptions {
                window_bounds: Some(WindowBounds::Windowed(Bounds::centered(
                    None,
                    size(px(960.), px(640.)),
                    cx,
                ))),
                window_min_size: Some(size(px(480.), px(320.))),
                titlebar: Some(TitlebarOptions {
                    title: Some(APPLICATION_NAME.into()),
                    ..Default::default()
                }),
                app_id: Some(APPLICATION_ID.into()),
                ..Default::default()
            };

            let window = gpui_kit::open_window(options, cx, |window, cx| {
                Theme::sync_system_appearance(Some(window), cx);
                window
                    .observe_window_appearance(|window, cx| {
                        Theme::sync_system_appearance(Some(window), cx);
                    })
                    .detach();
                cx.new(|_| Workspace)
            });
            cx.spawn(async move |cx| {
                if let Err(error) = window.await {
                    tracing::error!(%error, "Failed to open the Desktop workspace");
                    cx.update(|cx| cx.quit());
                }
            })
            .detach();
            cx.activate(true);
        });
}
