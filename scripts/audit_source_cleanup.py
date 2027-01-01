"""Conservative, read-only Java cleanup candidates; no automatic deletion."""
import argparse
from collections import Counter
from pathlib import Path
import re
import subprocess
import tempfile

IMPORT=re.compile(r'^[ \t]*import\s+(?:static\s+)?([\w.$]+);[ \t]*$',re.M)
TOKEN=re.compile(r'[\w$]+')

def unused_explicit_imports(source):
    # Retain comments/Javadoc and string references. Wildcards are not guessed.
    tokens=Counter(TOKEN.findall(source))
    return [m.group(1) for m in IMPORT.finditer(source)
            if tokens[m.group(1).rsplit(".",1)[-1]]==1]

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--java",default="java")
    p.add_argument("--check-imports",action="store_true",help="Fail if conservative explicit-import candidates remain (does not edit files).")
    args=p.parse_args()
    root=Path(__file__).resolve().parent.parent
    tracked=subprocess.check_output(["git","ls-files","-z","*.java"],cwd=root).decode().split("\0")
    sources=[Path(path) for path in tracked if path]
    texts={path:(root/path).read_text(encoding="utf-8") for path in sources}
    candidates=0
    for path,source in texts.items():
        for name in unused_explicit_imports(source):
            print(f"unused explicit import candidate: {path}: {name}")
            candidates+=1
    with tempfile.TemporaryDirectory(prefix="frame-cleanup-") as scratch:
        paths=Path(scratch)/"sources.txt"
        paths.write_text("\n".join(str(root/path) for path in sources)+"\n",encoding="utf-8")
        output=subprocess.check_output([args.java,str(root/"scripts/PrivateAudit.java"),str(paths)],cwd=root,text=True,encoding="utf-8")
    methods=0;private_candidates=0
    for line in output.splitlines():
        filename,name,start,end=line.split("\t")
        path=Path(filename).relative_to(root)
        methods+=1
        if Counter(TOKEN.findall(texts[path]))[name]==1:
            print(f"private method candidate (review reflection/implicit callers): {path}:{start}-{end}: {name}")
            private_candidates+=1
    print(f"{len(sources)} tracked Java sources; {candidates} explicit import candidates; {methods} private methods, {private_candidates} single-file candidates.")
    if args.check_imports and candidates:raise SystemExit(1)

if __name__=="__main__": main()
