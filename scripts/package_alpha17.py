"""Verify and package per-terrain catenary templates and the stage-by-stage blocker audit."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.17'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha17-build.log','alpha17-native.log','alpha17-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 76 required tests passed' in contents[1]
assert 'All 49 required tests passed' in contents[2]
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==63
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-17' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    assert 'cn/axiomroads/loft/rail/RailTerrainWires.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==23 and html.count('data:image/png;base64,')==23 and html.count('<h2 ')==16
assert VERSION in html and 'alpha17-validation.json' in html
record={
 'version':VERSION,'date':'2026-10-25','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-17',
 'tests':{'unit_and_compatibility':63,'native_full':76,'native_without_pw_and_copycats':49},
 'changes':[
  'Bridge and tunnel templates now allow supported CEE/P&W electrical parts and CEE pole strut connections.',
  'Terrain sections place their own template nodes, rigid supports, bracket geometry and struts using the existing rail-datum translation and template Z period/phase.',
  'Adjacent sections pair compatible same-mod/same-family endpoint runs by lateral position then height. CEE contact seams share whole-run conflict repair; ordinary CEE wires retain insulated STANDARD type.',
  'P&W cantilever configurations come from the owning template; source targets translate with it, and Inner/Outer parity follows the corresponding track across section changes.',
  'Empty sections do not inherit common frames or get bypass wires; terrain mode suppresses the common independent-pole template, preserving its saved setting for ordinary mode.',
  'Unmatched or cross-mod boundary ports produce nonblocking preview notices. Native support, lateral deviation, span and snapshot checks remain enforced.',
  'Added numbered audit of blockers by stage and updated the portable guide. No blanket relaxation of other survey/construction checks.'
 ],
 'verification':[
  'Double-track CEE templates at distinct heights and periods, shifted selection origins, bridge struts, contact/insulated feeder seam counts, native apply and delayed checks.',
  'Unelectrified bridge gap, no common-frame fallback, no wires across the gap, and wire toggle disabled.',
  'P&W templates with distinct support materials and cantilever parameters, all six insulators, 49 native nodes and 42 wires; actual queued apply, undo and redo.',
  'CEE/P&W mixed terrain frames stay in their own segments and report two incompatible seams without synthetic cross-mod edges.',
  'Existing server survey/recheck/build/undo/redo uses bridge and tunnel templates containing their own contact holders; full legacy CEE/P&W/paving/vegetation and long-line tests pass.',
  'New direct CEE strut fixture pins its remote chunks during delayed verification, matching production construction queue chunk tickets.',
  '16 guide sections and 23 embedded images, plus per-terrain usage notes and a numbered blockers audit.'
 ],
 'limits':[
  'No native CEE-to-P&W connection or automatically generated conversion/transition gantry; unmatched endpoints are notices and should be inspected.',
  'A P&W beam component or CEE strut whose source anchors straddle different terrain sections is not forcibly split into a half-frame.',
  'Per-terrain frames use their own source period and phase; no automatic extra frame at a template seam. Span and deviation can still require template changes.',
  'Common independent-pole mode is inactive for terrain construction. Templates without electrical parts intentionally leave their sections unelectrified.',
  'Other terrain classification, scan budgets, rail-datum compatibility and excavation/transition limitations remain documented and unchanged.',
  'Full client appearance and arbitrary modpack templates remain unverified in game.'
 ],
 'logs':['验证日志/'+n for n in logs],
 'expected_errors':'Changed-terrain and oversized-tree rejection tests intentionally log failures; final suite totals must all pass.',
 'deployment':'Workspace package only. No installed mod or user save modified.'
}
validation=ROOT/'analysis/rail-electrification/alpha17-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),(ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),(ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha17-分地形接触网架.md','alpha17-各阶段拦截条件清单.md','alpha16-地形模板自动轨高对齐.md','alpha15-施工植被清理.md','alpha14-长线预览与地形组合施工.md','地形自适应多模板施工方案.md','固定半径与固定坡度线路方案.md']:
    sources.append((ROOT/'docs'/name,name))
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in logs]
release.mkdir(parents=True,exist_ok=True);files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
关闭游戏，用本包 JAR 替换旧版附属模组；多人游戏两端同步更新，不要保留多个版本。
地形各模板使用自己的CEE／P&W网架、端子和pole strut，跟随轨高自动对齐。
请将所需网架完整复制到各模板并重新勘测；旧模板没有电气件的区段将保持无网架。
地形模式不叠加公共独立网架。相邻段同系统同类接点自动匹配，CEE与P&W不直接互连。
无法配对的交界接点在预览提示；边界不自动补过渡门架，跨距和支撑规则仍有效。
其他可能阻止勘测／施工的规则详见 alpha17-各阶段拦截条件清单.md，可按编号审查。
63 项单元／兼容检查、76 项完整原生测试、49 项可选模组缺席测试通过。
地形变化与巨树超限拒绝测试有预期错误日志，以最终全部通过为准。
客户端外观仍需实机检查。本包未自动安装，没有改动用户存档。
JAR SHA-256：{digest}
''',encoding='utf-8');files.append(notes)
archive=release.parent/(NAME+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for p in files:z.write(p,p.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None and len(z.namelist())==len(set(z.namelist()))==len(files)
    assert hashlib.sha256(z.read(NAME+'/'+jar.name)).hexdigest()==digest
print(json.dumps({'jar':str(jar),'zip':str(archive),'sha256':digest,'bytes':archive.stat().st_size,'tests':record['tests']},ensure_ascii=False))
