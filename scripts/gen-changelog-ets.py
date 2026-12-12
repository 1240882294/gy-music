#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把 services/server/changelog.json 生成成鸿蒙端可直接编译的常量表。

为什么要有这一步：
    鸿蒙端以前手写了一份 LOCAL_CHANGELOG 兜底，改一次日志要改两个地方，
    结果它停在 0.10.23 再没动过——服务端没升级时，客户端就把旧日志当全部。
    现在日志只有 services/server/changelog.json 一份，构建前生成这里的常量，
    客户端拿它跟服务端返回的并集，服务端滞后也不会出现断档。

用法：
    python3 scripts/gen-changelog-ets.py            # 生成/覆盖
    python3 scripts/gen-changelog-ets.py --check    # 只检查是否最新（CI 用）
"""
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "services/server/changelog.json")
DST = os.path.join(
    ROOT, "clients/harmony/entry/src/main/ets/common/ChangelogData.ets"
)
APP_VER_ETS = os.path.join(
    ROOT, "clients/harmony/entry/src/main/ets/pages/Index.ets"
)


def ver_tuple(v) -> tuple:
    """'0.10.77' -> (0, 10, 77)，非法版本当 0 处理。"""
    try:
        return tuple(int(x) for x in str(v).split("."))
    except (TypeError, ValueError):
        return (0,)


def harmony_app_version():
    """读鸿蒙端的 APP_VERSION。

    服务端 changelog 会记录所有端的改动（比如只改电脑端的 0.10.78/0.10.79），
    鸿蒙如果还停在 0.10.77，就不该把比本机新的日志塞给它，否则「关于」页会显示
    一堆自己根本没有的版本。所以按 APP_VERSION 裁掉更新的条目。
    """
    try:
        with open(APP_VER_ETS, encoding="utf-8") as f:
            for line in f:
                m = re.search(r"const APP_VERSION: string = '([\d.]+)'", line)
                if m:
                    return ver_tuple(m.group(1))
    except OSError:
        pass
    return None


def q(s: str) -> str:
    """ArkTS 单引号字符串：转义反斜杠、单引号和换行。"""
    s = s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n")
    return "'" + s + "'"


def render(data: dict) -> str:
    ceiling = harmony_app_version()
    entries = data.get("history", [])
    if ceiling:
        entries = [e for e in entries if ver_tuple(e.get("version", "0")) <= ceiling]
    lines = [
        "// 由 scripts/gen-changelog-ets.py 从 services/server/changelog.json 生成，请勿手改。",
        "// 客户端用它兜底：服务端 changelog 还停在旧版本时，也能看到自己这版的说明。",
        "// 已按鸿蒙端 APP_VERSION 裁剪，不会出现比本机更新的版本条目。",
        "import { ChangelogEntry } from './Models';",
        "",
        "export const LOCAL_CHANGELOG: ChangelogEntry[] = [",
    ]
    for e in entries:
        lines.append("  {")
        lines.append("    version: %s," % q(str(e.get("version", ""))))
        lines.append("    date: %s," % q(str(e.get("date", ""))))
        lines.append("    title: %s," % q(str(e.get("title", ""))))
        notes = e.get("notes") or []
        if notes:
            lines.append("    notes: [")
            for n in notes:
                lines.append("      %s," % q(str(n)))
            lines.append("    ]")
        else:
            lines.append("    notes: []")
        lines.append("  },")
    lines.append("];")
    lines.append("")
    return "\n".join(lines)


def main() -> int:
    with open(SRC, encoding="utf-8") as f:
        data = json.load(f)
    text = render(data)
    check = "--check" in sys.argv
    if check:
        old = ""
        if os.path.exists(DST):
            with open(DST, encoding="utf-8") as f:
                old = f.read()
        if old != text:
            print("ChangelogData.ets 不是最新，请运行 scripts/gen-changelog-ets.py")
            return 1
        print("ChangelogData.ets 已是最新")
        return 0
    os.makedirs(os.path.dirname(DST), exist_ok=True)
    with open(DST, "w", encoding="utf-8") as f:
        f.write(text)
    print("已生成 %s（%d 个版本）" % (os.path.relpath(DST, ROOT), len(data.get("history", []))))
    return 0


if __name__ == "__main__":
    sys.exit(main())
