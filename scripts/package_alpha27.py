"""Package the cant fix only after the full and optional-absence checks pass."""
from pathlib import Path
import hashlib
import json
import re
import shutil
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.27'
NAME = f'axiom-connected-loft-{VERSION}-含图文教程'
PROTOCOL = 'rail-alpha-27'
jar = ROOT / 'build/libs' / f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs = ['alpha27-build.log', 'alpha27-native.log', 'alpha27-without-pw.log']
contents = [(ROOT / 'build' / name).read_text(encoding='utf-8') for name in logs]
assert all('BUILD SUCCESSFUL' in t for t in contents)
assert 'All 126 required tests passed' in contents[1]
assert 'All 94 required tests passed' in contents[2]
reports = [ET.parse(p).getroot() for p in (ROOT / 'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests', 0)) for r in reports) == 74
assert all(sum(int(r.get(n, 0)) for n in ['errors', 'failures', 'skipped']) == 0 for r in reports)
digest = hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert z.testzip() is None
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert PROTOCOL.encode() in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    assert b'findCantBreaks' in z.read('cn/axiomroads/loft/core/RailPath.class')
    for name in ['RailMapScreen', 'RailMapDocument', 'RailMapSource', 'RailXaeroMap',
                 'RailMapData', 'RailBlockConnections', 'RailPaver', 'RailPWBrackets', 'RailTerrainQueue']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    assert not any('GameTests' in n or 'Diagnostic' in n or '/harness/' in n
                   or 'ClientHarness' in n or 'Infrastructure' in n or n.endswith('.snbt')
                   or n.startswith('xaero/') for n in z.namelist())
