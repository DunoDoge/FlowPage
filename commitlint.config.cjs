// 提交信息规范：type 与 scope 均受控，scope 白名单须与 CONTRIBUTING.md 保持同步。
// scope 可省略（省略即表示跨区域/普通文档等）；一旦填写必须是白名单内的区域名词。
module.exports = {
  extends: ['@commitlint/config-conventional'],
  rules: {
    'type-enum': [
      2,
      'always',
      ['feat', 'fix', 'docs', 'style', 'refactor', 'perf', 'test', 'build', 'ci', 'chore', 'revert']
    ],
    'scope-enum': [
      2,
      'always',
      ['ui', 'sync', 'share', 'data', 'widget', 'icon', 'spec', 'release']
    ],
    'scope-case': [2, 'always', 'lower-case'],
    'subject-case': [0],
    'header-max-length': [2, 'always', 100]
  }
}