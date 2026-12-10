import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
LOCAL_FILES = {
    'project.config.json', 'project.private.config.json',
    'mini-program/project.config.json', 'mini-program/project.private.config.json',
    'mini-program/config/index.js', 'config/application-local.yml', 'config/application-local.yaml',
}
APP_ID = re.compile(rb'wx[0-9a-fA-F]{16}')
APP_SECRET = re.compile(
    rb'(?i)(?:app[-_]?secret|WX_MINIAPP_APP_SECRET)[\s\"\x27]*[:=][\s\"\x27]*[0-9a-f]{32}')


def violations(name, content):
    if name in LOCAL_FILES:
        return [f'{name}: local configuration must not be tracked']
    found = []
    for number, line in enumerate(content.splitlines(), 1):
        if APP_ID.search(line):
            found.append(f'{name}:{number}: replace the WeChat AppID with a placeholder')
        if APP_SECRET.search(line):
            found.append(f'{name}:{number}: remove the WeChat AppSecret from version control')
    return found


def main():
    names = subprocess.check_output(['git', 'ls-files', '-z'], cwd=ROOT).decode('utf-8').split('\0')
    found = []
    for name in filter(None, names):
        path = ROOT / name
        if path.is_file():
            found.extend(violations(name, path.read_bytes()))
    for item in found:
        print(item)
    print(f'WeChat configuration check: {len(found)} issue(s).')
    return bool(found)


if __name__ == '__main__':
    sys.exit(main())
