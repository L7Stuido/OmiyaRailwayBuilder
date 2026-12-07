"""Package verified terrain preview recovery and civil-height diagnostics."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.20'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha20-build.log','alpha20-native.log','alpha20-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 92 required tests passed' in contents[1]
assert 'All 65 required tests passed' in contents[2]
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==65
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-20' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    for name in ['RailTerrain','RailTerrainWorks','RailTerrainSurface','RailPresets','RailPreviewState']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==25 and html.count('data:image/png;base64,')==25 and html.count('<h2 ')==17
assert VERSION in html and 'alpha20-validation.json' in html
assert '未确定区段仍暂停' not in html
record={
 'version':VERSION,'date':'2026-10-25','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-20',
 'tests':{'unit_and_compatibility':65,'native_full':92,'native_without_pw_and_copycats':65},
 'changes':[
  'Valid editor input and placeable plan have independent lifetimes. A failed terrain plan or render clears the plan while retaining current survey input.',
  'The survey button schedules recalculation before sending current controls, templates and settings, avoiding a previous-frame request. Explicit path clearing still discards input.',
  'Tall cut terrain no longer fails the old shared upper/lower template height check. Generated cut slopes remain and overhead clearance extends through the surveyed column.',
  'Fill still requires ground support. Its depth uses actual east-side fill solids rather than clipboard padding; errors identify route side, required/available depth, missing blocks and world Y coordinates.',
  'Updated the portable 17-section / 25-image guide, current earthwork instructions, blocker audit and screenshot-error explanation.'
 ],
 'verification':[
  'Both sides of tall cut terrain clear above a shorter profile while preserving slope and bed materials, including when the interval inherits a fill style.',
  'Left and right shallow fill report required depth 3, available depth 2 and missing depth 1; bottom clipboard air is not treated as fill material.',
  'A real failed RailPlan clears the previous placeable plan but retains current survey input. Repaired configuration restores preview; render failure retains input; moved and cleared controls cannot reuse stale input.',
  'Three actual queued server surveys run consecutively: first succeeds but shallow-fill preview fails, replacing the earthwork template allows the second preview, and a third survey succeeds without redrawing controls.',
  '92 full native tests and 65 tests without P&W/Copycats pass, covering existing earthworks, high clearance, water bridges, terrain merging, CEE/P&W, long routes and undo/redo.',
  '65 unit and compatibility tests pass, including transformation of the actual mapped Axiom classes. Package checks verify guide image embedding and JAR version/protocol/hash.'
 ],
 'limits':[
  'Water detection uses the configured horizontal survey corridor and downward survey depth. Water above the route alone does not force a bridge.',
  'Actual bridge/tunnel/earthwork templates are still required when their styles are selected; insufficient fill depth still reports the affected station and side. Taller cut ground is cleared inside the generated footprint without extrapolating slope materials.',
  'Unknown terrain merging does not waive track/electrical geometry conflicts, native support, permissions, world boundaries or old-network snapshot checks.',
  'Upward clearing covers the actual cut/fill footprint. Whole-tree removal remains a separate optional feature.',
  'The existing 12-million-read and one-million-planned-block budgets remain. Very high or long clearance areas may require shorter construction sections.',
  'Bridge-pier range and boundary checks may skip groups. Automatic abutments, structural span design and specialized river foundations remain outside this release.',
  'Desktop client appearance and arbitrary player templates still require in-game verification. Installed mods and user saves were not modified.'
 ],
 'logs':['验证日志/'+n for n in logs],
 'expected_errors':'Changed-terrain and oversized-tree rejection tests intentionally log errors; final suite totals pass.',
 'deployment':'Workspace release only; installed modpack and user saves untouched.'
}
validation=ROOT/'analysis/rail-electrification/alpha20-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),(ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),(ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha20-挖填方高度检查与重复勘测修复.md','alpha20-地形归并水上桥梁与上方清空.md','alpha20-挖填方洞门桥柱与预设.md','alpha20-各阶段拦截条件清单.md','alpha17-分地形接触网架.md','alpha16-地形模板自动轨高对齐.md','alpha15-施工植被清理.md','固定半径与固定坡度线路方案.md']:
    sources.append((ROOT/'docs'/name,name))
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in logs]
release.mkdir(parents=True,exist_ok=True);files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
关闭游戏，用本包 JAR 替换旧版附属模组；多人游戏两端同步更新，不要保留多个版本。
更新后重新点击“服务端勘测并预览”。旧预设可继续读取。
本版修复地形预览失败后再次勘测被“无有效预览”拦截的问题，保留控制点与当前线路参数。
勘测按钮先更新输入再提交，修改模板后可直接再次勘测，无需重画路径。
挖方地形高于保存的护坡模板时继续清空上方，保留模板结构，不无限向上复制护坡材质。
填方确实不够深时，反馈左右侧、所需深度、实体覆盖深度及还差多少格；增加选区底部空气不算增加填方实体。
加深东半侧填方实体后保存并重新勘测，或调整线路使用桥梁。两侧挖方、两侧填方及混合挖填均支持。
前版未知段继承、水上桥梁、不足 5m 区段归并及挖填方上方清空规则保留。
65 项单元／兼容检查、92 项完整原生测试、65 项可选模组缺席测试通过。
详细说明见 alpha20-挖填方高度检查与重复勘测修复.md；教程、土建说明和拦截条件清单也已更新。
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
