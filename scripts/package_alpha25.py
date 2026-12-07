"""Validate and package the single-route Axiom map release, excluding test harnesses."""
from pathlib import Path
import hashlib
import json
import re
import shutil
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.25'
PROTOCOL = 'rail-alpha-25'
NAME = f'axiom-connected-loft-{VERSION}-含图文教程'
release = ROOT / 'build/releases' / NAME
jar = ROOT / 'build/libs' / f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs = ['alpha25-build.log', 'alpha25-native.log', 'alpha25-without-pw.log']
contents = [(ROOT / 'build' / name).read_text(encoding='utf-8') for name in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 120 required tests passed' in contents[1]
assert 'All 89 required tests passed' in contents[2]
reports = [ET.parse(p).getroot() for p in (ROOT / 'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests', 0)) for r in reports) == 70
assert all(sum(int(r.get(n, 0)) for n in ['errors', 'failures', 'skipped']) == 0 for r in reports)
digest = hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert z.testzip() is None
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert PROTOCOL.encode() in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    for name in ['RailMapScreen', 'RailMapDocument', 'RailMapService', 'RailMapPackets',
                 'RailMapTiles', 'RailMapBridge', 'RailMapAccess', 'RailEarthworks',
                 'RailStructures', 'RailPWBrackets', 'RailTerrainQueue']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    config = json.loads(z.read('axiom_connected_loft.mixins.json'))
    assert {'PathToolMixin', 'EditorUIMixin', 'RailMapMenuMixin', 'RailMapRenderMixin'} <= set(config['client'])
    assert not any('GameTests' in n or 'Diagnostic' in n or '/harness/' in n
                   or 'ClientHarness' in n or 'Infrastructure' in n or n.endswith('.snbt')
                   for n in z.namelist()), 'Test code, personal presets or deferred systems leaked into the JAR'