md = (ROOT / 'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
html = (ROOT / 'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
refs = re.findall(r'!\[[^\]]*\]\(([^)]+)\)', md)
assert len(refs) == 28 and html.count('data:image/png;base64,') == 28
assert html.count('<h2 ') == 18
assert VERSION in html and 'alpha27-validation.json' in html
assert '图文教程 · alpha.27</title>' in html
record = {
    'version': VERSION, 'date': '2026-11-07', 'protocol': PROTOCOL,
    'jar': str(jar.relative_to(ROOT)), 'sha256': digest,
    'tests': {'unit_and_compatibility': 74, 'native_full': 126, 'native_without_pw_and_copycats': 94},
    'cause': 'Bezier automatic cant multiplied the requested degrees by min(1, abs(curvature)*100). Approximately R300 turned 15 degrees into 5; R1000 turned 15 into 1.5. Degree/radian conversion and native serialization were not the source.',
    'changes': [
        'Automatic Bezier cant uses the requested magnitude on sustained bends regardless of radius, and selects sign from turn direction. Straight sections stay level; reverse/straight joins smoothly approach zero over the configured cant ramp.',
        'Neutral/sign-change stations are located once when constructing the path; evaluation uses binary search. The 3D editor exposes the Bezier cant transition length and explains target versus local transition angles.',
        'Fixed alignment/clothoid cant, existing-endpoint blending and signed manual cant remain unchanged. Preview and server use the same geometry implementation. Previous alpha.26 fixes remain included.'
    ],
    'verification': [
        'Two new unit cases failed against the old algorithm and pass after the fix. Coverage includes R100/200/300/1000/3000 cubic circular approximations, both turns, -35/0/+35 per-mille grade, direction quantization, smooth S-curve reversal, straight zero cant and signed manual cant.',
        'A native matrix covers 54 combinations of three editing modes, three radii, two turn signs and three grades. It measures node roll and Create curve normals at multiple interior positions, checking plateau curves within 0.35 degrees of 15.',
        'Five actual placement fixtures cover Bezier with both turn signs, a quantized descending Bezier, PI alignment, sequential arcs and manual cant. Tests include request encoding, 25 native ticks, RailX own cant readout, NBT reload, undo and redo.',
        'RailX reports projected crossfall atan(tan(roll)/cos(grade)), using approximate Mth.atan2. Readout is checked against that projection within 0.002 degrees; direct persisted tangent/normal roll is checked within 1e-6 degrees. Observed readouts include 14.999899 degrees on level rail and about 15.00865 on a 35-per-mille grade, both with actual roll 15 degrees.',
        'All previous unit, native railway and optional-mod absence regressions pass. Final release JAR and ZIP integrity, protocol, guide references and absence of test/vendor/personal-preset files are checked.'
    ],
    'limits': [
        'Short curves may never reach the target if their incoming/outgoing cant transitions occupy the whole bend. Clothoids and existing-track endpoint blends also intentionally have lower local angles.',
        'Previously placed rails are not rewritten automatically. Rebuild the affected section to apply the new profile; update client and server together.',
        'No computer use or standalone client window was used, per the user instruction. Native geometry/serialization verification does not establish live visual acceptance in the complete modpack.',
        'Xaero live cache performance remains unmeasured. Branch turnouts and new road/grid modules remain deferred. Installed mods, user worlds and personal presets were not changed.'
    ],
    'guide': {'sections': 18, 'embedded_pngs': 28},
    'logs': ['验证日志/' + name for name in logs],
    'previous_records': ['alpha26-validation.json', 'alpha25-validation.json', 'alpha24-validation.json']
}
validation = ROOT / 'analysis/rail-electrification/alpha27-validation.json'
validation.write_text(json.dumps(record, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
sources = [(jar, jar.name), (validation, validation.name),
           (ROOT / 'docs/铁路与接触网图文教程.html', '图文教程.html'),
           (ROOT / 'docs/铁路与接触网图文教程.md', '铁路与接触网图文教程.md')]
for v in [24, 25, 26]:
    sources.append((ROOT / f'analysis/rail-electrification/alpha{v}-validation.json', f'alpha{v}-validation.json'))
for name in [
    'alpha27-外轨超高角度修复.md', 'alpha26-二维同步与施工修复.md', 'alpha25-二维地图定线使用说明.md',
    '二维等高线定线与分支道岔方案.md', 'alpha24-铁路修复与验收.md', 'alpha24-各阶段拦截条件清单.md',
    'alpha23-护坡单元续接与杆底截短.md', 'alpha22-单次勘测与沿线植被扫描.md',
    'alpha22-挖填方洞门桥柱与预设.md', 'alpha22-地形归并水上桥梁与上方清空.md',
    'alpha21-连续勘测与两阶段植被施工.md', 'alpha20-挖填方高度检查与重复勘测修复.md',
    'alpha17-分地形接触网架.md', 'alpha16-地形模板自动轨高对齐.md',
    'alpha15-施工植被清理.md', '固定半径与固定坡度线路方案.md'
]:
    sources.append((ROOT / 'docs' / name, name))
sources += [(ROOT / 'docs' / ref, ref) for ref in sorted(set(refs))]
sources += [(ROOT / 'build' / name, '验证日志/' + name) for name in logs]
assert all(p.is_file() for p, _ in sources)
release = ROOT / 'build/releases' / NAME
release.mkdir(parents=True, exist_ok=True)
files = []
for source, name in sources:
    target = release / name
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, target)
    files.append(target)
notes = release / '安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
退出游戏，用本包 JAR 替换旧版附属；多人游戏两端同步更新，不要保留多个版本。
协议：{PROTOCOL}。本版修复贝塞尔自动超高随半径增大而被缩小的问题。
稳定弯道现在使用输入的角度；直线和反向弯附近平滑回零，过渡长度可调。
固定半径定线的缓和段、短弯过渡、既有轨道接头处的局部角度仍可能小于目标。
验证 15° 请检查弯道中段。旧轨道不会自动更新，需要重新铺设对应区段。
74 项单元/兼容测试、126 项完整原生测试、94 项可选模组缺席测试通过。
按用户要求未使用 computer use 或独立客户端窗口测试。
详细原因和验收方式：alpha27-外轨超高角度修复.md。完整教程：图文教程.html。
当前结果：alpha27-validation.json；随包旧记录仅保留历史验证依据。
本包未自动安装，未修改用户存档或个人模板。
JAR SHA-256：{digest}
''', encoding='utf-8')
files.append(notes)
archive = release.parent / (NAME + '.zip')
with zipfile.ZipFile(archive, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
    for file in files:
        z.write(file, file.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None
    assert len(z.namelist()) == len(set(z.namelist())) == len(files)
    assert hashlib.sha256(z.read(NAME + '/' + jar.name)).hexdigest() == digest
    assert not any(n.endswith('.snbt') or 'inspect/' in n for n in z.namelist())
print(json.dumps({'jar': str(jar), 'zip': str(archive), 'sha256': digest, 'tests': record['tests'],
                  'files': len(files)}, ensure_ascii=False, indent=2))
