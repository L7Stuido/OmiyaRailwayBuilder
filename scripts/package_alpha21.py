"""Package verified continuous terrain coverage and two-stage vegetation planning."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.21'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha21-build.log','alpha21-native.log','alpha21-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 98 required tests passed' in contents[1]
assert 'All 71 required tests passed' in contents[2]
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==65
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-21' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    for name in ['RailTerrain','RailTerrainWorks','RailTerrainSurface','RailVegetation','RailPreviewState','RailFootprint']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==25 and html.count('data:image/png;base64,')==25 and html.count('<h2 ')==17
assert VERSION in html and 'alpha21-validation.json' in html and md.count('alpha.21 新增 256 方向')==1
record={
 'version':VERSION,'date':'2026-10-25','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-21',
 'tests':{'unit_and_compatibility':65,'native_full':98,'native_without_pw_and_copycats':71},
 'changes':[
  'Terrain probes trace continuous transverse rows and longitudinal edges, include exact endpoints, both path/loft tangent conventions and a one-voxel halo. All resulting columns are sampled from the server; no neighbour-height substitution.',
  'Path geometry survives incomplete civil/electrical plans. The renderer can show terrain colours and four conservative template reference lines without a placeable plan; successful plans retain actual-block footprint lines.',
  'Adaptive terrain mode enables vegetation discovery before terrain classification. The second stage reads a post-clear view of selected whole trees/plants, retaining water from waterlogged roots and unselected wood structures as real terrain.',
  'Survey and cancel do not mutate the world. Submission repeats both stages and fingerprints original removed blocks, including off-corridor trunks. Construction snapshots first, clears vegetation before placing route blocks, and includes all changes in unified undo/redo.',
  'Prepared survey vegetation is transferred to construction instead of being rescanned using a different envelope. Concurrent direct construction/history commands cannot bypass an active terrain survey.',
  'Updated portable illustrated guide, stage blocker list, civil instructions and release notes; adaptive pre-survey bounds conservatively include every aligned template.'
 ],
 'verification':[
  'A new negative-coordinate diagonal civil regression failed on alpha.20 at -265, 96, -632 with the same missing-height error; all 256 directions now pass. The user exact control points were not available.',
  'Thirty-metre source period, shifted/asymmetric/mirrored earthwork templates, curved positive/negative grades, fractional section boundaries and depth-one piers are exercised.',
  'Actual queued diagonal server survey, preview, earthwork construction and undo pass.',
  'Failed plans retain independently renderable path and four template guide lists, never a placeable stale plan. Clearing input removes guides too.',
  'Two-stage tests verify natural canopy/trunk removal changes classification, retained wood structures still obstruct, waterlogged roots remain water and force bridge classification, and survey leaves the live world intact.',
  'Actual repeated two-stage surveys, build/undo/redo, off-corridor tree-state change rejection and cancel-without-clearing pass.',
  '98 full native and 71 optional-dependency-absent tests pass, including existing CEE/P&W, terrain, long-route and undo/redo suites. 65 unit/compatibility checks pass.'
 ],
 'limits':[
  'First-stage adaptive vegetation uses the conservative union of aligned template envelopes; a wide unused template may widen clearance. Whole-tree roots/crowns may extend outside the guide lines.',
  'Survey is a non-mutating post-clear calculation. Actual clearing happens only after submission/revalidation/snapshot, before route blocks, so cancelling a survey does not remove vegetation.',
  'Failed-plan guides are template reference bounds, not validated per-block construction. No incomplete plan may be submitted.',
  'Configured geometry, permissions, boundary, native support, fill-depth and world/network consistency checks remain, as do read, tree-search, clearing, network-transport and planned-block budgets.',
  'Modded vegetation needs compatible tags or supported native plant types. Waterlogged roots keep their water; unconfirmed wood structures are not expanded as whole trees.',
  'Axiom desktop visual rendering and arbitrary user template appearance still need in-game verification. Installed modpack and user saves were not modified.'
 ],
 'logs':['验证日志/'+n for n in logs],
 'expected_errors':'Stale terrain/tree and oversized-tree rejection tests intentionally log errors; final suite totals pass.',
 'deployment':'Workspace release only; installed modpack and user saves untouched.'
}
validation=ROOT/'analysis/rail-electrification/alpha21-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),(ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),(ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha21-连续勘测与两阶段植被施工.md','alpha21-各阶段拦截条件清单.md','alpha21-挖填方洞门桥柱与预设.md','alpha21-地形归并水上桥梁与上方清空.md','alpha20-挖填方高度检查与重复勘测修复.md','alpha17-分地形接触网架.md','alpha16-地形模板自动轨高对齐.md','alpha15-施工植被清理.md','固定半径与固定坡度线路方案.md']:
    sources.append((ROOT/'docs'/name,name))
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in logs]
release.mkdir(parents=True,exist_ok=True);files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
关闭游戏，用本包 JAR 替换旧版附属模组；多人游戏两端同步更新，不要保留多个版本。
更新后重新点击“服务端勘测并预览”；旧模板预设兼容。
修复斜向土建勘测漏列。计划失败仍显示区段分色和模板参考四线，并说明错误；不能提交不完整计划。
地形适应始终先计算整树／草木移除，再按清理后的地形勘测；含水根系保留水。
勘测预览不改存档。提交复核通过后先清植被再铺线路，清理与施工一次撤销／重做。
普通非地形施工仍保留植被独立开关。地形模式按所有对齐模板的保守范围计算清理，备用宽模板也可能扩大范围。
65 项单元／兼容检查、98 项完整原生测试、71 项可选模组缺席测试通过。
详细说明见 alpha21-连续勘测与两阶段植被施工.md；图文教程和拦截条件清单同步更新。
客户端外观仍需游戏内检查。本包没有自动安装，也未改动用户存档。
JAR SHA-256：{digest}
''',encoding='utf-8');files.append(notes)
archive=release.parent/(NAME+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for p in files:z.write(p,p.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None and len(z.namelist())==len(set(z.namelist()))==len(files)
    assert hashlib.sha256(z.read(NAME+'/'+jar.name)).hexdigest()==digest
print(json.dumps({'jar':str(jar),'zip':str(archive),'sha256':digest,'files':len(files)},ensure_ascii=False,indent=2))
