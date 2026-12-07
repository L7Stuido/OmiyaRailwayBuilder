"""Validate and package the map synchronization and railway construction fixes."""
from pathlib import Path
import hashlib
import json
import re
import shutil
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.26'
PROTOCOL = 'rail-alpha-26'
NAME = f'axiom-connected-loft-{VERSION}-含图文教程'
release = ROOT / 'build/releases' / NAME
jar = ROOT / 'build/libs' / f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs = ['alpha26-build.log', 'alpha26-native.log', 'alpha26-without-pw.log']
contents = [(ROOT / 'build' / name).read_text(encoding='utf-8') for name in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 124 required tests passed' in contents[1]
assert 'All 92 required tests passed' in contents[2]
reports = [ET.parse(p).getroot() for p in (ROOT / 'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests', 0)) for r in reports) == 72
assert all(sum(int(r.get(n, 0)) for n in ['errors', 'failures', 'skipped']) == 0 for r in reports)
digest = hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert z.testzip() is None
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert PROTOCOL.encode() in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    for name in ['RailMapScreen', 'RailMapDocument', 'RailMapService', 'RailMapPackets',
                 'RailMapTiles', 'RailMapBridge', 'RailMapAccess', 'RailMapSource',
                 'RailXaeroMap', 'RailMapData', 'RailBlockConnections', 'RailPaver',
                 'RailEarthworks', 'RailStructures', 'RailPWBrackets', 'RailTerrainQueue']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    config = json.loads(z.read('axiom_connected_loft.mixins.json'))
    assert {'PathToolMixin', 'EditorUIMixin', 'RailMapMenuMixin', 'RailMapRenderMixin'} <= set(config['client'])
    assert not any('GameTests' in n or 'Diagnostic' in n or '/harness/' in n
                   or 'ClientHarness' in n or 'Infrastructure' in n or n.endswith('.snbt')
                   or n.startswith('xaero/') for n in z.namelist()), \
        'Test code, personal presets, deferred systems or Xaero classes leaked into the JAR'

