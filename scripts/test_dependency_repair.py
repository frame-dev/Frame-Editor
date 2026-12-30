"""Prove force refresh re-downloads a local fixture, never using a user's shared cache."""
import functools
import hashlib
import http.server
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import threading
import zipfile

SCRIPT = Path(__file__).resolve().parent.parent / "src/main/resources/force-refresh.gradle"

def checked(args, cwd, env=None):
    subprocess.run(list(map(str,args)), cwd=cwd, env=env, check=True)

def main():
    with tempfile.TemporaryDirectory(prefix="frame-repair-") as directory:
        root = Path(directory)
        repo = root / "repo"
        dep = repo / "example/repair/1.0"
        dep.mkdir(parents=True)
        fixture = dep / "repair-1.0.jar"
        with zipfile.ZipFile(fixture,"w") as archive:
            archive.writestr("test.txt","frame test fixture")
        descriptor=dep/"repair-1.0.pom"
        descriptor.write_text("<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>repair</artifactId><version>1.0</version></project>")
        for file in (fixture,descriptor):
            file.with_name(file.name+".sha1").write_text(hashlib.sha1(file.read_bytes()).hexdigest())
        server=http.server.ThreadingHTTPServer(("127.0.0.1",0),functools.partial(http.server.SimpleHTTPRequestHandler,directory=str(repo)))
        threading.Thread(target=server.serve_forever,daemon=True).start()
        url=f"http://127.0.0.1:{server.server_port}/"
        try:
            maven=root/"maven-project";maven.mkdir()
            (maven/"pom.xml").write_text(f"<project xmlns='http://maven.apache.org/POM/4.0.0'><modelVersion>4.0.0</modelVersion><groupId>demo</groupId><artifactId>repair-test</artifactId><version>1.0</version><repositories><repository><id>local-smoke</id><url>{url}</url></repository></repositories><dependencies><dependency><groupId>example</groupId><artifactId>repair</artifactId><version>1.0</version></dependency></dependencies></project>")
            cache=root/"maven-cache";mvn=[shutil.which("mvn"),"-B",f"-Dmaven.repo.local={cache}"]
            prefix="org.apache.maven.plugins:maven-dependency-plugin:3.8.1:"
            checked(mvn+[prefix+"resolve"],maven)
            target=cache/"example/repair/1.0/repair-1.0.jar";target.write_bytes(b"corrupted")
            sentinel=cache/"unrelated.jar";sentinel.write_bytes(b"keep")
            checked(mvn+["-U",prefix+"purge-local-repository","-DreResolve=false","-DactTransitively=true","-DresolutionFuzziness=version"],maven)
            assert not target.exists()
            checked(mvn+["-U",prefix+"resolve"],maven)
            assert target.read_bytes()==fixture.read_bytes() and sentinel.read_bytes()==b"keep"
            print("MAVEN FORCE PURGE AND REDOWNLOAD VERIFIED",flush=True)
            project=root/"gradle-project";project.mkdir()
            (project/"settings.gradle").write_text("rootProject.name='repair-test'")
            (project/"build.gradle").write_text(f"plugins {{ id 'java' }}\nrepositories {{ maven {{ url=uri('{url}'); allowInsecureProtocol=true }} }}\ndependencies {{ implementation 'example:repair:1.0' }}")
            env=dict(os.environ,GRADLE_USER_HOME=str(root/"gradle-home"))
            gradle=[shutil.which("gradle"),"--no-daemon","--no-configuration-cache","--init-script",SCRIPT,"--refresh-dependencies"]
            checked(gradle+["frameResolveDependencies"],project,env)
            cache=root/"gradle-home/caches/modules-2/files-2.1"
            target=next(cache.glob("example/repair/1.0/*/repair-1.0.jar"))
            sentinel=cache/"unrelated.jar";sentinel.write_bytes(b"keep")
            checked(gradle+["framePurgeDependencies"],project,env)
            assert not target.exists() and sentinel.read_bytes()==b"keep"
            checked(gradle+["frameResolveDependencies"],project,env)
            target=next(cache.glob("example/repair/1.0/*/repair-1.0.jar"))
            assert target.read_bytes()==fixture.read_bytes() and sentinel.read_bytes()==b"keep"
            print("GRADLE FORCE PURGE AND REDOWNLOAD VERIFIED",flush=True)
        finally:
            server.shutdown()

if __name__=="__main__":
    main()
