"""Package single-survey construction and clarified corridor vegetation progress."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.22'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha22-build.log','alpha22-native.log','alpha22-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 99 required tests passed' in contents[1]
assert 'All 72 required tests passed' in contents[2]
assert all('648m, 8427 columns, 160113 reads, 0 removals' in s for s in contents[1:])
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==65
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-22' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    for name in ['RailTerrainQueue','RailVegetation$Result','RailPreviewState','RailFootprint']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==25 and html.count('data:image/png;base64,')==25 and html.count('<h2 ')==17
assert VERSION in html and 'alpha22-validation.json' in html and md.count('alpha.22 验证直接使用')==1
assert '提交前重新勘测，地形改变则反馈' not in md
record={
 'version':VERSION,'date':'2026-10-25','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-22',
 'tests':{'unit_and_compatibility':65,'native_full':99,'native_without_pw_and_copycats':72},
 'changes':[
  'Adaptive construction consumes the saved survey request, terrain classification, height columns and immutable vegetation removals. Submission does not start another terrain/vegetation scan or compare terrain hashes.',
  'Saved vegetation skips the old scanned-state equality check. The clearing list is retained without traversal queues or a reference plan; construction still snapshots current blocks before clearing and placement.',
  'Vegetation progress distinguishes cumulative block reads (including air and repeated tree searches) from deduplicated planned removals. UI explains the path-following corridor and conservative aligned-template cross section.',
  'Updated guide, release instructions and stage blocker list for the single-survey workflow. Existing two-stage initial survey, preview recovery and undo/redo behavior remain.'
 ],
 'verification':[
  'Queued terrain build accepts deliberately changed sampled dirt and tunnel blocks, immediately enters construction rather than survey, matches the saved plan, and undo restores live pre-construction gold/dirt.',
  'Selected off-corridor trunk changed from oak to birch still clears; a plant added after survey outside route blocks remains, showing construction does not rediscover vegetation. Undo restores birch, not the old survey oak.',
  'Consumed survey tokens cannot be replayed. Cancelled surveys do not mutate the world. Repeated user-requested surveys and unified build/undo/redo continue to pass.',
  'A 648m curved route scans 8427 vertical columns and 160113 block reads in an empty world, with zero removals. All route samples are covered and a distant corner inside the route bounding rectangle is excluded.',
  '99 full native tests, 72 tests without optional P&W/Copycats and 65 unit/compatibility tests pass, including existing rail, electrification, terrain and history coverage.'
 ],
 'limits':[
  'Surveyed terrain and removal lists are intentionally not refreshed during submission; changing route controls, templates or parameters requires a new survey.',
  'Initial vegetation discovery follows the route cross section using the union of aligned template bounds and configured margins, plus boundary coverage. A wide unused template can enlarge that corridor; whole-tree searches may leave it.',
  'Player/dimension binding, 12000-game-tick token expiry, cancellation, consumption and one active construction remain. These do not rescan terrain.',
  'Live placement/network authorization and geometry validation, undo snapshots and history consistency checks remain. Ordinary non-adaptive vegetation builds retain their immediate scan-state check.',
  'The screenshot does not identify a specific naturally changing block; old full-state comparisons could react to leaf or fluid updates without a manual terrain edit.',
  'Axiom client visuals still need in-game confirmation. Installed mods and user saves were not modified.'
 ],
 'logs':['验证日志/'+n for n in logs],
 'expected_errors':'Oversized-tree and other intentional rejection cases may log errors; final required suite counts pass.',
 'deployment':'Workspace artifacts only.'
}
validation=ROOT/'analysis/rail-electrification/alpha22-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),(ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),(ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha22-单次勘测与沿线植被扫描.md','alpha22-各阶段拦截条件清单.md','alpha22-挖填方洞门桥柱与预设.md','alpha22-地形归并水上桥梁与上方清空.md','alpha21-连续勘测与两阶段植被施工.md','alpha20-挖填方高度检查与重复勘测修复.md','alpha17-分地形接触网架.md','alpha16-地形模板自动轨高对齐.md','alpha15-施工植被清理.md','固定半径与固定坡度线路方案.md']:
    sources.append((ROOT/'docs'/name,name))
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in logs]
release.mkdir(parents=True,exist_ok=True);files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
关闭游戏，用本包 JAR 替换旧版附属模组；多人游戏两端同步更新，不要保留多个版本。
更新后点击“服务端勘测并预览”一次，再提交施工；旧模板预设兼容。
本版取消地形模式的提交前复测与植被状态比较。分类、高度、清理清单直接使用本次勘测结果。
施工前快照记录实际方块，先清植被再施工，撤销恢复施工前真实状态。
扫描沿每个线路截面外扩并跟随弯道、坡度，不按首尾包围盒扫描。整树搜索可超出走廊。
进度区分累计检查次数（含空气及重复检查）与预计清理格数；648m 曲线测试为 160113 次读取、0 格清理。
65 项单元／兼容检查、99 项完整原生测试、72 项可选模组缺席测试通过。
使用说明见 alpha22-单次勘测与沿线植被扫描.md 和图文教程。旧版文档是历史说明，当前提交不复核。
客户端外观仍需游戏内确认。本包未自动安装，没有改动用户存档。
JAR SHA-256：{digest}
''',encoding='utf-8');files.append(notes)
archive=release.parent/(NAME+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for p in files:z.write(p,p.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None and len(z.namelist())==len(set(z.namelist()))==len(files)
    assert hashlib.sha256(z.read(NAME+'/'+jar.name)).hexdigest()==digest
print(json.dumps({'jar':str(jar),'zip':str(archive),'sha256':digest,'files':len(files)},ensure_ascii=False,indent=2))
