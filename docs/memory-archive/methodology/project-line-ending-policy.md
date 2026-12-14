---
name: project-line-ending-policy
description: 行尾策略与配方——仓库 .gitattributes（LF 入库 / CRLF 检出、*.sh 保 LF）+ 工作树归一步骤与三个已踩实的陷阱
metadata:
  node_type: memory
  type: project
  originSessionId: sess_2b5062e9-21ee-418e-83b4-1ca64f07a665
---

2026-10-10 起本仓以 `.gitattributes` 钉死行尾（此前没有该文件，行尾行为只取决于各机 `core.autocrlf`；工具直写的文件会在工作树留 LF，实测 112 个 `w/lf` + 2 个 `w/mixed`）：

```
* text=auto eol=crlf      # 仓库内 LF、检出 CRLF
*.sh text eol=lf          # shebang 不能吃 CRLF
*.bash text eol=lf
*.jar/*.zip/*.png/*.gif/*.jpg/*.jpeg/*.ico/*.woff/*.woff2/*.pdf/*.class binary
```

**工作树归一到 CRLF 的配方**（只改工作树字节，索引内容不变）：

1. 取清单：`git -c core.quotePath=false ls-files --eol | grep -aE ' w/(lf|mixed)' | sed 's/^[^\t]*\t//'`（**必须带 `-c core.quotePath=false`**，否则 CJK 路径被转义成八进制串、匹配不上）；
2. 逐个：`perl -i -pe 's/(?<!\r)\n/\r\n/g' "$f"`（**推荐用这条**：只给「前面没有 CR 的换行」补 CR，因此混合行尾能归一，且**末尾缺换行的文件不会被补出裸 CR**）；若只能用 sed，则 `sed -i 's/\r$//' "$f"; sed -i 's/$/\r/' "$f"`，但**末尾无换行的文件会多出一个裸 CR**（见陷阱 1），须事后用 `git status` 挑出来 `git checkout -- <f>` 修；
3. `*.sh` 反向保 LF：`git -c core.quotePath=false ls-files '*.sh' | while IFS= read -r f; do sed -i 's/\r$//' "$f"; done`；
4. 收尾 `git add --renormalize .` 刷新索引 stat 缓存——否则 `git status` 会把刚归一的文件报成假 `M`（内容其实等价，`git diff` 为空）。

**四个已踩实的陷阱**：

- **本机 `sed -i` 会把整个文件的行尾规范化成 LF**（2026-10-10 实测：`printf 'a\r\nb\r\nc\r\n' > t; sed -i '2r x' t` → 输出 `a\nb\nx\nc\n`，CR 全被吃掉）。这就是「改完中文文档就变 LF」的系统性原因（本轮 `sed -i '11r 行文件'` 插入变更记录行后，495 行全变 LF）。**纪律**：内容改动优先用 Edit/Write 工具（实测保留 CRLF）；sed 只用来做行尾转换本身；每次 `sed -i` 改完必须回验 `grep -c $'\r$'` 与 `wc -l` 是否相等，不等就 `sed -i 's/\r$//' f; sed -i 's/$/\r/' f` 归一。
- `git checkout-index -f <file>`（含 `-a`）对「规范化后内容相同」的文件**直接跳过不写**——想靠它统一工作树行尾无效，必须走上面的 sed 路线（或先删文件再 checkout）。
- **末尾无换行的文件会被 `sed 's/$/\r/'` 补出一个裸 CR**（2026-10-10 实测：dev 两个 `docs/开发计划/20260903-*` 计划即此形态——实测**不含 NUL**，早先「含 NUL」的归因是错的）。后果是整文件改写、`git status` 报改、`git ls-files --eol` 显示 `i/-text`。修法：`git checkout -- <f>` 恢复（此后由 git 自己按属性转换，落为 `w/crlf`）。master 侧同批实测 115 个文件中招，同法修净。**判据：`sed -i` 改完必须回验 `grep -c $'\r$'` 与 `wc -l`，并 `git status` 复查有无整文件改写。**
- **裸 CR 的第二个独立来源＝工具给人写的「字面 `\r`」被转义层吃成真字节**（2026-10-10 本轮实测，见 [[pitfall-versioned-file-newline-crlf]] 新增节）：用 heredoc/python 往文档里写「`\r`」两字符时若穿层不当，落盘的是 0x0D。**一个裸 CR 就足以让 git 把全文判成非文本**（`i/-text`），此时 `* text=auto` 归一**完全失效**、`git add` 会把工作树 CRLF 原样入库（表面像「460 行整文件重写」）。**三层排查**：先 `git diff --ignore-cr-at-eol --stat`（骤降=行尾层）→ 再算**裸 CR ＝ `CR总数 − CRLF数`**（只对比 `CRLF vs LF` 看不见它）→ 再看 `git ls-files --eol` 的 `i/-text`。**修复**：该字节换回字面两字符，用不含字面反斜杠的写法（`bytes([13])` / `chr(92).encode()`），改完**跨调用**回读确认（同调用内可能未落盘）。
- 含中文的路径/提交信息不要经 shell 传参（见 [[project-doc-conventions]] 同条：`git add --pathspec-from-file` + `git commit -F`）。

**Why:** 「每次提交都要人工再转 CRLF」是「工具直写 + 仓库无策略文件」的系统性后果，不是偶发；补 `.gitattributes` 后 git 层不再报警、不再出现整文件行尾 diff，工作树是否 CRLF 只影响观感与编辑器。

**How to apply:** 新建/工具写文件后要让工作树也统一，按上面配方走；判断「是否干净」以 `git status` / `git diff` 为准（git 做规范化比较），别只看 `file` 命令的输出。关联 [[project-doc-conventions]]、[[pitfall-master-log-search-wiring-lost]]。
