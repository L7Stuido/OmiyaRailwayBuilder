"""Generate compile-only Mojang names from an Axiom Fabric JAR; never substitutes for Connector runtime validation."""
from pathlib import Path
import os
import shutil
import argparse
import hashlib
import json
import subprocess
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('input', type=Path)
parser.add_argument('--java', type=Path, default=Path(os.environ['JAVA_HOME'])/'bin'/('java.exe' if os.name=='nt' else 'java') if os.environ.get('JAVA_HOME') else Path(shutil.which('java') or 'java'))
parser.add_argument('--gradle-cache', type=Path, default=Path(os.environ.get('GRADLE_USER_HOME',Path.home()/'.gradle'))/'caches')
parser.add_argument('--output', type=Path, required=True)
args = parser.parse_args()
cache = args.gradle_cache
import urllib.request
import tempfile

args.output.mkdir(parents=True, exist_ok=True)
work = args.output/'inputs'
work.mkdir(exist_ok=True)

def download(url, path, sha1=None):
    if path.is_file() and (sha1 is None or hashlib.sha1(path.read_bytes()).hexdigest()==sha1):
        return path
    with urllib.request.urlopen(url, timeout=90) as response:
        data = response.read()
    if sha1 and hashlib.sha1(data).hexdigest()!=sha1:
        raise ValueError(f"Checksum mismatch for {url}")
    with tempfile.NamedTemporaryFile(dir=work, delete=False) as tmp:
        tmp.write(data)
    Path(tmp.name).replace(path)
    return path

deps = []
for group, name, version in [('net.fabricmc','tiny-remapper','0.14.0'), ('net.fabricmc','mapping-io','0.8.0')]+[
        ('org.ow2.asm', name, '9.8') for name in ('asm','asm-commons','asm-tree','asm-util','asm-analysis')]:
    filename=f'{name}-{version}.jar'
    found=list(cache.glob(f'modules-2/files-2.1/{group}/{name}/{version}/*/{filename}'))
    repo='https://maven.fabricmc.net' if group=='net.fabricmc' else 'https://repo.maven.apache.org/maven2'
    deps.append(found[0] if found else download(f"{repo}/{group.replace('.','/')}/{name}/{version}/{filename}",work/filename))
classpath=os.pathsep.join(map(str,deps))
loom=cache/'fabric-loom/1.21.1'
mapping=work/'joined.tiny'
intermediary=loom/'intermediary-v2.tiny'
if not intermediary.is_file():
    jar=download('https://maven.fabricmc.net/net/fabricmc/intermediary/1.21.1/intermediary-1.21.1-v2.jar',work/'intermediary.jar')
    intermediary=work/'intermediary.tiny'
    with zipfile.ZipFile(jar) as z: intermediary.write_bytes(z.read('mappings/mappings.tiny'))
metadata=loom/'mojang_minecraft_info.json'
if not metadata.is_file():
    manifest=json.loads(download('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json',work/'versions.json').read_bytes())
    release=next(v for v in manifest['versions'] if v['id']=='1.21.1')
    metadata=download(release['url'],work/'minecraft-1.21.1.json',release['sha1'])
downloads=json.loads(metadata.read_bytes())['downloads']
def mojang(key, candidates, filename):
    artifact=downloads[key]
    for path in candidates:
        if path.is_file() and hashlib.sha1(path.read_bytes()).hexdigest()==artifact['sha1']:return path
    return download(artifact['url'],work/filename,artifact['sha1'])
client=mojang('client',[loom/'minecraft-client.jar'],'client.jar')
names=mojang('client_mappings',loom.glob('layered/working_dir/*/mojang/client.txt'),'client.txt')
subprocess.run([str(args.java),'-cp',classpath,str(Path(__file__).resolve().parent/'axiom-mappings/JoinMappings.java'),
                str(intermediary),str(names),str(mapping)],check=True)
mc=work/'minecraft-1.21.1-intermediary.jar'
subprocess.run([str(args.java),'-Xmx3G','-cp',classpath,'net.fabricmc.tinyremapper.Main',
                str(client),str(mc),str(intermediary),'official','intermediary','--ignoreConflicts'],check=True)
api = args.output/'axiomclientapi.jar'
with zipfile.ZipFile(args.input) as jar:
    entries = [n for n in jar.namelist() if n.startswith('META-INF/jars/') and 'axiomclientapi' in n and n.endswith('.jar')]
    if len(entries) != 1: raise SystemExit(f'Ambiguous embedded client API: {entries}')
    api.write_bytes(jar.read(entries[0]))
for source, output in [(args.input,args.output/'Axiom-6.1.3-mojmap-compile.jar'),
                       (api,args.output/'axiomclientapi-mojmap-compile.jar')]:
    subprocess.run([str(args.java),'-Xmx3G','-cp',os.pathsep.join(map(str,deps)),
                    'net.fabricmc.tinyremapper.Main',str(source),str(output),str(mapping),
                    'intermediary','named',str(mc),str(args.input),'--ignoreConflicts'],check=True)
record = {'input':str(args.input.resolve()),'sha512':hashlib.sha512(args.input.read_bytes()).hexdigest(),
          'mapping':str(mapping), 'minecraft_classpath':str(mc),
          'purpose':'Compile/Mixin bytecode verification only. No Connector transformations or client launch performed.'}
(args.output/'remap-provenance.json').write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
print(json.dumps(record,ensure_ascii=False,indent=2))
