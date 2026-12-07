"""Verify alpha.16 test reports and package the rail-datum alignment release."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.16'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha16-build.log','alpha16-native.log','alpha16-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 72 required tests passed' in contents[1]
assert 'All 47 required tests passed' in contents[2]
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==63
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-16' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    assert 'cn/axiomroads/loft/rail/RailTerrain$Alignment.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==23 and html.count('data:image/png;base64,')==23 and html.count('<h2 ')==16
assert VERSION in html and 'alpha16-validation.json' in html
record={
 'version':VERSION,'date':'2026-10-24','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-16',
 'tests':{'unit_and_compatibility':63,'native_full':72,'native_without_pw_and_copycats':47},
 'changes':[
  'Bridge and tunnel templates translate to ordinary-bed rail markers using actual lateral and vertical offsets; raw saved clipboard bounds and data remain unchanged.',
  'One-to-one left-to-right correspondence for 1-4 lanes; explicit feedback for missing markers, lane counts, spacing, relative elevation and material mismatch.',
  'Structural sweeping translates full source geometry and tunnel excavation; deep foundations remain below the ordinary-bed origin.',
  'Tunnel sweep prioritizes solid voxels over clear masks and separates their lateral runs so extra clipboard air cannot carve diagonal walls or decks.',
  'Clearance compares source heights in the common rail datum with fractional marker offsets; survey horizontal bounds include translated templates.',
  'Client shows per-template translation. Preview and server planning share alignment; existing vegetation envelope and undo/redo use the final plan.'
 ],
 'verification':[
  'Single/double/four-track markers, repeated longitudinal markers, NBT and network template roundtrip; incompatible layouts rejected.',
  'Two-track bridge/tunnel sweep on flat, uphill and downhill routes with cant and micro-offsets; rail clearance and tunnel air masks checked.',
  'Fractional marker height difference, eight-block-deep foundation, footprint bounds, shifted outer survey column.',
  'Existing native survey/recheck/build/undo/redo/cancel regression now uses bridge and tunnel templates with different clipboard bottom heights.',
  'Full existing CEE, P&W, paving, vegetation and long-line regressions; isolated server worlds, no installed mods or user saves changed.',
  'Guide has 16 sections and 23 embedded images; new alignment schematic visually reviewed.'
 ],
 'limits':[
  'Rigid translation only: lane count, spacing, relative elevation and corresponding track material must remain compatible.',
  'Terrain classification, scan budgets, bridge foundations, portal/abutment transitions and earthwork limitations remain unchanged.',
  'Bridge/tunnel structural templates still exclude electrical nodes; common railway and catenary templates generate them once along the route.',
  'Game client appearance and arbitrary modpack templates still need in-game verification; old built routes do not move automatically.'
 ],
 'logs':['验证日志/'+n for n in logs],
 'expected_errors':'Changed-terrain and oversized-tree rejection tests intentionally log failures; final suite totals must all pass.',
 'deployment':'Workspace package only. No installed mod or user save modified.'
}
validation=ROOT/'analysis/rail-electrification/alpha16-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),(ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),(ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha16-地形模板自动轨高对齐.md','alpha15-施工植被清理.md','alpha14-长线预览与地形组合施工.md','地形自适应多模板施工方案.md','固定半径与固定坡度线路方案.md']:
    sources.append((ROOT/'docs'/name,name))
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in logs]
release.mkdir(parents=True,exist_ok=True);files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
关闭游戏，用本包 JAR 替换旧版附属模组；多人游戏两端同步更新，不要保留多个版本。
桥梁和隧道模板按轨道标记自动对齐普通路基的轨高与横向位置，无需统一选区底部。
原始模板可以重用，请重新点击“服务端勘测并预览”；已施工的旧线路不会自动移动。
复线仍须保持股数、线间距、股间高差和对应材质兼容。详情见 alpha16-地形模板自动轨高对齐.md。
63 项单元／兼容检查、72 项完整原生测试、47 项可选模组缺席测试通过。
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
