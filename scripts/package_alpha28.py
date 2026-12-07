"""Package the P&W/CEE template fix after native overlap and absence checks."""
from pathlib import Path
import hashlib
import json
import re
import shutil
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.28'
NAME = f'axiom-connected-loft-{VERSION}-含图文教程'
PROTOCOL = 'rail-alpha-28'
jar = ROOT / 'build/libs' / f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs = ['alpha28-build.log', 'alpha28-native-pw-cee.log', 'alpha28-without-pw.log']
contents = [(ROOT / 'build' / name).read_text(encoding='utf-8') for name in logs]
assert all('BUILD SUCCESSFUL' in t for t in contents)
assert 'All 127 required tests passed' in contents[1]
assert 'ACL P&W/CEE overlap=true: 8 connector types validated; presets, packet, 21 nodes / 14 wires and undo/redo passed' in contents[1]
assert 'All 94 required tests passed' in contents[2]
reports = [ET.parse(p).getroot() for p in (ROOT / 'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests', 0)) for r in reports) == 74
assert all(sum(int(r.get(n, 0)) for n in ['errors', 'failures', 'skipped']) == 0 for r in reports)

digest = hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert z.testzip() is None
    metadata = z.read('META-INF/neoforge.mods.toml').decode()
    assert VERSION in metadata and 'axiom_pw_cee_fixture' not in metadata
    assert PROTOCOL.encode() in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    assert b'findCantBreaks' in z.read('cn/axiomroads/loft/core/RailPath.class')
    for name in ['RailMapScreen', 'RailMapDocument', 'RailMapSource', 'RailXaeroMap',
                 'RailMapData', 'RailBlockConnections', 'RailPaver', 'RailPWBrackets', 'RailTerrainQueue']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    assert not any('GameTests' in n or 'Diagnostic' in n or '/harness/' in n
                   or 'ClientHarness' in n or 'Infrastructure' in n or n.endswith('.snbt')
                   or '/fixture/' in n or 'pw_cee_fixture' in n
                   or n.startswith(('xaero/', 'de/mrjulsen/', 'com/george_vi/')) for n in z.namelist())
md = (ROOT / 'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
html = (ROOT / 'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
refs = re.findall(r'!\[[^\]]*\]\(([^)]+)\)', md)
assert len(refs) == 28 and html.count('data:image/png;base64,') == 28
assert html.count('<h2 ') == 18
assert VERSION in html and 'alpha28-validation.json' in html
assert '图文教程 · alpha.28</title>' in html
record = {
    'version': VERSION, 'date': '2026-11-07', 'protocol': PROTOCOL,
    'jar': str(jar.relative_to(ROOT)), 'sha256': digest,
    'tests': {'unit_and_compatibility': 74, 'native_full_with_pw_cee_interface_fixture': 127,
              'native_without_pw_and_copycats': 94},
    'cause': 'A supported native P&W connector implementing the CEE ElectricalDeviceBlock interface passed the P&W checks but failed the later CEE device whitelist. This rejected template saving before P&W placement could run.',
    'changes': [
        'The CEE interface whitelist also accepts supported P&W connector types: brown/green cantilevers and I/U/V insulators. Unknown electrical devices remain unsupported.',
        'P&W connectors continue to use existing P&W design, placement and wiring paths. This fix does not classify them as native CEE nodes or plan duplicate CEE wires.',
        'All previous railway fixes remain, including alpha.27 automatic cant preserving the requested magnitude on sustained Bezier bends.'
    ],
    'verification': [
        'A separate test-only mod adds the CEE interface to the native P&W rotatable connector base. The regression explicitly verifies the interface exists on all 8 supported connector types before validating them at the reported local coordinate (12,30,4).',
        'Base, bridge, tunnel and independent mast presets preserve P&W state/design on encode/decode. Construction requests survive packet encoding; the example plans 21 P&W nodes and 14 P&W wires with no CEE node, catenary or terminal wire runs.',
        'Real server placement, native ticks, undo and redo all pass connection checks. An unsupported electrical device is still rejected by template validation.',
        'The complete 127-test native suite passes with the interface fixture enabled, including previous cant, support, terrain and long-build regressions. The 94-test optional-mod absence suite and 74 unit/compatibility tests pass.',
        'Release JAR and ZIP integrity, version, protocol, guide references and absence of fixture/test/vendor/personal-preset files are checked. The interface fixture is not packaged.'
    ],
    'limits': [
        'The exact compatibility component adding the CEE interface in the reported user environment has not been identified. The test fixture reproduces the conflicting classification; it is not the actual third-party adapter or the complete modpack.',
        'No computer use or standalone client window was used, per the user instruction. Runtime UI and complete-modpack visual acceptance were not performed.',
        'Update client and server together and save the previously rejected template again. Existing valid presets remain readable; placed world structures are not rewritten.',
        'Installed mods, user worlds and personal presets were not changed. Branch turnouts and new road/grid modules remain deferred.'
    ],
    'guide': {'sections': 18, 'embedded_pngs': 28},
    'logs': ['验证日志/' + name for name in logs],
    'previous_records': ['alpha27-validation.json', 'alpha26-validation.json',
                         'alpha25-validation.json', 'alpha24-validation.json']
}
validation = ROOT / 'analysis/rail-electrification/alpha28-validation.json'
validation.write_text(json.dumps(record, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
sources = [(jar, jar.name), (validation, validation.name),
           (ROOT / 'docs/铁路与接触网图文教程.html', '图文教程.html'),
           (ROOT / 'docs/铁路与接触网图文教程.md', '铁路与接触网图文教程.md')]
for v in [24, 25, 26, 27]:
    sources.append((ROOT / f'analysis/rail-electrification/alpha{v}-validation.json', f'alpha{v}-validation.json'))
for name in [
    'alpha28-PW与CEE兼容模板修复.md', 'alpha27-外轨超高角度修复.md',
    'alpha26-二维同步与施工修复.md', 'alpha25-二维地图定线使用说明.md',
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
协议：{PROTOCOL}。本版修复已支持的 P&W 腕臂／绝缘子同时带 CEE 接口时，模板保存误报不支持电气设备的问题。
更新后重新复制并保存之前失败的模板即可；这些节点继续使用 P&W 设计参数与连线流程。
保留 alpha.27 的外轨超高修复，稳定弯道保持输入角度；已铺轨道不会自动改变。
74 项单元／兼容测试、127 项带 P&W/CEE 接口重叠测试环境的完整原生测试、94 项可选模组缺席测试通过。
接口重叠由独立测试模组重现；未确定用户环境中添加该接口的具体兼容组件，未执行完整整合包客户端验收。
测试模组不包含在发行 JAR。按用户要求未使用 computer use 或独立客户端窗口测试。
详细说明：alpha28-PW与CEE兼容模板修复.md。完整教程：图文教程.html。
当前结果：alpha28-validation.json；随包旧记录仅保留历史验证依据。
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
    assert not any(n.endswith('.snbt') or 'inspect/' in n or '/fixture/' in n for n in z.namelist())
print(json.dumps({'jar': str(jar), 'zip': str(archive), 'sha256': digest, 'tests': record['tests'],
                  'files': len(files)}, ensure_ascii=False, indent=2))
