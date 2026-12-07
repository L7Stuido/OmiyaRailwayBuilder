"""Package terrain civil works, portable presets, and their verified guide."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.18'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha18-build.log','alpha18-native.log','alpha18-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 83 required tests passed' in contents[1]
assert 'All 56 required tests passed' in contents[2]
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==65
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-18' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    for name in ['RailTerrainWorks','RailTerrainSurface','RailPresets']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==25 and html.count('data:image/png;base64,')==25 and html.count('<h2 ')==17
assert VERSION in html and 'alpha18-validation.json' in html
record={
 'version':VERSION,'date':'2026-10-25','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-18',
 'tests':{'unit_and_compatibility':65,'native_full':83,'native_without_pw_and_copycats':56},
 'changes':[
  'Removed fixed rail-template width, height and depth limits. Seed and auxiliary local coordinates use full integers; old packed NBT strut positions remain readable.',
  'Sparse LoftTemplate storage and slice traversal preserve material priority and periodic strips without allocating the clipboard volume; implicit excavation remains work-budgeted.',
  'One rail-aligned earthwork template uses east/+X for fill and west/-X for cut. Either half mirrors to either side, clips to server-sampled terrain, and clears inside cut contours.',
  'Terrain survey stores world-column surface heights, extends sampling for civil modules and bridge-pier depth, and compresses the result for deterministic client preview and server planning.',
  'Opposite tunnel portals rotate both source placement and block facing. Portal air opens the mouth; structure void preserves existing structure/world.',
  'Bridge piers repeat at configurable intervals. Their bottommost structural layer extends per column to terrain with configurable penetration; out-of-range whole piers are skipped with preview notices.',
  'A draggable ImGui window initially at the right of Axiom manages seven template slots, terrain parameters and survey actions.',
  'Editable SNBT preset bundles save/load all template slots and tool settings with atomic writes, version/coordinate/missing-block checks and legacy local-template migration.',
  'Updated Chinese portable guide with 17 sections / 25 images and current numbered blocker audit.'
 ],
 'verification':[
  '65 unit/compatibility tests include actual Axiom mixin transform and sparse two-million-wide / 5000-high clipboards plus early oversized-air budget rejection.',
  'Template network and NBT round trips preserve >255 coordinates and strut Y=4200; legacy packed strut NBT also loads.',
  'All seven preset slots and settings survive save/load, direct SNBT text edits and atomic replacement; absent block mods and traversal filenames are rejected.',
  'Both left-cut/right-fill and mirrored right-cut/left-fill use the requested materials, preserve ground clipping, clear the cut corridor and round-trip height packets.',
  'Insufficient earthwork depth reports an error; uneven pier feet respect independent terrain heights, exact penetration depth and whole-pier minimum-height skipping.',
  'Both tunnel mouths use correctly reversed coordinates and directional stair states with clear doorways.',
  'Real server survey, authoritative construction, undo and redo include ordinary bed, fill, bridge piers and tunnel portals in one job.',
  '83 full native tests and 56 tests without optional P&W/Copycats include existing long lines, all terrain-owned electrification, CEE/P&W seams, pavers and vegetation.',
  'Two new diagrams visually inspected; generated HTML embeds all 25 images. Client GUI layout and arbitrary player templates remain in-game verification items.'
 ],
 'limits':[
  'Auxiliary earthworks/portal/pier slots handle civil blocks and rail datum markers. CEE/P&W electrical modules belong to bed/bridge/tunnel slots.',
  'Earthwork source profiles must cover the required depth/height and contain the desired filled cross-section; unsupported extent is not extrapolated infinitely.',
  'Bridge/tunnel short-run thresholds remain 12m/24m; short runs use earthworks. Unknown/special-block terrain still blocks construction.',
  'Pier whole-footprint height limits and bridge boundaries can skip groups; counts are shown. This is not structural engineering or geological validation.',
  'Bridge abutments, expansion joints, automatic span/structural design and specialized river foundations are not generated.',
  'Work/placement/snapshot/native support budgets remain; removing template dimensions does not remove all resource bounds.',
  'No actual desktop client appearance or arbitrary modpack templates were verified. No installed mods or user saves were modified.'
 ],
 'logs':['验证日志/'+n for n in logs],
 'expected_errors':'Changed-terrain and oversized-tree rejection tests intentionally log errors; final suite totals pass.',
 'deployment':'Workspace release only; installed modpack and user saves untouched.'
}
validation=ROOT/'analysis/rail-electrification/alpha18-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),(ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),(ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha18-挖填方洞门桥柱与预设.md','alpha18-各阶段拦截条件清单.md','alpha17-分地形接触网架.md','alpha16-地形模板自动轨高对齐.md','alpha15-施工植被清理.md','固定半径与固定坡度线路方案.md']:
    sources.append((ROOT/'docs'/name,name))
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in logs]
release.mkdir(parents=True,exist_ok=True);files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
关闭游戏，用本包 JAR 替换旧版附属模组；多人游戏两端同步更新，不要保留多个版本。
模板尺寸上限已取消。新增土建与模板预设窗口，默认在 Axiom 右侧，可拖动和调整大小。
合并挖填方按轨道基准：本地东侧填方、西侧挖方，施工按左右地形分别选择并镜像。
洞门模板 +Z 朝洞内，两端反向放置。桥柱底层逐列延伸至地面，可调间距、高度范围和入土深度。
土建辅助槽只放建筑结构与轨道标记；接触网继续随路基／桥梁／隧道模板。
所有七个模板槽与参数可保存为 config/axiom-connected-loft/presets/*.snbt，读取、替换槽位或文本编辑后更新并分享。
桥柱超高度或边界条件会跳过并显示计数；挖填方剖面高度不足会提示。仍保留实际施工预算与原生连接检查。
操作看图文教程第 16 节及 alpha18-挖填方洞门桥柱与预设.md；剩余规则见 alpha18-各阶段拦截条件清单.md。
65 项单元／兼容检查、83 项完整原生测试、56 项可选模组缺席测试通过。
客户端外观仍需实机检查。本包未自动安装，没有改动用户存档。
JAR SHA-256：{digest}
''',encoding='utf-8');files.append(notes)
archive=release.parent/(NAME+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for p in files:z.write(p,p.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None and len(z.namelist())==len(set(z.namelist()))==len(files)
    assert hashlib.sha256(z.read(NAME+'/'+jar.name)).hexdigest()==digest
print(json.dumps({'jar':str(jar),'zip':str(archive),'sha256':digest,'files':len(files)},ensure_ascii=False,indent=2))
