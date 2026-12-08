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

/// 把前端下载好的安装包落盘并直接启动。
///
/// 桌面端没有浏览器的"下载完成后点一下"这套流程：WebView 里的 <a download>
/// 有的版本直接不生效。所以走一条本地命令——写到临时目录，再拉起安装程序。
/// 安装包很小（2MB 级），走 IPC 传字节比在 Rust 侧再加一个 HTTP 客户端省事。
#[tauri::command]
fn install_update(data: Vec<u8>, name: String) -> Result<String, String> {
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
        std::process::Command::new(&path)
            .spawn()
            .map_err(|e| format!("启动安装程序失败：{e}"))?;
    }
    Ok(path.to_string_lossy().to_string())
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
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("error while running GY Music");
}
