"""Package the railway fixes and the separate contour-map/turnout design."""
from pathlib import Path
import hashlib
import json
import re
import shutil
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.24'
PROTOCOL = 'rail-alpha-24'
NAME = f'axiom-connected-loft-{VERSION}-含图文教程'
release = ROOT / 'build/releases' / NAME
jar = ROOT / 'build/libs' / f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs = ['alpha24-build.log', 'alpha24-native.log', 'alpha24-without-pw.log']
contents = [(ROOT / 'build' / name).read_text(encoding='utf-8') for name in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 115 required tests passed' in contents[1]
assert 'All 84 required tests passed' in contents[2]
reports = [ET.parse(p).getroot() for p in (ROOT / 'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests', 0)) for r in reports) == 65
assert all(sum(int(r.get(n, 0)) for n in ['errors', 'failures', 'skipped']) == 0 for r in reports)

digest = hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert z.testzip() is None
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert PROTOCOL.encode() in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    for name in ['RailEarthworks', 'RailStructures', 'RailPWBrackets', 'RailTerrainQueue']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    assert not any(
        'GameTests' in n or 'Diagnostic' in n or '/harness/' in n
        or 'Infrastructure' in n or n.endswith('.snbt')
        for n in z.namelist()
    ), 'Test code, user presets or deferred road/grid drafts leaked into the JAR'

