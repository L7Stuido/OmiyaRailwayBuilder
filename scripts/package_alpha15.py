"""Verify final alpha.15 outputs and package the addon, illustrated guide and logs."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.15'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha15-build.log','alpha15-native.log','alpha15-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 68 required tests passed' in contents[1]
assert 'All 43 required tests passed' in contents[2]
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==63
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-15' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    assert 'cn/axiomroads/loft/rail/RailVegetation$Scan.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==22 and html.count('data:image/png;base64,')==22 and html.count('<h2 ')==15
assert VERSION in html and 'alpha15-validation.json' in html
record={
 'version':VERSION,'date':'2026-10-24','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-15',
 'tests':{'unit_and_compatibility':63,'native_full':68,'native_without_pw_and_copycats':43},
 'changes':[
  'Opt-in construction vegetation clearing, saved with alignment settings and transmitted in the versioned request. Margin 0-8 blocks (default 2), above-envelope allowance 0-32 (default 8).',
  'Read-only incremental server scan across actual plan bounds and grade. Canopy intrusion traces leaves to wood, connected wood to soil-supported roots, then computes crown ownership against adjacent unselected trunks.',
  'Natural logs/leaves tags, mangrove roots, vanilla plant types; preserve water in waterlogged roots and leave soil. Planned construction blocks take precedence over vegetation removals.',
  'Construction queue integrates all removal cells into existing snapshot, permissions, preflight, undo/redo and rollback. Stale vegetation and over-budget trees reject before writing.',
  'Terrain classification also ignores recognized vegetation. Ordinary, sloped and bridge/tunnel plan envelopes share the scanner.',
  'Terrain metre sampling suppresses sub-ULP voxel-boundary noise in far world coordinates to avoid missing an outer-column special block.'
 ],
 'verification':[
  'Whole root/trunk outside corridor and below base; nearest-tree crown ownership including shared leaves; persistent leaves and unconfirmed wooden structure retained; double flower halves; waterlogged roots retain water.',
  'Read-only scan and packet roundtrip; actual queue placement, undo and redo; stale state rejected and oversized tree queue failure leaves original world blocks.',
  'Sloped envelope and mixed bridge/tunnel template compatibility.',
  'Metre survey coverage checked at positive and negative world coordinates, including +/-20 million blocks; reproduced missed special-block detection before boundary rounding correction.',
  'Existing P&W native undo fixture now pins its chunks until undo to prevent test-only unloading; footprint boundary assertion uses 1e-7 tolerance for large world coordinate arithmetic. No production placement checks relaxed.',
  '15 guide sections and 22 embedded images; new schematic visually inspected.'
 ],
 'limits':[
  'No per-tree client preview; four-line guide still shows structures only. Clearing is resolved on the server after submitting.',
  'Tagged/vanilla-compatible vegetation only; custom untagged roots and large modded canopies may be unrecognized. Leaves traced through at most six face-adjacent steps.',
  'Connected wood group limit: 8192 cells, +/-64 XZ and +/-96 Y from seed. Directly connected trunks/roots are treated as one group.',
  'No natural-generation provenance in Minecraft: a wooden build connected to a grounded leafy tree may be recognized as part of it.',
  '12 million reads, 200000 removal cells; up to 4096 scan reads per tick under the shared approximately 8ms construction budget. Native chunk loading and plan/envelope generation remain synchronous.',
  'Full client UI appearance and arbitrary modpack vegetation remain unverified.'
 ],
 'logs':['验证日志/'+n for n in logs],
 'expected_errors':'Oversized-tree rejection and changed-terrain rejection tests intentionally emit error logs; suite totals must all pass.',
 'deployment':'Workspace package only. No installed mod or user save modified.'
}
validation=ROOT/'analysis/rail-electrification/alpha15-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),(ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),(ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha15-施工植被清理.md','alpha14-长线预览与地形组合施工.md','地形自适应多模板施工方案.md','固定半径与固定坡度线路方案.md']:sources.append((ROOT/'docs'/name,name))
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in logs]
release.mkdir(parents=True,exist_ok=True);files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
关闭游戏，用本包 JAR 替换旧版附属模组；多人游戏两端同步更新，不要保留多个版本。
新功能在左侧勾选“施工清理植被（整树寻根）”，默认关闭；外扩默认 2 格，上方余量默认 8 格。
清理侵入线路的花草、树木，树冠追踪至线框外或路基下方树根；铁路撤销／重做包括植被。
详细操作、整树识别边界见 alpha15-施工植被清理.md。
63 项单元／兼容检查、68 项完整原生测试、43 项可选模组缺席测试通过。
巨树超限拒绝及地形变化拒绝测试会留下预期错误日志，以最终全部通过为准。
客户端界面外观及任意模组植被仍需实机检查。本包未自动安装，没有改动用户存档。
JAR SHA-256：{digest}
''',encoding='utf-8');files.append(notes)
archive=release.parent/(NAME+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for p in files:z.write(p,p.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None and len(z.namelist())==len(set(z.namelist()))==len(files)
    assert hashlib.sha256(z.read(NAME+'/'+jar.name)).hexdigest()==digest
print(json.dumps({'jar':str(jar),'zip':str(archive),'sha256':digest,'bytes':archive.stat().st_size,'tests':record['tests']},ensure_ascii=False))
