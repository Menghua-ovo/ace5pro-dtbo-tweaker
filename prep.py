#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""构建预处理：把 app 复制到构建目录，并检查是否残留变体标记。"""
import io
import os
import re
import shutil
import sys

MARKER_RE = re.compile(
    r'//#\[/?[A-Z]+\]|/\*#\[/?[A-Z]+\]\*/|<!--#\[/?[A-Z]+\]-->'
)


def main():
    if len(sys.argv) != 3:
        print('usage: prep.py <src_root> <out_root>')
        return 1
    src, dst = sys.argv[1], sys.argv[2]
    if os.path.isdir(dst):
        shutil.rmtree(dst)
    shutil.copytree(src, dst)

    left = 0
    for root, _, files in os.walk(dst):
        for f in files:
            if f.endswith(('.java', '.html', '.js', '.css')):
                t = io.open(os.path.join(root, f), encoding='utf-8').read()
                left += len(MARKER_RE.findall(t))
    print('  leftover markers=%d' % left)
    return 0 if left == 0 else 2


if __name__ == '__main__':
    sys.exit(main())
