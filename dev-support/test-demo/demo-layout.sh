#!/usr/bin/env bash
# T-DemoLayoutSync — demo 仓物理分层的 Bash 读取器（由 setup-test-env.sh / run-e2e.sh source）。
# 权威表：dev-support/test-demo/demo-layout.tsv。模块清单只在表里，本文件不复制。
# 探测规则与 Kotlin DemoLayout.kt / Python demo_layout.py 一致。

DEMO_LAYOUT_FILE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/demo-layout.tsv"

demo_layout_family() {
  awk -F '\t' -v m="$1" '$1 == m { print $2; exit }' "$DEMO_LAYOUT_FILE"
}

# 用法：demo_layout_rel <demoRoot> <module> [相对路径片段...]
# 新布局输出 <family>/<module>/...；旧布局输出 <module>/...
demo_layout_rel() {
  local root="$1" module="$2" fam nested tail
  shift 2
  fam="$(demo_layout_family "$module")"
  if [ -z "$fam" ]; then
    printf 'demo 布局表未登记模块: %s\n' "$module" >&2
    return 1
  fi
  nested="$root/$fam/$module"
  if [ -d "$nested" ]; then
    printf '%s/%s' "$fam" "$module"
  else
    printf '%s' "$module"
  fi
  for tail in "$@"; do
    [ -n "$tail" ] && printf '/%s' "$tail"
  done
  printf '\n'
}
