"""Package long-profile infill and shallow-grade elevation fixes after native regression checks."""
from pathlib import Path
import hashlib
import json
import re
import shutil
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.30'
PROTOCOL = 'rail-alpha-30'
NAME = f'axiom-connected-loft-{VERSION}-含图文教程'
jar = ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs = ['alpha30-build.log','alpha30-axiom613-test.log','alpha30-native-pw-cee.log','alpha30-without-pw.log']
contents = [(ROOT/'build'/name).read_text(encoding='utf-8') for name in logs]
assert all('BUILD SUCCESSFUL' in t for t in contents)
assert 'All 131 required tests passed' in contents[2]
assert 'overlap=true: 8 connector types validated; presets, packet, 21 nodes / 14 wires and undo/redo passed' in contents[2]
assert 'All 94 required tests passed' in contents[3]
reproduction=(ROOT/'build/alpha30-reproduce.log').read_text(encoding='utf-8')
assert 'tiny grade -0.1 globally raised rails by 0.1875' in reproduction
assert 'long flat-span infill hole at station 680' in reproduction
for directory in ['build/verification/alpha30-axiom542','build/verification/alpha30-axiom613']:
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
assert VERSION in html and 'alpha30-validation.json' in html and '图文教程 · alpha.30</title>' in html
provenance=json.loads((ROOT/'analysis/axiom-6.1.3/remap-provenance.json').read_text(encoding='utf-8'))
assert provenance['sha512']=='f33aa312d2b7412f38aa3bd44755e853ee58c1ab411dc80a443b36c590d10cbc9867ea9b88da02e5a462ef3221a5f43e1d1192177ad03c5c74299d0b3249cc0d'
record={
    'version':VERSION,'date':'2026-11-14','protocol':PROTOCOL,'jar':str(jar.relative_to(ROOT)), 'sha256':digest,
    'axiom_versions':['5.4.2','6.1.3'],'minecraft':'1.21.1','neoforge_tested':'21.1.248',
    'axiom_613_input_sha512':provenance['sha512'],
    'tests':{'unit_and_compatibility_axiom_542':86,'unit_and_compatibility_axiom_613':86,
             'native_full_with_pw_cee_interface_fixture':131,'native_without_pw_and_copycats':94},
    'causes':[
        'Per-span needsInfill skipped flat spans of mixed profiles even when their fractional elevation or whole-route clearance lift left a gap.',
        'Whole-route clearance lift used full-block ballast steps. A single protruding stair could raise every rail node even on very shallow grades.',
        'Clearance sampled native tangents/normals at absolute coordinates, exposing it to distant-coordinate float cancellation.'
    ],
    'changes':[
        'With paving enabled, trim only ordinary full solid source ballast below the template rail datum and inside the paving ribbon. Replace intersecting tops with selected copycat layers or clear a fully protruding cell before clearance.',
        'Clearance reads actual generated layer heights and samples tangents/normals in local coordinates. It still protects rails against unshapable blocks or when paving is disabled.',
        'Any sloped/canted route fills all native spans and one-metre node stubs, including intermediate flat sections. Wholly flat unlifted routes remain unpaved.',
        'Keep the invisible anchor cell above the rail, compensating its position through native RailX fractional height. Keep previous railway and Axiom compatibility fixes.'
    ],
    'verification':[
        'Before the fix, the new 1200m -0.1 per mille test reproduced a 0.1875m global lift, and the 3800m mixed-profile test reproduced missing flat-section support at station 680m.',
        'Check 1200m profiles at +/-0.1 and +/-1 per mille: global lift <= 1/16m and node elevation follows the requested grade.',
        'Check more than 1800 consecutive one-metre samples in the flat part of a 3800m mixed-grade alignment.',
        'Compare five ribbon strips at seven directions and five world-coordinate translations, including +/-20 million, against near-origin coverage and heights.',
        'Place a 1200m shallow profile through the real construction queue. After native ticks, verify every copycat layer state/material and actual RailX node height, then undo and redo.',
        'All 131 full native tests pass, including prior steep grade/cant, deliberate raised-template gaps, supports, electrification, terrain and native undo/redo. All 94 optional-mod absence tests pass.',
        '86 unit/API/Mixin tests pass against each Axiom version using the same release class files. Packaging verifies version, protocol, saved test reports, archive integrity and exclusion of test/vendor classes.'
    ],
    'limits':[
        'The screenshot lacks its saved template and path, so tests reproduce confirmed algorithmic defects rather than rebuilding the exact screenshot scene.',
        'Copycat layers are quantized to 1/8m. Small residual geometric gaps are expected; this does not create a continuous millimetre-scale surface.',
        'Shaping requires paving enabled and Copycats+. Block entities, non-full shapes, functional nodes and structures at/above the source rail datum are not trimmed. Necessary clearance fallback remains.',
        'No computer use, independent client window or visual acceptance was performed. Axiom 6.1.3 still uses compile-only remapping for API checks, not actual Connector runtime validation.',
        'Update both addon endpoints. Existing structures are not rewritten automatically. Installed mods, user worlds and personal presets were not modified.'
    ],
    'guide':{'sections':18,'embedded_pngs':28},'logs':['验证日志/'+n for n in logs],
    'before_fix_log':'验证日志/修复前复现/alpha30-reproduce.log',
    'previous_records':[f'alpha{v}-validation.json' for v in range(24,30)]
}
validation=ROOT/'analysis/rail-electrification/alpha30-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),
         (ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),
         (ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
sources += [(ROOT/f'analysis/rail-electrification/alpha{v}-validation.json',f'alpha{v}-validation.json') for v in range(24,30)]
sources += [(p,p.name) for p in sorted((ROOT/'docs').glob('alpha*.md'))]
sources += [(ROOT/'docs'/n,n) for n in ['二维等高线定线与分支道岔方案.md','固定半径与固定坡度线路方案.md']]
sources += [(ROOT/'docs'/ref,ref) for ref in sorted(set(refs))]
sources += [(ROOT/'build'/name,'验证日志/'+name) for name in logs]
sources.append((ROOT/'build/alpha30-reproduce.log','验证日志/修复前复现/alpha30-reproduce.log'))
for version,directory in [('542','build/verification/alpha30-axiom542'),('613','build/verification/alpha30-axiom613')]:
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
修复混合坡度长线路的水平段漏填；开启填隙时裁切侵入轨面的完整轨基，优先保持设计轨高。
修整采用中间/左右所选材质；关闭填隙或不可裁切结构仍保留必要净空处理。
两版分别通过 86 项单元/兼容测试；原生完整 131 项、可选模组缺席 94 项通过。
6.1.3 编译输入为名称映射副本，不等同 Connector 实际转换产物。完整客户端运行与画面尚待游戏内验收。
详细说明：alpha30-长线路填隙与小坡度轨高修复.md。完整教程：图文教程.html。
当前验证：alpha30-validation.json；其他 alpha 记录仅为历史依据。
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
