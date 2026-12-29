#!/usr/bin/env python3
"""smalishort.py <file.smali> [method-regex]: short view of methods in smali: calls, fields, constants, branches
no method = only list of methods with length"""
import re, sys

def short(t):
    t = re.sub(r'L(?:[\w$]+/)*([\w$-]+);', r'\1 ', t)
    return re.sub(r'\s+', ' ', t).strip()

text = open(sys.argv[1], encoding='utf-8').read()
want = re.compile(sys.argv[2]) if len(sys.argv) > 2 else None
for m in re.finditer(r'^\.method (.*?)$(.*?)^\.end method', text, re.S | re.M):
    head, body = m.group(1), m.group(2)
    name = re.search(r'([\w$<>]+)\(', head).group(1)
    if not want:
        print(len(body.splitlines()), short(head))
        continue
    if not want.fullmatch(name):
        continue
    print('\n###', short(head))
    for line in body.splitlines():
        line = line.strip()
        if not line or re.match(r'\.(line|locals|prologue|local|end|param|registers|restart|catch)|move-(?!exception)|nop|check-cast|:try|goto|new-instance|monitor', line):
            continue
        if re.search(r'StringBuilder;->|Log;->|Rlog;->|->(log|dbg|d)\(', line):
            continue
        print(' ', short(line))
