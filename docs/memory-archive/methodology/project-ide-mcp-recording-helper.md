---
name: project-ide-mcp-recording-helper
description: IDE 内置 MCP Server 辅助录制——接入方式、mcpnav.py 用法、三个参数约束、与
  robot-server/computer-use 的分工
metadata:
  node_type: memory
  type: project
  originSessionId: session_502360ae808bfb35c69ac231233cbe92
---

# IDE 内置 MCP Server 辅助演示录制（2026-10-25 接入并实测）

**用途**：把「准备现场」从坐标点击换成语义调用。**不替代录制**——GIF 要真实的鼠标轨迹与逐帧动画，MCP 是「瞬间完成」，录不出过程。

## 接入

IDE 设置 → **Tools → MCP Server → Enable MCP Server**（弹权限确认框，授予第三方应用读所有打开项目文件 + 触发 IDE 动作 + 执行终端命令）。

- 端点 **`http://127.0.0.1:64342/sse`**——注意**端口从 64442 变成 64342**（未启用时 64442 有监听但全 401）。
- 启用后自动带 token，不再需要手工取；token 在 IDE 凭据库，拿不到明文。
- ZCode 侧：`~/.zcode/cli/config.json` 的 `mcp.servers.idea` 改
  `{"type":"sse","url":"http://127.0.0.1:64342/sse","enabled":true}`，**需重启会话才加载**（不影响 `record/mcpnav.py` 独立使用）。
- 备用客户端：`~/.zcode/cli/mcp_ide.py`（`tools` 列工具 / `call <tool> '<json>'` 调）。

## 录制脚本用法（插件仓 `record/mcpnav.py`）

```python
from mcpnav import open_file, open_paths
open_file("mybatis-plus-demo/src/main/resources/mapper/UserMapper.xml")  # 项目内相对路径
open_paths()   # 当前激活文件 + 全部打开文件，开录前断言没开错
```

**这是最大的提效点**：demo 工程同名文件极多，`Ctrl+Shift+N` + 方向键一轮踩三次（`UserMapper.xml` 开成 `NativeUserMapper.xml`、`UserMapper.java` 开成 mpjdemo 模块的、`UserRepository.java` 方向键落到 `UserMapper.java`），每次都要截图发现再重来。`open_file_in_editor` 吃 `filePath` + `projectPath`，一次到位。

**没有行号参数**——跳行仍用 `goto_line`。

## 三个实测约束

1. **必须传 `projectPath`**，否则「Unable to determine the target project」。
2. **参数名严格**：`open_file_in_editor` 是 `filePath`；`execute_tool` 是 `command`（但要的是工具名不是 action id，调 IDE Action 走不通）；`search_text` 是 `q`。
3. **`needToCheckDs: true` 会超时**（等连接探测/凭据弹窗）。批量建源用 `false`，之后单独 `test_database_connection`。

## 分工（重要）

| | robot-server（8580） | IDE MCP（64342） | computer-use |
|---|---|---|---|
| 组件树/坐标 | ✅ 主窗组件树 + 相对坐标 | ❌ | ❌ **对 IntelliJ 完全无效** |
| 开文件/起应用 | ❌ | ✅ | ❌ |
| 执行 SQL | ❌ | ✅ | ❌ |
| 独立弹窗（balloon / 原生 FileChooser） | ❌ | ❌ | ❌ |

**`computer-use` 对 IntelliJ 无效**（2026-10-25 实测）：IntelliJ 是自绘 Swing，Windows UIA 无障碍树只返回 **7 个元素**（窗口、标题栏、关闭/最大化/最小化、两个系统菜单），编辑器/工具窗/树节点/对话框内部全不可见，退化成「只能按坐标点」，没有语义优势。

## 真机验证产物

用 MCP + 方言闸门修复跑通了「PG 方言 + MySQL 目标源冲突」场景：
- 日志 `runners=0 → remapped exec file to target dialect, retry runners=3`
- 界面弹出三条 PG 源，选中后**执行真的送到库**，返回 PG 原生错误 `[42P01] ERROR: relation "user" does not exist`

**判据**：插件拦截是中文业务文案（`没有与该 SQL 方言（X）匹配的已配置数据源`）；数据库真执行过则是驱动原生错误（`[42P01]` / `[42S02]`）。两者含义完全不同。

相关：[[project-docs-gif-rerecord-1025]]、[[project-dialect-gate-release-on-conflict]]
