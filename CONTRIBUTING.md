# 贡献与提交规范

本项目遵循 [Conventional Commits](https://www.conventionalcommits.org/)，并对 `scope` 字段做**受控白名单**约束。

提交标题格式：

```
<type>(<scope>): <subject>
```

## type

`feat` `fix` `docs` `style` `refactor` `perf` `test` `build` `ci` `chore` `revert`

## scope 白名单（8 项）

`scope` 可省略；一旦填写，必须是下列「代码库区域名词」之一，且**不得与 type 重名**：

| scope | 覆盖范围 |
|---|---|
| `ui` | 界面组件、导航、布局、弹层 |
| `sync` | WebDAV 同步（含快照同步、浏览器书签同步） |
| `share` | 分享、导入导出 |
| `data` | 数据层（DB / 仓库 / 纯函数工具） |
| `widget` | 桌面卡片（含每日笺） |
| `icon` | 图标资源 |
| `spec` | openspec 规格与文档归档 |
| `release` | 版本发布 |

跨区域、细粒度能力或难以归类的提交请**省略 scope**，例如纯文档 `docs: ...`、工程杂项 `chore: ...`、阅读/正文抽取等 reader 系功能 `feat: ...`。

## 示例

```
feat(ui): add floating tabs navigation
fix(sync): keep dirty flag when a bookmark changes during upload
docs(spec): archive webdav-sync with its specs
chore: add commit scope lint tooling
```

## 校验工具

- 规则定义：`commitlint.config.cjs`（`scope-enum` 锁定上述白名单）。
- 提交钩子：`.githooks/commit-msg`，本地启用：

  ```bash
  git config core.hooksPath .githooks
  ```

- 已安装依赖时钩子走 `commitlint`（`npm install` 后 `node_modules/@commitlint/cli` 可用）；
  未安装时回退到内置正则校验，同样拦截越界 scope。