"""Measure exact search results and bounded lexical reuse against a previous package."""
import argparse
import json
import os
import statistics
import subprocess
import tempfile
from pathlib import Path
from compare_workbench import metrics, sha256

def run(args):
    jars={"baseline":args.baseline.resolve(strict=True),"candidate":args.candidate.resolve(strict=True)}
    output=args.output.resolve()
    repo=Path(__file__).resolve().parent.parent
    if output==repo or repo in output.parents: raise ValueError("Use an isolated output directory")
    output.mkdir(parents=True,exist_ok=True)
    work=Path(tempfile.mkdtemp(prefix="frame-index-audit-",dir=output))
    classes=work/"classes";classes.mkdir()
    suffix=".exe" if os.name=="nt" else ""
    java,javac=(str(args.java_home.resolve()/"bin"/(n+suffix)) for n in ("java","javac"))
    subprocess.run([javac,"--release","25","-cp",str(jars["baseline"]),"-d",str(classes),str(repo/"scripts/ProjectIndexAuditProbe.java")],check=True,timeout=90)
    rows=[]
    for pair in range(1,args.pairs+1):
        for variant in (("baseline","candidate") if pair%2 else ("candidate","baseline")):
            label=f"{pair}-{variant}"
            proc=subprocess.run([java,"-Xmx256m","-Djava.awt.headless=true","-Duser.home="+str(work/label/"home"),"-cp",os.pathsep.join((str(classes),str(jars[variant]))),"ch.framedev.ui.ProjectIndexAuditProbe",str(work/label/"project")],cwd=work,capture_output=True,text=True,encoding="utf-8",errors="replace",timeout=120)
            (work/(label+".log")).write_text(proc.stdout+"\n"+proc.stderr,encoding="utf-8")
            if proc.returncode: raise RuntimeError(f"{label}: {proc.stderr[-3000:]}")
            result=metrics(proc.stdout,"INDEX_AUDIT")
            if result["matches"]!=100 or result["lexical_symbols"]!=7500: raise RuntimeError("Missing exact results")
            if variant=="candidate" and (result["visited"]!=100 or result["reused"]!=400): raise RuntimeError("Pruning/cache reuse not demonstrated")
            rows.append(dict(pair=pair,variant=variant,**result));print(label,json.dumps(result,sort_keys=True),flush=True)
    summary={variant:{k:round(statistics.median(r[k] for r in rows if r["variant"]==variant),2) for k in rows[0] if k not in ("variant","pair")} for variant in jars}
    (work/"comparison.json").write_text(json.dumps(dict(jar_sha256={name:sha256(p) for name,p in jars.items()},samples=rows,summary=summary),indent=2)+"\n",encoding="utf-8")
    text="## Project index audit\n\n"+ "\n".join(f"- {n}: {json.dumps(s,sort_keys=True)}" for n,s in summary.items())+"\n"
    print(text)
    if args.summary:
        with args.summary.open("a",encoding="utf-8") as out:out.write(text)

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    for name in ("baseline","candidate","java-home","output"):p.add_argument("--"+name,required=True,type=Path)
    p.add_argument("--summary",type=Path)
    p.add_argument("--pairs",type=int,choices=(1,2,3),default=1)
    run(p.parse_args())
