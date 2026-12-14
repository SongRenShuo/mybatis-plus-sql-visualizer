---
name: reference-docs-deploy-cloudflare-token
description: 文档站部署（npm run deploy）在非交互环境缺 CLOUDFLARE_API_TOKEN 而失败——token 在仓库根 .cf-token（53 字符），导出该环境变量后重跑 wrangler 即成功；含线上验证做法
metadata:
  node_type: memory
  type: reference
  originSessionId: session_e78fc4db18e9fe0ea0e501cef4f21a12
---

# 文档站部署：`npm run deploy` 的 token 从哪来（2026-10-27 实测）

## 症状

`mybatis-plus-sql-visualizer-docs` 里跑 `npm run deploy`，构建与 pagefind 全过，最后 wrangler 一步失败：

```
X [ERROR] In a non-interactive environment, it's necessary to set a
CLOUDFLARE_API_TOKEN environment variable for wrangler to work.
```

退出码仍是 0（`npm run deploy` 是 `a && b && c && wrangler ...` 串联，日志里能看 ERROR，但脚本层面不报错）——**只看退出码会误判部署成功**。

## 解

token 已存在仓库根 **`.cf-token`**（54 字节文件，去掉换行后 53 字符）。导出后直接重跑 wrangler，不必重跑整个 deploy：

```bash
export CLOUDFLARE_API_TOKEN="$(tr -d '\r\n' < .cf-token)"
npx wrangler pages deploy .vitepress/dist \
  --project-name sql-visualizer-docs --branch main --commit-dirty=true
```

成功输出末行形如 `✨ Deployment complete! Take a peek over at https://<hash>.sql-visualizer-docs.pages.dev`。

**注意 `deploy` 脚本本身不读这个文件**——它依赖环境变量，所以每次新 shell 都要先 export。

## 部署后必须做的线上验证（不能只看部署日志）

2026-10-27 实测用的四条，任一条不过就说明没真正生效或缓存未刷：

1. 目标页 `curl -o file.html -w "%{http_code}"` 取 200；
2. 新文案 grep 命中数 ≥1、旧文案计数为 0（例：`不发使用数据` vs `无遥测`）；
3. 换掉的图片 URL 返回 200，且 `PIL.Image.open` 读出的尺寸与本地文件一致；
4. 首取可能命中旧 CDN，必要时重试 2~3 次。

走本地代理（`-x http://127.0.0.1:7890`）访问 `https://sql-visualizer.jvtools.cn` 正常。

关联：[[project-website]]、[[project-wechat-article-20261026]]