md = (ROOT / 'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs = re.findall(r'!\[[^\]]*\]\(([^)]+)\)', md)
html = (ROOT / 'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs) == 28 and html.count('data:image/png;base64,') == 28
assert html.count('<h2 ') == 18
assert VERSION in html and 'alpha25-validation.json' in html
assert '图文教程 · alpha.25</title>' in html
assert all((ROOT / 'docs' / ref).is_file() for ref in refs)
guide = (ROOT / 'docs/alpha25-二维地图定线使用说明.md').read_text(encoding='utf-8')
assert '不包含分路径管理' in guide and '非游戏截图' in guide

record = {
    'version': VERSION, 'date': '2026-10-30', 'protocol': PROTOCOL,
    'jar': str(jar.relative_to(ROOT)), 'sha256': digest,
    'tests': {'unit_and_compatibility': 70, 'native_full': 120, 'native_without_pw_and_copycats': 89},
    'changes': [
        'Axiom main menu and PathTool open a native fullscreen railway map. World rendering is skipped only while the map is open; client/server/network ticks remain active. Axiom input ownership returns on close.',
        'The detached single-route draft supports Bezier control points, PI/radius alignment, segment extension, 100..3000m radii, 256 heading steps, grades, vertical curves, cant and inward cant. Draft undo/redo, absolute-coordinate SNBT files, a terrain profile and existing build history are available.',
        'Server map tiles use 33x33 height/water/flag samples at 1/4/16/64/256m spacing. Automatic reads use resident chunks only. Explicit remote reads require 1m or 4m sampling and load chunks asynchronously within 4608m; out-of-range chunks are skipped before acquiring tickets.',
        'The client caches up to 192 map tiles and contour geometry. Requests are debounced, bounded to 64 tiles, connection/dimension/session scoped and cancelled on close. Server jobs share about 2ms per tick and yield to construction or terrain surveys.',
        'Apply/check routes through the existing railway planner and saved terrain survey. Build submission does not repeat terrain or vegetation surveys. Railway fixes from alpha.24 are retained; new road/grid systems and turnouts remain deferred.'
    ],
    'verification': [
        'Five geometry JUnit cases cover negative coordinates, projection, cursor-anchored zoom, world-edge panning, visible tile budgets, contour levels/shared borders, unknown data, flat plateaus, saddle cells and bounded relief.',
        'Real mapped Axiom PathTool, EditorUI, MainMenuBar and Minecraft GameRenderer bytecode is transformed and stack-verified, including the menu button, input ownership and world-render suppression hooks.',
        'Five native map cases cover tile round trips, detached route save/load and whole-drag undo, construction-path agreement, ground below trees, water/ground separation, read-only resident sampling, unknown chunks, stale cancellation, asynchronous remote loading and authorization before loading.',
        'All previous railway native regressions are included in the 120-test full suite and the 89-test suite without P&W/Copycats+. Final ordinary Gradle build passes 70 unit/compatibility tests.'
    ],
    'limits': [
        'Single-route map only; no route tree, branch network, native turnout creation or road/grid expansion.',
        'Map heights are approximate and do not replace construction surveys. The yellow profile is the path datum, not the final track elevation after template offsets and clearance correction.',
        'Default map requests do not generate chunks. Explicit remote loading can generate new chunks; closing cancels remaining requests but does not undo already-generated chunks.',
        'Route files contain coordinates and railway settings, not template blocks. Share the existing template presets separately. World permissions and existing railway construction limits still apply.',
        'Per user instruction, computer use and standalone client-window testing were stopped. No successful client-window acceptance or measured rendering/GPU performance is claimed.',
        'Artifacts only. Installed game mods, user worlds and personal presets were not modified or bundled.'
    ],
    'guide': {'sections': 18, 'embedded_pngs': 28, 'map_figure': 'illustrative schematic, not a client screenshot'},
    'logs': ['验证日志/' + name for name in logs],
    'previous_railway_record': 'alpha24-validation.json',
    'expected_log_noise': 'Intentional rejection cases and upstream optional-mod loot/version checks may log errors. Acceptance is the final required-suite count, not an absence of every log warning.'
}
validation = ROOT / 'analysis/rail-electrification/alpha25-validation.json'
validation.write_text(json.dumps(record, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
sources = [(jar, jar.name), (validation, validation.name),
           (ROOT / 'analysis/rail-electrification/alpha24-validation.json', 'alpha24-validation.json'),
           (ROOT / 'docs/铁路与接触网图文教程.html', '图文教程.html'),
           (ROOT / 'docs/铁路与接触网图文教程.md', '铁路与接触网图文教程.md')]
for name in [
    'alpha25-二维地图定线使用说明.md', '二维等高线定线与分支道岔方案.md',
    'alpha24-铁路修复与验收.md', 'alpha24-各阶段拦截条件清单.md',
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
入口：Axiom 顶部“二维地图”，或钢笔选项“二维地图（全屏定线）”。
已有钢笔点带入全屏地图，支持等高线、三种定线、纵断面、坡度超高和线路文件。
中键/右键平移，滚轮缩放。灰色为未知地形；放大后点“远处”加载，尚未生成的区块会生成。
先准备 Axiom 模板，再绘线、勘测检查、施工。施工仍使用保存的勘测结果，不做提交前复测。
地图打开时跳过三维世界绘制，网络和勘测施工继续；未测量完整整合包帧率。
线路文件不包含模板。分享线路时，另附原有模板预设。
本版不含分支道岔，公路/电网新系统继续暂缓。alpha.24 铁路修复全部保留。
70 项单元/兼容检查、120 项完整原生测试、89 项可选模组缺席测试通过。
按用户要求未进行 computer use 或独立客户端窗口验收。
先读 alpha25-二维地图定线使用说明.md，完整教程见图文教程.html（图片已内嵌）。
二维等高线定线与分支道岔方案.md 中的分支系统仍是设计，不是已实现功能。
alpha24-validation.json 保留上一版的铁路测量记录；本版结果见 alpha25-validation.json。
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
    assert not any('deferred-road-grid' in n or 'map-client' in n or n.endswith('.snbt') for n in z.namelist())
print(json.dumps({'jar': str(jar), 'zip': str(archive), 'sha256': digest,
                  'files': len(files), 'tests': record['tests'], 'guide': record['guide']}, ensure_ascii=False, indent=2))
