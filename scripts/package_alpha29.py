"""Package the dual Axiom 5.4.2/6.1.3 build after compatibility and native regression checks."""
from pathlib import Path
import hashlib
import json
import re
import shutil
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.29'
PROTOCOL = 'rail-alpha-29'
NAME = f'axiom-connected-loft-{VERSION}-含图文教程'
jar = ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs = ['alpha29-build.log','alpha29-axiom613-test.log','alpha29-native-pw-cee.log','alpha29-without-pw.log']
contents = [(ROOT/'build'/name).read_text(encoding='utf-8') for name in logs]
assert all('BUILD SUCCESSFUL' in t for t in contents)
assert 'All 127 required tests passed' in contents[2]
assert 'overlap=true: 8 connector types validated; presets, packet, 21 nodes / 14 wires and undo/redo passed' in contents[2]
assert 'All 94 required tests passed' in contents[3]
for directory in ['build/verification/alpha29-axiom542','build/verification/alpha29-axiom613']:
    reports = [ET.parse(p).getroot() for p in (ROOT/directory).glob('TEST-*.xml')]
    assert sum(int(r.get('tests',0)) for r in reports) == 86, directory
    assert all(sum(int(r.get(k,0)) for k in ['errors','failures','skipped']) == 0 for r in reports)
