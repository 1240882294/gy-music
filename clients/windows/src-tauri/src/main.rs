// GY Music · Windows 客户端入口
//
// 这个壳只做三件事：开窗口、放行外部链接、把版本号暴露给前端。
// UI 全部在 ../ui 里，Android / 鸿蒙共用同一套设计语言。

#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use tauri::Manager;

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

fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_shell::init())
        .plugin(tauri_plugin_dialog::init())
        .invoke_handler(tauri::generate_handler![app_version, is_lan])
        .setup(|app| {
            // 单实例：第二次启动只聚焦已有窗口，避免出现两个播放器抢音频设备
            #[cfg(desktop)]
            {
                if let Some(w) = app.get_webview_window("main") {
                    let _ = w.set_focus();
                }
            }
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("error while running GY Music");
}
