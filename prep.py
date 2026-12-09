#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
构建预处理：按 variant 剥离代码块。

标记语法（三种注释风格都支持）：
    //#[FULL]  ...  //#[/FULL]
    /*#[FULL]*/ ... /*#[/FULL]*/
    <!--#[FULL]--> ... <!--#[/FULL]-->
    //#[CHARGE] ... //#[/CHARGE]

    标记必须独占一行（前后允许空白）。
    行内单行用法也支持：/*#[FULL]*/内容/*#[/FULL]*/

用法：
    python prep.py <variant> <src_root> <out_root>

variant: full | chargeonly
"""
import io
import os
import re
import shutil
import sys

FULL = 'FULL'
CHARGE = 'CHARGE'

# 独占一行的开始 / 结束标记
OPEN_RE = re.compile(r'^[ \t]*(?://#\[|/\*#\[|<!--#\[)(?P<tag>[A-Z]+)(?:\]-->|\]-->|\]\*/|\])[ \t]*$')
CLOSE_RE = re.compile(r'^[ \t]*(?://#\[/|/\*#\[/|<!--#\[/)(?P<tag>[A-Z]+)(?:\]-->|\]\*/|\])[ \t]*$')

# 行内：...标记内容标记...
INLINE_RE = re.compile(r'/\*#\[(?P<tag>[A-Z]+)\]\*/(?P<body>.*?)/\*#\[/(?P=tag)\]\*/')
INLINE_RE2 = re.compile(r'<!--#\[(?P<tag>[A-Z]+)\]-->(?P<body>.*?)<!--#\[/(?P=tag)\]-->')
INLINE_RE3 = re.compile(r'//#\[(?P<tag>[A-Z]+)\](?P<body>.*?)//#\[/(?P=tag)\]')


def process_text(text, variant):
    """按 variant 处理标记块。"""
    keep_tag = FULL if variant == 'full' else CHARGE

    # 先处理行内（单行）形式
    def inline_repl(m):
        return m.group('body') if m.group('tag') == keep_tag else ''

    text = INLINE_RE.sub(inline_repl, text)
    text = INLINE_RE2.sub(inline_repl, text)
    text = INLINE_RE3.sub(inline_repl, text)

    # 再处理成块形式（栈式，支持嵌套）
    out = []
    stack = []           # 每层: {'tag':..., 'keep':bool, 'drop':bool, 'origin':'open'|'inline'}
    for line in text.split('\n'):
        m_open = OPEN_RE.match(line)
        m_close = CLOSE_RE.match(line)
        if m_open:
            tag = m_open.group('tag')
            stack.append({'tag': tag, 'keep': (tag == keep_tag)})
            continue
        if m_close:
            tag = m_close.group('tag')
            # 弹出最近的同 tag 层
            for i in range(len(stack) - 1, -1, -1):
                if stack[i]['tag'] == tag:
                    del stack[i]
                    break
            continue
        # 内容行：只要有任意一层是「不保留」就丢弃
        if any(not f['keep'] for f in stack):
            continue
        out.append(line)

    return '\n'.join(out)


def walk_copy(src, dst, variant):
    if os.path.isdir(dst):
        shutil.rmtree(dst)
    for root, dirs, files in os.walk(src):
        rel = os.path.relpath(root, src)
        out_dir = dst if rel == '.' else os.path.join(dst, rel)
        os.makedirs(out_dir, exist_ok=True)
        for f in files:
            sp = os.path.join(root, f)
            dp = os.path.join(out_dir, f)
            if f.endswith(('.java', '.html', '.js')):
                txt = io.open(sp, encoding='utf-8').read()
                txt = process_text(txt, variant)
                io.open(dp, 'w', encoding='utf-8', newline='\n').write(txt)
            else:
                shutil.copy2(sp, dp)


def main():
    if len(sys.argv) != 4:
        print('usage: prep.py <variant> <src_root> <out_root>')
        return 1
    variant, src, dst = sys.argv[1], sys.argv[2], sys.argv[3]
    if variant not in ('full', 'chargeonly'):
        print('bad variant:', variant)
        return 1
    walk_copy(src, dst, variant)

    # 报告残留标记
    left = 0
    for root, _, files in os.walk(dst):
        for f in files:
            if f.endswith(('.java', '.html', '.js')):
                t = io.open(os.path.join(root, f), encoding='utf-8').read()
                left += len(re.findall(r'//#\[/?[A-Z]+\]|/\*#\[/?[A-Z]+\]\*/|<!--#\[/?[A-Z]+\]-->', t))
    print('  variant=%s  leftover markers=%d' % (variant, left))
    return 0 if left == 0 else 2


if __name__ == '__main__':
    sys.exit(main())
