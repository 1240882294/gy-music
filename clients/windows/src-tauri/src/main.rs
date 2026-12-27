// GY Music · Windows 客户端入口
//
// 这个壳负责开窗口、托盘常驻、放行外部链接、把版本号暴露给前端。
// UI 全部在 ../ui 里，Android / 鸿蒙共用同一套设计语言。

#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use tauri::{
    menu::{Menu, MenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    Manager, WindowEvent,
};

#[tauri::command]
fn app_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

/// 判断当前是否为内网地址，前端用它决定要不要显示"内网直连"角标
#[tauri::command]
fn is_lan(host: String) -> bool {
    let h = host.split(':').next().unwrap_or("");
    h.starts_with("192.168.")
        || h.starts_with("10.")
        || h.starts_with("127.")
        || h == "localhost"
        || (h.starts_with("172.") && {
            // 172.16.0.0 – 172.31.255.255
            h.split('.')
                .nth(1)
                .and_then(|s| s.parse::<u8>().ok())
                .map(|n| (16..=31).contains(&n))
                .unwrap_or(false)
        })
}

/// 把前端下载好的安装包落盘并直接启动。
///
/// 桌面端没有浏览器的"下载完成后点一下"这套流程：WebView 里的 <a download>
/// 有的版本直接不生效。所以走一条本地命令——写到临时目录，再拉起安装程序。
/// 安装包很小（2MB 级），走 IPC 传字节比在 Rust 侧再加一个 HTTP 客户端省事。
#[tauri::command]
fn install_update(app: tauri::AppHandle, data: Vec<u8>, name: String) -> Result<String, String> {
    if data.is_empty() {
        return Err("安装包是空的".into());
    }
    let mut dir = std::env::temp_dir();
    dir.push("gy-music-update");
    std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;

    // 文件名来自服务端清单，只留安全字符，别让它跳出临时目录
    let safe: String = name
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '.' || c == '-' || c == '_' {
                c
            } else {
                '_'
            }
        })
        .collect();
    let file = if safe.is_empty() {
        "gy-music-setup.exe".to_string()
    } else {
        safe
    };
    let path = dir.join(file);
    std::fs::write(&path, &data).map_err(|e| e.to_string())?;

    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;

        // 必须先把本进程退掉：GY Music 是托盘常驻，点叉号不退出，
        // 安装包覆盖 gy-music.exe 时文件仍被占用，NSIS 会卡在
        // "应用正在运行请关闭" 或直接跳过替换，结果就是「点了更新却还是旧版本」。
        // 这里交给 cmd 延迟约 1 秒拉起安装程序，随后立刻退出应用，文件锁随之释放。
        //
        // 注意不能把整条命令塞进 .arg()：Rust 在 Windows 上会为含空格的参数自动
        // 加引号，并把内部引号转义成 \"，而 cmd.exe 不认这种转义，`start "" "路径"`
        // 会被解析坏，弹出「Windows 找不到 '\'」报错，还带一条空 cmd 黑框。
        // 用 raw_arg 传未经处理的命令行，配 CREATE_NO_WINDOW 隐藏控制台窗口。
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        let target = path.to_string_lossy().replace('"', "");
        // ping 只作延时（约 1 秒），不依赖控制台输入；timeout 在无控制台时可能直接失败
        let line = format!("/C ping -n 2 127.0.0.1 >NUL & start \"\" \"{target}\"");
        std::process::Command::new("cmd")
            .raw_arg(line)
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .map_err(|e| format!("启动安装程序失败：{e}"))?;
        let handle = app.clone();
        std::thread::spawn(move || {
            // 留一点时间让 IPC 回执送到前端，再退出释放 exe 文件锁
            std::thread::sleep(std::time::Duration::from_millis(600));
            handle.exit(0);
        });
    }
    Ok(path.to_string_lossy().to_string())
}

/// 把主窗口叫回来：从托盘、从任务栏点击都走这里。
fn show_main(app: &tauri::AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
}

fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_shell::init())
        .plugin(tauri_plugin_dialog::init())
        .invoke_handler(tauri::generate_handler![app_version, is_lan, install_update])
        .setup(|app| {
            // 单实例：第二次启动只聚焦已有窗口，避免出现两个播放器抢音频设备
            #[cfg(desktop)]
            {
                if let Some(w) = app.get_webview_window("main") {
                    let _ = w.set_focus();
                }
            }

            // 托盘常驻：点叉号只是收起来，右键托盘才有「退出 GY Music」。
            // 播放器是长期开着的程序，误点一次叉号就把音乐掐了很恼人。
            let show_i = MenuItem::with_id(app, "show", "显示主窗口", true, None::<&str>)?;
            let quit_i = MenuItem::with_id(app, "quit", "退出 GY Music", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&show_i, &quit_i])?;

            let mut tray = TrayIconBuilder::new()
                .tooltip("GY Music")
                .menu(&menu)
                // 左键点图标 = 显示窗口，菜单留给右键
                .show_menu_on_left_click(false)
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "show" => show_main(app),
                    "quit" => app.exit(0),
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        show_main(tray.app_handle());
                    }
                });
            if let Some(icon) = app.default_window_icon() {
                tray = tray.icon(icon.clone());
            }
            tray.build(app)?;

            // 关窗拦截：第一次点叉号只缩到任务栏，音乐继续放；
            // 已经缩下去了，再从任务栏右键「关闭窗口」就会真的退出。
            // （Windows 的关闭请求不带来源，只能靠窗口当前是否最小化来分辨这两步）
            if let Some(w) = app.get_webview_window("main") {
                let win = w.clone();
                w.on_window_event(move |event| {
                    if let WindowEvent::CloseRequested { api, .. } = event {
                        if win.is_minimized().unwrap_or(false) {
                            return;
                        }
                        api.prevent_close();
                        let _ = win.minimize();
                    }
                });
            }

            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("error while running GY Music");
}
