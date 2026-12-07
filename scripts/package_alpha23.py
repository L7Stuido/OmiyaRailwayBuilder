"""Package automatic slope tiers and terrain-priority P&W mast trimming."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.23'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha23-build.log','alpha23-native.log','alpha23-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 105 required tests passed' in contents[1]
assert 'All 76 required tests passed' in contents[2]
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==65
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-23' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    assert 'cn/axiomroads/loft/rail/RailEarthworks.class' in z.namelist()
    assert not any('GameTests' in n or 'Diagnostic' in n or '/harness/' in n or n.endswith('.snbt') for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==26 and html.count('data:image/png;base64,')==26 and html.count('<h2 ')==17
assert VERSION in html and 'alpha23-validation.json' in html
assert '护坡材料不无限向上复制' not in md
record={
 'version':VERSION,'date':'2026-10-25','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-23',
 'tests':{'unit_and_compatibility':65,'native_full':105,'native_without_pw_and_copycats':76},
 'changes':[
  'Cut/fill templates are repeatable units. Actual upper/lower exposed edges determine height and outward step; each side mirrors independently, stops at the surveyed ground and clips its final tier. Fill backing extends to track centre; cut clearance follows the slope face.',
  'A shared incremental slope tiler discovers actual missing column coverage and later generates the saved construction plan. New footprint columns receive vegetation discovery before terrain sampling. Submission still consumes the saved survey without resurvey or state equality checks.',
  'Civil slope solids retain priority over buried P&W mast feet. Lower mast sections are omitted while upper masts, beams and electrical equipment remain at their original height. Electrical/beam support-height intersections still report a conflict.',
  'Generic block overlap feedback includes the conflicting block states. The terrain panel displays inferred unit rise/run. Updated illustrated guide and blocker list explain the new behavior.'
 ],
 'verification':[
  'Short fill units reach deeper terrain, short cut units climb above their original height, both sides mirror and final tiers do not exceed their ground boundary.',
  'Curved graded mixed cut/fill produces complete surveyed raster coverage. A missing fill half is rejected explicitly rather than silently leaving the bed unsupported.',
  'Queued expanding survey discovers an outer tree beyond the initial template footprint, builds the extended slope, clears the complete tree, accepts a post-survey oak-to-birch change and undo restores the live birch and pre-construction soil.',
  'A synthetic P&W mast/earthwork intersection preserves the slope and upper beam/arm elevation; native placement and 25 ticks retain support. Civil material at beam-connection height remains an explicit conflict.',
  'Representative straight/curved routes using the existing local user preset did not reproduce the exact original 18 conflicts; the original route controls were unavailable. The release does not claim exact screenshot reproduction.',
  '105 full native, 76 optional-absence and 65 unit/compatibility checks passed. Existing single-survey construction, terrain styles, wires, history and vegetation corridor regressions remain covered.'
 ],
 'limits':[
  'World height/border, permissions, plan/scan/network budgets and a 1024-tier loop guard remain. Slope units whose contour never meets the ground produce feedback instead of unlimited expansion.',
  'Legacy presets are readable, but old full-height profiles repeat as whole units. Recopy a single desired tier and inspect the rise/run displayed in the panel.',
  'The mast trimming rule is implemented for P&W support columns. Full conflicts at a beam or electrical support elevation remain blocked.',
  'The exact original red-box screenshot and client-side rendering still require in-game confirmation; native tests do not verify Axiom UI appearance.',
  'Artifacts only. Installed mods and user saves were not modified; local preset data is excluded from the release.'
 ],
 'logs':['验证日志/'+n for n in logs],
 'expected_errors':'Intentional oversized-tree and other rejection cases may log errors; final required suite counts pass.'
}
validation=ROOT/'analysis/rail-electrification/alpha23-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),(ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),(ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha23-护坡单元续接与杆底截短.md','alpha23-各阶段拦截条件清单.md','alpha22-单次勘测与沿线植被扫描.md','alpha22-挖填方洞门桥柱与预设.md','alpha22-地形归并水上桥梁与上方清空.md','alpha21-连续勘测与两阶段植被施工.md','alpha20-挖填方高度检查与重复勘测修复.md','alpha17-分地形接触网架.md','alpha16-地形模板自动轨高对齐.md','alpha15-施工植被清理.md','固定半径与固定坡度线路方案.md']:
    sources.append((ROOT/'docs'/name,name))
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in logs]
release.mkdir(parents=True,exist_ok=True);files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
关闭游戏，用本包 JAR 替换旧版附属模组；多人游戏两端同步更新，不要保留多个版本。
更新后重新点击“服务端勘测并预览”。旧预设可读取；建议按绿框重存一组护坡单元。
单元按地形向上／下及向外续接，最后一层裁到地面；面板显示每层高度和外移格数。
护坡优先。P&W 杆底被占时截短下段，横杆、腕臂、接触线高度保持不变；达到连接格仍提示冲突。
勘测按实际续接落点扩展，并先计算新增范围植被。提交直接用保存结果，不复测。
65 项单元／兼容检查、105 项完整原生测试、76 项可选模组缺席测试通过。
使用说明见 alpha23-护坡单元续接与杆底截短.md 和图文教程。旧版文档属于历史说明。
原截图的精确路径没有提供，不能确认全部 18 处红框原因相同；客户端外观仍需实机检查。
本包未自动安装，没有改动用户存档。
JAR SHA-256：{digest}
''',encoding='utf-8');files.append(notes)
archive=release.parent/(NAME+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for p in files:z.write(p,p.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None and len(z.namelist())==len(set(z.namelist()))==len(files)
    assert hashlib.sha256(z.read(NAME+'/'+jar.name)).hexdigest()==digest
print(json.dumps({'jar':str(jar),'zip':str(archive),'sha256':digest,'files':len(files)},ensure_ascii=False,indent=2))
