"""Generate compile-only Mojang names from an Axiom Fabric JAR; never substitutes for Connector runtime validation."""
from pathlib import Path
import argparse
import hashlib
import json
import subprocess
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('input', type=Path)
parser.add_argument('--java', type=Path, default=Path('C:/JDK21/bin/java.exe'))
parser.add_argument('--gradle-cache', type=Path, default=Path.home()/'.gradle/caches')
parser.add_argument('--output', type=Path, required=True)
args = parser.parse_args()
cache = args.gradle_cache
def unique(pattern):
    values = list(cache.glob(pattern))
    if len(values) != 1:
        raise SystemExit(f'Expected exactly one cached input for {pattern}, found {len(values)}')
    return values[0]
deps = []
for group, name, version in [('net.fabricmc','tiny-remapper','0.14.0'), ('net.fabricmc','mapping-io','0.8.0')]:
    deps.append(unique(f'modules-2/files-2.1/{group}/{name}/{version}/*/{name}-{version}.jar'))
for name in ['asm','asm-commons','asm-tree','asm-util','asm-analysis']:
    deps.append(unique(f'modules-2/files-2.1/org.ow2.asm/{name}/9.8/*/{name}-9.8.jar'))
mapping = unique('fabric-loom/1.21.1/loom.mappings.1_21_1.layered+d6b520d2-v2-neoforge-21.1.248/mappings.tiny')
mc = unique('fabric-loom/minecraftMaven/net/minecraft/neoforge-21.1.248-minecraft-merged-intermediary/**/*.jar')
args.output.mkdir(parents=True, exist_ok=True)
api = args.output/'axiomclientapi.jar'
with zipfile.ZipFile(args.input) as jar:
    entries = [n for n in jar.namelist() if n.startswith('META-INF/jars/') and 'axiomclientapi' in n and n.endswith('.jar')]
    if len(entries) != 1: raise SystemExit(f'Ambiguous embedded client API: {entries}')
    api.write_bytes(jar.read(entries[0]))
import os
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
