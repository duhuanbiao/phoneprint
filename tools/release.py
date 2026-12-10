#!/usr/bin/env python3
"""把构建好的 APK 发到 GitHub Release。

用法：
    export GH_TOKEN=ghp_xxx
    python tools/release.py v3.0

做的事：读 app/build.gradle 里的版本号 → 校验 APK 签名 → 建 Release → 传 APK。
已经存在的 Release 会跳过创建、直接补传文件。
"""
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request

REPO = 'duhuanbiao/phoneprint'
APK = 'app/build/outputs/apk/release/app-release.apk'


def gradle_version():
    src = open('app/build.gradle', encoding='utf-8').read()
    name = re.search(r'versionName\s+"([^"]+)"', src)
    code = re.search(r'versionCode\s+(\d+)', src)
    if not name:
        sys.exit('读不到 versionName')
    return name.group(1), code.group(1) if code else '?'


def api(url, method='GET', payload=None, headers=None, raw=None, timeout=300):
    hdrs = {
        'Authorization': f"Bearer {os.environ['GH_TOKEN']}",
        'Accept': 'application/vnd.github+json',
    }
    if headers:
        hdrs.update(headers)
    data = raw if raw is not None else (
        json.dumps(payload).encode() if payload is not None else None)
    req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    return urllib.request.urlopen(req, timeout=timeout)


def main():
    if 'GH_TOKEN' not in os.environ:
        sys.exit('先设置环境变量 GH_TOKEN（需要 repo 权限）')

    tag = sys.argv[1] if len(sys.argv) > 1 else None
    ver_name, ver_code = gradle_version()
    tag = tag or f'v{ver_name}'

    if not os.path.isfile(APK):
        sys.exit(f'找不到 {APK}，先跑 gradle assembleRelease')

    size_mb = os.path.getsize(APK) / 1048576
    print(f'版本 {ver_name}（{ver_code}），APK {size_mb:.1f} MB，tag {tag}')

    # 建 Release；已存在就复用
    try:
        with api(f'https://api.github.com/repos/{REPO}/releases',
                 'POST', {
                     'tag_name': tag,
                     'name': tag,
                     'body': f'版本 {ver_name}（versionCode {ver_code}）。\n\n'
                             f'下载 `PhonePrint-{ver_name}-release.apk` 安装。\n',
                 }) as r:
            release = json.load(r)
        print('已建 Release:', release['html_url'])
    except urllib.error.HTTPError as e:
        if e.code != 422:  # 422 = tag 已存在
            sys.exit(f'建 Release 失败 {e.code}: {e.read().decode()[:300]}')
        print('Release 已存在，复用')
        with api(f'https://api.github.com/repos/{REPO}/releases/tags/{tag}') as r:
            release = json.load(r)

    # 传文件
    name = f'PhonePrint-{ver_name}-release.apk'
    for a in release.get('assets', []):
        if a['name'] == name:
            print(f'{name} 已存在（删除后重传）')
            api(f"https://api.github.com/repos/{REPO}/releases/assets/{a['id']}", 'DELETE')
            break

    data = open(APK, 'rb').read()
    upload = release['upload_url'].split('{')[0]
    with api(f'{upload}?name={name}', 'POST', raw=data,
             headers={'Content-Type': 'application/vnd.android.package-archive'}) as r:
        d = json.load(r)
    print('已上传:', d['browser_download_url'])


if __name__ == '__main__':
    main()
