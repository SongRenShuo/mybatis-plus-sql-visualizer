#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""SEC-10 更新包 Ed25519 签名工具（本机 / CI 发布用；**不自动改 update.json**）。

对一个更新包 zip 的**全字节**做 detached Ed25519 签名，输出 Base64 签名，以及可直接粘进
`update/update.json` 的 `"signature": "..."` 行。签名值由用户发版时手工填入 update.json
（与 sha256 的填值方式一致），本脚本绝不改写任何清单文件。

密钥来源优先级：
  1. `--key <pem 路径>`
  2. 环境变量 `UPDATE_SIGNING_KEY`（**Base64 编码的 PEM**，decode 后当 PEM；CI 走这条）
  3. 默认 `<repo>/.local/update-signing-key.pem`

签名实现：优先用 `cryptography`（Ed25519PrivateKey.sign），缺失时回落
`openssl pkeyutl -sign -rawin`。私钥只按上述来源读取，绝不打印。

用法：
  python dev-support/sign-update-zip.py build/distributions/xxx.zip
  python dev-support/sign-update-zip.py xxx.zip --key .local/update-signing-key.pem
  python dev-support/sign-update-zip.py xxx.zip --print-json
  UPDATE_SIGNING_KEY="$(base64 -w0 .local/update-signing-key.pem)" \\
      python dev-support/sign-update-zip.py xxx.zip --print-json

退出码：0 成功 / 2 用法、密钥或文件错误。
"""
import argparse
import base64
import json
import os
import subprocess
import sys
import tempfile

sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # L71：CI Windows runner 默认 cp1252


def die(msg):
    """错误统一走这里：打 stderr 并以退出码 2 结束（与文档一致）。"""
    sys.stderr.write(str(msg) + "\n")
    raise SystemExit(2)


def repo_root():
    """dev-support/ 的上一级即仓库根。"""
    return os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def _decode_env_pem(raw):
    """把环境变量里的 Base64（单行，可能无尾随 padding）解回 PEM 字节。"""
    s = "".join(raw.split())
    pad = "=" * (-len(s) % 4)
    try:
        return base64.b64decode(s + pad, validate=False)
    except Exception as e:  # noqa: BLE001 —— 统一转成可读错误给使用者
        die(f"[sign-update-zip] UPDATE_SIGNING_KEY 不是合法 Base64：{e}")


def load_pem(key_path):
    """按优先级返回 (私钥 PEM 字节, 来源说明)。"""
    if key_path:
        if not os.path.isfile(key_path):
            die(f"[sign-update-zip] --key 指定的私钥不存在：{key_path}")
        with open(key_path, "rb") as f:
            return f.read(), f"--key {key_path}"

    env = os.environ.get("UPDATE_SIGNING_KEY")
    if env and env.strip():
        return _decode_env_pem(env), "env UPDATE_SIGNING_KEY"

    default_path = os.path.join(repo_root(), ".local", "update-signing-key.pem")
    if os.path.isfile(default_path):
        with open(default_path, "rb") as f:
            return f.read(), default_path

    die(
        "[sign-update-zip] 找不到私钥：用 --key 指定，或设 UPDATE_SIGNING_KEY（Base64 的 PEM），"
        f"或放到默认路径 {default_path}"
    )


def sign_with_cryptography(pem_bytes, data):
    """cryptography 实现（已装 51.x）；非 Ed25519 私钥直接报错。"""
    from cryptography.hazmat.primitives.serialization import load_pem_private_key
    from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

    key = load_pem_private_key(pem_bytes, password=None)
    if not isinstance(key, Ed25519PrivateKey):
        die("[sign-update-zip] 私钥不是 Ed25519（请提供 Ed25519 私钥 PEM）")
    return key.sign(data)


def sign_with_openssl(pem_bytes, data):
    """openssl pkeyutl -sign -rawin 回落实现（cryptography 缺失时）。"""
    with tempfile.TemporaryDirectory() as td:
        key_path = os.path.join(td, "key.pem")
        data_path = os.path.join(td, "data.bin")
        with open(key_path, "wb") as f:
            f.write(pem_bytes)
        with open(data_path, "wb") as f:
            f.write(data)
        try:
            out = subprocess.run(
                ["openssl", "pkeyutl", "-sign", "-rawin", "-inkey", key_path, "-in", data_path],
                check=True,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
            )
        except FileNotFoundError:
            die("[sign-update-zip] 既没有 cryptography 也没有 openssl，无法签名")
        except subprocess.CalledProcessError as e:
            die(
                "[sign-update-zip] openssl 签名失败：" + e.stderr.decode("utf-8", "replace").strip()
            )
        return out.stdout


def sign_bytes(pem_bytes, data):
    try:
        return sign_with_cryptography(pem_bytes, data)
    except ImportError:
        return sign_with_openssl(pem_bytes, data)


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="对更新包 zip 做 detached Ed25519 签名（SEC-10），输出 Base64 与 update.json 行。"
    )
    parser.add_argument("zip", help="待签名的更新包 zip 路径")
    parser.add_argument("--key", help="Ed25519 私钥 PEM 路径（优先级最高）")
    parser.add_argument(
        "--print-json",
        action="store_true",
        help='只输出 JSON：{"signature": "<base64>"}（CI 机读用）',
    )
    args = parser.parse_args(argv)

    if not os.path.isfile(args.zip):
        die(f"[sign-update-zip] zip 不存在：{args.zip}")

    pem_bytes, source = load_pem(args.key)
    with open(args.zip, "rb") as f:
        data = f.read()
    signature = base64.b64encode(sign_bytes(pem_bytes, data)).decode("ascii")

    if args.print_json:
        sys.stdout.write(json.dumps({"signature": signature}) + "\n")
        return 0

    zip_name = os.path.basename(args.zip)
    print(f"# SEC-10 更新包 Ed25519 detached 签名")
    print(f"# 文件：{zip_name}（{len(data)} 字节）")
    print(f"# 私钥来源：{source}")
    print()
    print("Base64 签名：")
    print(signature)
    print()
    print('可粘贴进 update/update.json 的行（signature 字段）：')
    print(f'"signature": "{signature}"')
    return 0


if __name__ == "__main__":
    sys.exit(main())
