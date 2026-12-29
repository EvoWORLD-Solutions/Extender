#!/usr/bin/env python3
"""print methods of Java/C++ file that read or write a Parcel (comments dropped)
usage: parcelsrc.py <file> [regex of method header]"""
import re,sys
src=open(sys.argv[1],encoding='utf-8').read()
src=re.sub(r'/\*.*?\*/','',src,flags=re.S); src=re.sub(r'(?m)^\s*//.*$','',src); src=re.sub(r'(?m)\s+//[^"\n]*$','',src)
pat=re.compile(sys.argv[2] if len(sys.argv)>2 else r'(writeToParcel|readFromParcel|\(\s*(final )?(android\.os\.)?Parcel \w+(, ClassLoader \w+)?\s*\)|\(Parcel \w+, int \w+\))')
for m in re.finditer(r'(?m)^ {0,8}(?:public |private |protected |static |final |/\* package \*/ |@\w+ )*[\w<>\[\].]* ?\w*\([^;{}=]*\)[^;{}=]*\{',src):
    if not pat.search(m.group(0)): continue
    i=m.end(); d=1
    while d and i<len(src):
        d+= (src[i]=='{')-(src[i]=='}'); i+=1
    print(re.sub(r'\n\s*\n+','\n',src[m.start():i]))