md = (ROOT / 'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs = re.findall(r'!\[[^\]]*\]\(([^)]+)\)', md)
html = (ROOT / 'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs) == 27 and html.count('data:image/png;base64,') == 27
assert html.count('<h2 ') == 17
assert VERSION in html and 'alpha24-validation.json' in html
assert '护坡材料不无限向上复制' not in md
assert all((ROOT / 'docs' / ref).is_file() for ref in refs)

record = {
    'version': VERSION,
    'date': '2026-10-30',
    'jar': str(jar.relative_to(ROOT)),
    'sha256': digest,
    'protocol': PROTOCOL,
    'tests': {'unit_and_compatibility': 65, 'native_full': 115, 'native_without_pw_and_copycats': 84},
    'changes': [
        'Adaptive BED/BRIDGE/TUNNEL construction clears saved template air independently of the ordinary tunnel checkbox. BED/BRIDGE also clear configured overhead clearance. Continuous air loft repairs diagonal and graded omissions without deleting planned structure solids or explicit structure voids.',
        'P&W masts with a continuous structural deck below use joint root/cap fitting. Feet retain template height and planned structural support, lateral displacement is at most about one block and longitudinal displacement at most about four blocks. Rigid collision repair also obeys the footing constraint; isolated movable pedestals keep existing behavior.',
        'Slope rise can be set to 1..16 vertical rows per outward block. Automatic mode infers the template contour; vertical/single-row units default to 1:1. Row progress accumulates across tiers, both sides mirror independently and fill backing remains solid.',
        'Vegetation/terrain stages share a bounded raw-state cache, apply the virtual clearing overlay after reading, reuse per-column path projections and completed slope selections, and avoid cold-load throttling for resident chunks. Tick step allowance rises to 32768 with the existing approximately 4ms deadline.',
        'Road/grid development is deferred. A separate design covers 2D contour tiles, a longitudinal profile, disabled background world rendering, branch route graphs, native turnouts and transactional existing-line insertion. It is not an implemented feature in this JAR.'
    ],
    'verification': [
        'Adaptive clearing tests cover mixed bed/bridge/tunnel construction, grades -35/0/+35 per mille, cardinal and diagonal routes, preserved structural solids and structure voids. Ordinary non-adaptive air clearing remains opt-in.',
        'Slope tests cover ratios 1/2/4/16, mirrored cut/fill, tier-to-tier progress, default outward expansion and config network round-trip.',
        'P&W bridge portal geometry checks cover 26 R200 cases across 13 headings and both curve directions. Native side-mast construction with arms and insulators retains deck support after updates and restores it on undo.',
        'Cached and plain 487.7m two-stage survey results match exactly, including complete trees and water. Deferred reads, bounded cache behavior, neighbor-tree ownership and waterlogged roots are checked.',
        'The combined survey/build regression accepts post-survey terrain changes, clears obstacles and restores the actual pre-construction state on undo; submission does not resurvey terrain or vegetation.',
        '65 unit/compatibility, 115 full native and 84 optional-absence checks passed. Full native tests include existing direction, paver, CEE/P&W electrical, history and vegetation regressions.'
    ],
    'performance': {
        'scenario': '487.7m curved railway, three complete trees and water; synthetic test world',
        'two_stage_comparison': {
            'checks': 334265, 'world_reads': 271417, 'reused_reads': 62848,
            'reused_percent': 18.8, 'terrain_coordinate_calculations': 3416,
            'old_coordinate_calculations': 204960, 'comparison_cpu_ms': 82.0
        },
        'actual_warm_queue_in_full_suite': {
            'ticks': 21, 'elapsed_seconds': 0.3841776, 'cold_loads': 4,
            'world_reads': 271417, 'cache_hits': 61738,
            'old_4096_step_budget_lower_bound_ticks': 83
        },
        'interpretation': 'GameTest accelerates ticks. Wall time is not a prediction for a live modpack, and the old budget floor is calculated, not a measured old-version run. Template complexity, whole-tree scope, new chunk generation and server load affect real waiting time.'
    },
    'limits': [
        'Bridge fitting can still reject a template if native beam angles cannot reach supported feet within the permitted clearance. One-block lateral and four-block longitudinal offsets are bounds, not promises of every possible geometry.',
        'Permissions, world border/height, native curve/wire limits, generation/scan/network budgets and the slope tier guard remain; the updated blocker list describes them.',
        'Original screenshot route control points were unavailable, so tests do not claim an exact reconstruction. Axiom client appearance and real train/pantograph operation in the complete modpack still need in-game acceptance.',
        '2D editing and native branch turnout construction remain proposed work and are documented separately.',
        'Artifacts only. Installed game mods, user worlds and personal presets were not modified or bundled.'
    ],
    'guide': {'sections': 17, 'embedded_pngs': 27},
    'logs': ['验证日志/' + name for name in logs],
    'expected_errors': 'Intentional oversized-tree and other rejection cases may log errors; final required suite counts pass.'
}
validation = ROOT / 'analysis/rail-electrification/alpha24-validation.json'
validation.write_text(json.dumps(record, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')

sources = [
    (jar, jar.name), (validation, validation.name),
    (ROOT / 'docs/铁路与接触网图文教程.html', '图文教程.html'),
    (ROOT / 'docs/铁路与接触网图文教程.md', '铁路与接触网图文教程.md'),
]
for name in [
    'alpha24-铁路修复与验收.md', 'alpha24-各阶段拦截条件清单.md',
    '二维等高线定线与分支道岔方案.md',
    'alpha23-护坡单元续接与杆底截短.md',
    'alpha22-单次勘测与沿线植被扫描.md', 'alpha22-挖填方洞门桥柱与预设.md',
    'alpha22-地形归并水上桥梁与上方清空.md', 'alpha21-连续勘测与两阶段植被施工.md',
    'alpha20-挖填方高度检查与重复勘测修复.md', 'alpha17-分地形接触网架.md',
    'alpha16-地形模板自动轨高对齐.md', 'alpha15-施工植被清理.md',
    '固定半径与固定坡度线路方案.md',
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
本次协议：{PROTOCOL}。旧模板预设可读取，更新后重新执行一次“服务端勘测并预览”。
地形模式自动清空模板空气和所需净空，不再依赖左侧“隧道模式”。
P&W 桥面杆脚按模板限界及实际桥面约束定位，横梁与附属电气件共用匹配后的柱位。
右侧可选择护坡每升／降 1～16 格向外一格；未指定时按模板，竖直／单层模板默认 1:1。
优化沿线植被与地形两阶段扫描；提交直接使用保存结果，不重新勘测。
65 项单元／兼容检查、115 项完整原生测试、84 项可选模组缺席测试通过。
性能数字为合成测试环境结果，不代表完整整合包的固定等待时间。
当前使用说明见 alpha24-铁路修复与验收.md、alpha24-各阶段拦截条件清单.md 和图文教程.html。
二维等高线定线与分支道岔方案.md 是后续设计；二维界面和分支道岔施工未加入本版。
道路／电网新系统暂缓，旧版文档仅记录各版本当时的行为。
客户端外观和实车受流仍需游戏内验收；本包未自动安装，没有改动用户存档。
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
    assert not any('deferred-road-grid' in n or n.endswith('.snbt') for n in z.namelist())
print(json.dumps({
    'jar': str(jar), 'zip': str(archive), 'sha256': digest,
    'files': len(files), 'tests': record['tests'], 'guide': record['guide']
}, ensure_ascii=False, indent=2))
