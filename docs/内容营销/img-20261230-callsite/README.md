# 调用处导航预览（FR-0063）实机素材

2026.12.28 正式版两个新功能「调用处跳转图标（上一层）」「调用处预览图标」的实机截图，供 AI2CC 文章与文档站复用。按 `ide-demo-gif` skill 的装置与交付规范录制：262 沙盒（`MPSV-MasterMerge-Smoke262`）+ 录制区域 `(285,26,1354,974)` + 裁窗框 6px + PNG/WebP 双格式（静态截图转 WebP，文档站引用 `.webp`）。

## 素材清单

| 文件 | 内容 | 文章/文档站用途 |
|---|---|---|
| `callsite-zoom.png/.webp` | 255–259 行 + 257 行 gutter 两枚图标（左紫色 Q 预览、右红色跳转箭头）2× 放大 | **文章主图**，一眼看清「调用处两枚图标」 |
| `callsite-settings.png/.webp` | Settings → Tools → SQL Visualizer → UI and Actions 完整设置页，两枚新开关勾选态 | **文章设置图**，给出开关位置与名称 |
| `callsite-gutter.png/.webp` | 完整 IDE 画面，257 行两枚图标 + 完整上下文 | 文档站整屏示意 |
| `callsite-preview.png/.webp` | 点左图标弹出的「SQL Visualizer - SQL 预览」，头行 `预览解析用 ID: select.selectUserListByXml`，动态条件 3 项 + 参数 3 项 + 完整 SQL 18 行 | 文档站「预览」步骤图 |
| `callsite-jump.png/.webp` | 点右图标跳到 `UserMapper.xml:25:17`，光标落在 `selectUserListByXml` id 上 | 文档站「跳转」步骤图 |

## demo 用例与复现步骤

- 工程：`F:/code/Java/Gitee/SongRenShuo/mybatis-plus-sql-visualizer-demo/mybatis-visualizer-group-orm/mybatis-plus-demo`
- 文件：`src/main/java/cn/song/mybatisplusdemo/service/impl/UserServiceImpl.java` 第 **257 行** `return this.baseMapper.selectUserListByXml(username, status, age);`
- 跳转落点：`src/main/resources/mapper/UserMapper.xml` 第 **25 行** `<select id="selectUserListByXml" resultMap="BaseResultMap">`
- 两个开关（**默认关**）：Settings → Tools → SQL Visualizer → UI and Actions，「在调用处也显示预览图标（上一层）」「在调用处也显示跳转图标（上一层）」；沙盒预置键 `callSiteSqlPreviewEnabled` / `callSiteNavIconEnabled`（见 `.local/start-master-merge-smoke-262.ps1`）
- 录制前先配 Project SDK 消掉顶部黄条、关目录树、清通知弹窗，鼠标移开避免补全浮窗入镜

## 文档站引用

静态图直接引用 `.webp`（如 `/demo/callsite-zoom.webp`）；若做动图走 `deliver.py` 产 GIF+MP4+WebP 三件套，`GifPlayer` 组件 `src` 传 `.gif` 自动推导 `.mp4` 并回退。