digest = hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert z.testzip() is None
    metadata=z.read('META-INF/neoforge.mods.toml').decode()
    assert VERSION in metadata and 'versionRange="[5.4.2],[6.1.3]"' in metadata
    assert PROTOCOL.encode() in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    for name in ['AxiomMaskCompat','AxiomRenderCompat']:
        assert f'cn/axiomroads/loft/{name}.class' in z.namelist()
    for name in ['RailMapScreen','RailMapDocument','RailXaeroMap','RailBlockConnections','RailPaver','RailPWBrackets','RailTerrainQueue']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    assert b'findCantBreaks' in z.read('cn/axiomroads/loft/core/RailPath.class')
    assert not any('GameTests' in n or 'Diagnostic' in n or '/harness/' in n or '/fixture/' in n
                   or 'ClientHarness' in n or 'pw_cee_fixture' in n or n.endswith(('.snbt','.jar'))
                   or n.startswith(('xaero/','de/mrjulsen/','com/george_vi/','com/moulberry/')) for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
assert len(refs)==28 and html.count('data:image/png;base64,')==28 and html.count('<h2 ')==18
assert VERSION in html and 'alpha29-validation.json' in html and '图文教程 · alpha.29</title>' in html
provenance=json.loads((ROOT/'analysis/axiom-6.1.3/remap-provenance.json').read_text(encoding='utf-8'))
assert provenance['sha512']=='f33aa312d2b7412f38aa3bd44755e853ee58c1ab411dc80a443b36c590d10cbc9867ea9b88da02e5a462ef3221a5f43e1d1192177ad03c5c74299d0b3249cc0d'
record={
    'version':VERSION,'date':'2026-11-13','protocol':PROTOCOL,'jar':str(jar.relative_to(ROOT)), 'sha256':digest,
    'axiom_versions':['5.4.2','6.1.3'],'minecraft':'1.21.1','neoforge_tested':'21.1.248',
    'axiom_613_input_sha512':provenance['sha512'],
    'tests':{'unit_and_compatibility_axiom_542':86,'unit_and_compatibility_axiom_613':86,
             'native_full_with_pw_cee_interface_fixture':127,'native_without_pw_and_copycats':94},
    'changes':[
        'Select the old reset/test(XYZ) or new setPosition/test(context) mask API once using cached method handles.',
        'Use the shared AxiomDrawBuffer rendering API. Upload each preview mesh once, keep it alive for both depth passes, release GPU/CPU buffers and restore shader colour even after failure.',
        'Generate line vertices through Minecraft APIs, avoiding the binary-incompatible Shapes.line BufferBuilder/VertexConsumer parameter change.',
        'Allow exactly Axiom 5.4.2 and 6.1.3 in loader metadata; keep all existing railway features and file formats.',
        'Allow explicit mapped Axiom/client API compile inputs; provide a reproducible compile-only remapping script.'
    ],
    'verification':[
        'Both selected Axiom inputs pass compilation, real-target Mixin transformation and BasicVerifier checks for PathTool, EditorUI, MainMenuBar and Minecraft hooks.',
        'All direct addon Axiom method/field references resolve against each dependency; both mask API contracts are checked. The final 6.1.3 test run reuses the exact 5.4.2-compiled release classes without recompiling them.',
        'Isolated API fixtures execute the actual adapter bytecode: coordinate/cache changes, mask exceptions, single upload, ordered depth passes, resource cleanup on upload/draw failure and empty previews.',
        'The Maven version parser accepts exactly the two supported release numbers and rejects adjacent untested versions.',
        'The real native server runs 127 railway tests with P&W/CEE overlap and 94 without P&W/Copycats+. These include existing cant, construction, wiring, terrain and undo/redo coverage.',
        'Package checks verify both saved JUnit reports, native logs, metadata, protocol, guide assets, JAR/ZIP integrity and absence of test/fixture/vendor classes.'
    ],
    'limits':[
        'Axiom 6.1.3 was mapped with TinyRemapper to Mojang names for compilation and bytecode checks. This is not actual Connector-transformed output or proof of full Connector runtime compatibility.',
        'No independent client window or GUI/graphics acceptance was performed. Native server tests do not exercise Axiom rendering. Full modpack client acceptance remains outstanding.',
        'Axiom 6.1.3 for MC 1.21.1 is a Fabric distribution and still needs Connector/Forgified Fabric API on NeoForge. Do not mix multiple Axiom or addon versions.',
        'Update client and server addon together. Existing saved templates/routes remain readable; existing structures are not rewritten.',
        'Installed mods, user worlds and personal presets were not modified. Roads, power grid expansion and branch turnouts remain deferred.'
    ],
    'guide':{'sections':18,'embedded_pngs':28},'logs':['验证日志/'+n for n in logs],
    'previous_records':[f'alpha{v}-validation.json' for v in range(24,29)]
}
validation=ROOT/'analysis/rail-electrification/alpha29-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),
         (ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),
         (ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
sources += [(ROOT/f'analysis/rail-electrification/alpha{v}-validation.json',f'alpha{v}-validation.json') for v in range(24,29)]
sources += [(p,p.name) for p in sorted((ROOT/'docs').glob('alpha*.md'))]
sources += [(ROOT/'docs'/n,n) for n in ['二维等高线定线与分支道岔方案.md','固定半径与固定坡度线路方案.md']]
sources += [(ROOT/'docs'/ref,ref) for ref in sorted(set(refs))]
sources += [(ROOT/'build'/name,'验证日志/'+name) for name in logs]
for version,directory in [('542','build/verification/alpha29-axiom542'),('613','build/verification/alpha29-axiom613')]:
    sources += [(p,'验证日志/axiom'+version+'/'+p.name) for p in sorted((ROOT/directory).glob('TEST-*.xml'))]
assert all(p.is_file() for p,_ in sources)
release=ROOT/'build/releases'/NAME
release.mkdir(parents=True,exist_ok=True)
files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
退出游戏，用本包 JAR 替换旧版附属；多人两端同步更新，协议 {PROTOCOL}。
本版支持 Axiom 5.4.2 或 6.1.3（MC 1.21.1），只保留其中一个版本。
Axiom 6.1.3 是 Fabric 模组，在 NeoForge 下仍需 Connector 与 Forgified Fabric API。
更新遮罩接口和预览绘制，保留铁路、接触网、二维地图、地形适应及既有修复。
两版分别通过 86 项单元/兼容测试；原生完整 127 项、可选模组缺席 94 项通过。
6.1.3 编译输入为名称映射副本，不等同 Connector 实际转换产物。完整客户端运行与画面尚待游戏内验收。
详细说明：alpha29-Axiom613兼容适配.md。完整教程：图文教程.html。
当前验证：alpha29-validation.json；其他 alpha 记录仅为历史依据。
本包未自动安装，未修改用户存档或个人模板。
JAR SHA-256：{digest}
''',encoding='utf-8')
files.append(notes)
archive=release.parent/(NAME+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for p in files:z.write(p,p.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None
    assert len(z.namelist())==len(set(z.namelist()))==len(files)
    assert hashlib.sha256(z.read(NAME+'/'+jar.name)).hexdigest()==digest
print(json.dumps({'jar':str(jar),'zip':str(archive),'sha256':digest,'tests':record['tests'],'files':len(files)},ensure_ascii=False,indent=2))