md = (ROOT / 'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs = re.findall(r'!\[[^\]]*\]\(([^)]+)\)', md)
html = (ROOT / 'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs) == 28 and html.count('data:image/png;base64,') == 28
assert html.count('<h2 ') == 18
assert VERSION in html and 'alpha26-validation.json' in html
assert '图文教程 · alpha.26</title>' in html
assert all((ROOT / 'docs' / ref).is_file() for ref in refs)
guide = (ROOT / 'docs/alpha26-二维同步与施工修复.md').read_text(encoding='utf-8')
assert '仅存草稿' in guide and '1.45.0' in guide and '未做独立客户端窗口测试' in guide

record = {
    'version': VERSION, 'date': '2026-10-31', 'protocol': PROTOCOL,
    'jar': str(jar.relative_to(ROOT)), 'sha256': digest,
    'tests': {'unit_and_compatibility': 72, 'native_full': 124, 'native_without_pw_and_copycats': 92},
    'changes': [
        'The radius slider uses the screen height instead of its own 20px widget height. A numeric radius field accepts 100..3000m. Changing one PI preserves other PI radii; apply-all intentionally changes all bends.',
        'Apply/return always loads the 2D document into Axiom and reads back control points and railway settings, including the selected bend. Empty or geometrically invalid drafts may return to 3D for correction. Survey/build still enforce geometry validation. Draft-only return is labeled explicitly.',
        'Current checked-plan conflicts appear as red crosses and boxes with coordinates/reasons on hover. A locate-next action cycles them. Editing hides stale conflict markers until the next check.',
        'An optional Xaero World Map 1.45.0 bridge reads surface cache via existing region indexing and asynchronous Xaero loads. Cached terrain can be viewed beyond the 4608m server-map range. Missing samples fall back to server reads; valid fresh server data has priority. Cache reads do not request server chunk generation.',
        'After all native rails, structures and electrical components are placed, iron bars, panes, fences, walls, stairs and fence gates recalculate neighbor shapes. Adjacent existing connectors are included in authorization, snapshots, undo and redo.',
        'Automatic paver infill skips each actual horizontal, uncanted track span, including horizontal bends and fractional heights. Slopes, vertical transitions and cant retain infill. Template-owned copycat blocks are unaffected.'
    ],
    'verification': [
        'Two new compatibility tests check compiled slider-height ownership, unconditional apply dispatch, the installed Xaero API signatures and absence of direct file/server IO in the bridge.',
        'Two new native map tests cover independent/all-PI radius edits, undo, settings readback, empty routes, parameter mismatch rejection, fresh/cache precedence, unknown preservation and session isolation.',
        'A native queued construction test checks bars, panes, fences, walls and an existing neighboring bar after placement, undo and redo. The final full suite runs connection updates after native P&W/Struts placement.',
        'A new native paver test checks 32 horizontal curved spans across 16 headings and two fractional heights, plus positive/negative grade and canted cases.',
        'The final ordinary build passes 72 unit/compatibility tests. All 124 native tests pass with optional integrations present; all 92 applicable native tests pass with P&W and Copycats+ absent.'
    ],
    'limits': [
        'Per user instruction, no computer use or standalone client-window testing was performed. Xaero cache integration has API and merge verification, not live client-window acceptance or a measured loading-speed improvement.',
        'Xaero is optional and the adapter targets 1.45.0. Cached height can be stale; texture-only height can contain vegetation/building tops. It is a map reference, never a replacement for construction surveys.',
        'Cache requests are bounded to eight outstanding and 128 region requests per viewport. Large views can remain partially unknown. Explicit remote server-map loading still requires 1m/4m samples within 4608m and can generate chunks.',
        'Connection recalculation covers vanilla connectable block types and subclasses, not every custom mod connection mechanism. Previously built lines are not automatically rebuilt after updating.',
        'UI grade zero does not imply flat native geometry when point elevations, per-segment grade or cant differ. Those actual non-flat spans can still require infill.',
        'Single-route railway map only. Branch turnouts and new road/grid systems remain deferred. Existing construction permissions, length and distance limits remain in force.',
        'Artifacts only. Installed game mods, user worlds and personal presets were not modified or bundled.'
    ],
    'guide': {'sections': 18, 'embedded_pngs': 28, 'map_figure': 'illustrative schematic, not a client screenshot'},
    'logs': ['验证日志/' + name for name in logs],
    'previous_records': ['alpha25-validation.json', 'alpha24-validation.json'],
    'expected_log_noise': 'Intentional rejection cases and upstream optional-mod loot/version checks may log errors. Acceptance is the final required-suite count, not an absence of every log warning.'
}
validation = ROOT / 'analysis/rail-electrification/alpha26-validation.json'
validation.write_text(json.dumps(record, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
sources = [(jar, jar.name), (validation, validation.name),
           (ROOT / 'analysis/rail-electrification/alpha25-validation.json', 'alpha25-validation.json'),
           (ROOT / 'analysis/rail-electrification/alpha24-validation.json', 'alpha24-validation.json'),
           (ROOT / 'docs/铁路与接触网图文教程.html', '图文教程.html'),
           (ROOT / 'docs/铁路与接触网图文教程.md', '铁路与接触网图文教程.md')]
for name in [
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
assert len({name for _, name in sources}) == len(sources)
assert all(source.is_file() for source, _ in sources)
release.mkdir(parents=True, exist_ok=True)
files = []
for source, name in sources:
    target = release / name
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, target)
    files.append(target)
notes = release / '安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
退出游戏，用本包 JAR 替换旧版附属模组；多人游戏客户端和服务器同步更新，不要保留多个版本。
本次协议：{PROTOCOL}。服务端不需要 Axiom 界面；铁路依赖沿用现有版本。
本版修复二维地图同步和半径滑块，增加精确半径输入、红色冲突点和 Xaero 地图缓存读取。
入口：Axiom 顶部“二维地图”，或钢笔选项“二维地图（全屏定线）”。
“应用返回”将路径及铁路属性带回三维；“仅存草稿”或 Esc 只保存二维草稿。
半径可用滑块或“半径 m”输入框设置 100～3000m。检查后红点可悬停查看或逐点定位。
Xaero World Map 为可选组件，适配目标 1.45.0；已有缓存可在服务端取图范围外查看。
缓存是参考高度，不替代工程勘测。显式“远处”取图仍可能生成服务器区块。
铁栏杆、玻璃板、栅栏、围墙等在施工完成后更新连接，并支持撤销重做。
实际水平且无超高的轨道段不再自动铺填隙板；实际坡道或超高仍保留填隙。
旧线路不会自动重建；需要撤销重铺或重新施工相关区段。
72 项单元/兼容检查、124 项完整原生测试、92 项可选模组缺席测试通过。
按用户要求未使用 computer use，未进行独立客户端窗口验收；未测量 Xaero 实际窗口速度。
先读 alpha26-二维同步与施工修复.md，完整教程见图文教程.html（图片已内嵌）。
本版不含分支道岔，公路/电网新系统继续暂缓。铁路历史功能全部保留。
本版验证记录见 alpha26-validation.json；alpha25/alpha24 记录只用于保留历史验证依据。
本包未自动安装，未改动用户存档或个人模板。
JAR SHA-256：{digest}
''', encoding='utf-8')
files.append(notes)
archive = release.parent / (NAME + '.zip')
with zipfile.ZipFile(archive, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
    for path in files:
        z.write(path, path.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None
    assert len(z.namelist()) == len(set(z.namelist())) == len(files)
    assert hashlib.sha256(z.read(NAME + '/' + jar.name)).hexdigest() == digest
    assert not any('deferred-road-grid' in n or 'map-client' in n or 'alpha26-inspect' in n
                   or n.endswith('.snbt') for n in z.namelist())
print(json.dumps({'jar': str(jar), 'zip': str(archive), 'sha256': digest,
                  'files': len(files), 'tests': record['tests'], 'guide': record['guide']}, ensure_ascii=False, indent=2))
