"""Verify and package alpha.14 workspace outputs only."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.14'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha14-build.log','alpha14-native.log','alpha14-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 64 required tests passed' in contents[1]
assert 'All 39 required tests passed' in contents[2]
for kind in ['CEE','PW']:assert f'ACL radius >=200 {kind} four-track matrix: 24' in contents[1]
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==63
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-14' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    assert 'cn/axiomroads/loft/rail/RailTerrainQueue.class' in z.namelist()
    assert 'cn/axiomroads/loft/core/FarPreview.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==21 and html.count('data:image/png;base64,')==21 and html.count('<h2 ')==14
assert VERSION in html and 'alpha14-validation.json' in html
record={
    'version':VERSION,'date':'2026-10-24','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-14',
    'tests':{'unit_and_compatibility':63,'native_full':64,'native_without_pw_and_copycats':39,'r200_plus_cee':24,'r200_plus_pw':24},
    'changes':{
        'footprint':'Default-on four longitudinal corners of actual plan bounds; cached geometry; camera-relative ray compression inside projection far plane, local fog disable/restore and depth-independent render. Optional block preview toggle. No chunk loading for drawing.',
        'repair':'Horizontal +/-8 and vertical +/-4. PW separate-module span prediction now checks both Inner/Outer parities using the same native width-fit as final placement. Contact deviation measures lateral error at projected track stations rather than confusing longitudinal endpoint rounding with lateral drift; 0.75-block tolerance remains.',
        'terrain':'Experimental server-thread incremental whole-width survey; base/bridge/tunnel template slots, track-marker alignment checks, metre segments, visible reasons/types, immutable owner/dimension-bound expiring token, pre-write hash resurvey, mixed structural sweep and continuous rail/electrical graph, unified undo/redo.',
        'limits':'4096 reads or approximately 4ms per survey tick; at most one newly pinned chunk per tick; at most 64 survey tickets; 12 million reads; classification samples every ~1m and every transverse block. Single native chunk generation and plan generation remain synchronous.'
    },
    'verification':[
        '4km distant-coordinate projection preserves camera ray and remains inside far plane; near/behind-camera points remain finite.',
        'Actual moved support bounds and +/-8 repair outer ring; R200/R300/R1000 at four headings and both turn directions for four-track CEE and PW.',
        'New PW matrix reproduced a final-contact conflict before predictor fix; it includes native alternating arms and width fitting.',
        'Diagnostic run isolated longitudinal mount rounding falsely failing at a five-metre span endpoint. Unit tests independently check circular sagitta, genuine lateral drift rejection, longitudinal quantization and distant-coordinate grades.',
        'Terrain bed/bridge/tunnel classification; outer-column block-entity UNKNOWN retained; data codec roundtrip.',
        'Native server survey and stale-world rejection before writing; mixed template placement, tunnel air mask, bridge material, rail/CEE continuity, native undo/redo and cancellation.',
        'Tunnel regression fixture selects an excavated cell outside native invisible track-helper footprint; a helper cell is correctly occupied after construction.',
        'The optional-mod-absent suite first passed all assertions but stuck in native ChunkMap.scheduleUnload at shutdown. Preserved two thread dumps; the final survey test now leaves 100 ticks for generation references to settle before ending the disposable server.',
        'Guide has 14 sections and 21 embedded images; new diagram visually inspected.'
    ],
    'not_implemented':[
        'Automatic cut/fill slopes, piers to foundation, portal/abutment transition modules, rigid spans, per-section tunnel electrical-support templates and manual station overrides.',
        'Unknown/cut/fill sections cannot be automatically constructed in this release; feedback includes station range.',
        'Full client modpack visual confirmation and arbitrary user clipboard coverage remain outstanding; R>=200 alone does not guarantee a conflict-free arbitrary template.'
    ],
    'logs':['验证日志/'+n for n in logs],
    'deployment':'Workspace JAR/ZIP only; no installed mod or user world modified.'
}
validation=ROOT/'analysis/rail-electrification/alpha14-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
release.mkdir(parents=True,exist_ok=True)
sources=[(jar,jar.name),(validation,validation.name),
    (ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),
    (ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha14-长线预览与地形组合施工.md','地形自适应多模板施工方案.md','固定半径与固定坡度线路方案.md']:sources.append((ROOT/'docs'/name,name))
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in logs]
files=[]
for source,name in sources:
    target=release/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(source,target);files.append(target)
notes=release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge
关闭游戏，用本包 JAR 替换旧版附属模组；不要保留多个版本。多人游戏两端同步更新。
默认开启四线占地预览，左侧可关闭实体方块预览。冲突修正扩大为水平 ±8、竖向 ±4 格。
新增地形自适应组合施工（试验）：三份结构模板、服务端勘测、分色预览、提交前复核和统一撤销。
详细准备方法及限制请先阅读 alpha14-长线预览与地形组合施工.md。
护坡、桥墩落地、洞门／桥台过渡和洞顶网架切换尚未实现。挖填方和未知区段会提示处理。
63 项单元／兼容检查、64 项完整原生测试、39 项可选模组缺席测试通过。
R200、R300、R1000 四线 CEE／P&W 分别通过 24 组，但任意模板仍须通过原生支撑及线形检查。
地形变化拒绝测试会在验证日志中留下预期的 Terrain survey failed，不表示整套测试失败。
客户端外观仍需实机检查。本包未自动安装，没有改动用户存档。
JAR SHA-256：{digest}
''',encoding='utf-8');files.append(notes)
archive=release.parent/(NAME+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for p in files:z.write(p,p.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None
    assert len(z.namelist())==len(set(z.namelist()))==len(files)
    assert hashlib.sha256(z.read(NAME+'/'+jar.name)).hexdigest()==digest
print(json.dumps({'jar':str(jar),'zip':str(archive),'sha256':digest,'bytes':archive.stat().st_size,'tests':record['tests']},ensure_ascii=False))
