"""Package verified terrain merging, water bridges, and earthwork clearance."""
from pathlib import Path
import hashlib,json,re,shutil,zipfile
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
VERSION='0.3.0-alpha.19'
NAME=f'axiom-connected-loft-{VERSION}-含图文教程'
release=ROOT/'build/releases'/NAME
jar=ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs=['alpha19-build.log','alpha19-native.log','alpha19-without-pw.log']
contents=[(ROOT/'build'/n).read_text(encoding='utf-8') for n in logs]
assert all('BUILD SUCCESSFUL' in s for s in contents)
assert 'All 88 required tests passed' in contents[1]
assert 'All 61 required tests passed' in contents[2]
reports=[ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports)==65
assert all(sum(int(r.get(n,0)) for n in ['errors','failures','skipped'])==0 for r in reports)
digest=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-19' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    for name in ['RailTerrain','RailTerrainWorks','RailTerrainSurface','RailPresets']:
        assert f'cn/axiomroads/loft/rail/{name}.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md=(ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs=re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
html=(ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert len(refs)==25 and html.count('data:image/png;base64,')==25 and html.count('<h2 ')==17
assert VERSION in html and 'alpha19-validation.json' in html
assert '未确定区段仍暂停' not in html
record={
 'version':VERSION,'date':'2026-10-25','jar':str(jar.relative_to(ROOT)),'sha256':digest,'protocol':'rail-alpha-19',
 'tests':{'unit_and_compatibility':65,'native_full':88,'native_without_pw_and_copycats':61},
 'changes':[
  'Unknown terrain intervals inherit the longer adjacent style, with predecessor preferred on ties. An entirely unknown route falls back to ordinary bed.',
  'Below-route water and waterlogged blocks within the survey corridor force bridges. Their full longitudinal voxel footprint is protected against short-run merging.',
  'Other runs shorter than 5 metres merge into the longer adjacent run, repeatedly until stable. Exact 5-metre runs remain. This replaces the old 12m bridge / 24m tunnel conversions.',
  'Both cut and fill clear above the actual generated slope tops and the base rail corridor, preserving structures from the same plan.',
  'Server survey extends upward to each column heightmap ceiling when earthworks are configured. Detached overhead blocks are surveyed and rechecked without becoming the original-band ground datum.',
  'Updated terrain GUI explanations, the portable 17-section / 25-image guide, the civil works instructions and the numbered blocker audit.'
 ],
 'verification':[
  'Unknown head, tail and interior runs, longer-neighbour selection, equal-length ties and all-unknown fallback.',
  'Every terrain style at 4m and 5m, fractional sample spacing, alternating tiny sections, a single short route and protected short water bridges.',
  'Real server survey of shallow water, a waterlogged slab, an unsafe chest above water and water above the route. Actual bridge-template placement covers the wet voxel.',
  'Both-sided cuts and both-sided fills clear slopes and corridor while retaining planned slope and bed materials. Existing mixed cut/fill tests remain.',
  'High floating iron blocks and leaves beyond template height are scanned and cleared, not mistaken for supporting terrain. New higher glass changes the resurvey hash.',
  'Authoritative queued construction clears an overhead diamond block and a chest; undo restores the block, chest and three diamonds; redo clears them again.',
  '88 full native tests and 61 tests without P&W/Copycats pass, including existing CEE/P&W, long routes, terrain-owned electrification, presets, civil modules, pavers, vegetation and undo/redo.',
  '65 unit and compatibility tests pass. The generated HTML embeds all 25 images; package contents and JAR version/protocol/hash are verified.'
 ],
 'limits':[
  'Water detection uses the configured horizontal survey corridor and downward survey depth. Water above the route alone does not force a bridge.',
  'Actual bridge/tunnel/earthwork templates are still required when their styles are selected; insufficient profiles still report the affected station.',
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
validation=ROOT/'analysis/rail-electrification/alpha19-validation.json'
validation.write_text(json.dumps(record,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
sources=[(jar,jar.name),(validation,validation.name),(ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),(ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md')]
for name in ['alpha19-地形归并水上桥梁与上方清空.md','alpha19-挖填方洞门桥柱与预设.md','alpha19-各阶段拦截条件清单.md','alpha17-分地形接触网架.md','alpha16-地形模板自动轨高对齐.md','alpha15-施工植被清理.md','固定半径与固定坡度线路方案.md']:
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
红色未知地形取相邻较长段样式，等长取前段；全线未知时采用普通路基。
线路下方探到水或含水方块优先采用桥梁，桥段覆盖水体格，即使不足 5m 也保留。
其他不足 5m 的区段并入相邻较长段，等长取前段；恰好 5m 保留。旧 12m／24m 转换已替换。
挖方和填方都清空通道、实际护坡占地上方至各列最高现有方块，保留本次模板结构和网架。
高处悬空方块、树叶也纳入清空与复核；整树寻根仍有独立开关。施工、撤销和重做包含本次清空。
支持左挖右填、左填右挖、两侧挖方、两侧填方。普通路基／桥梁／隧道继续使用各自的网架。
对应模板、剖面覆盖、实际施工预算、权限、原生连接和快照复核仍需满足。
操作看图文教程第 13、16 节；详细规则及剩余拦截项见 alpha19 开头的三份说明。
65 项单元／兼容检查、88 项完整原生测试、61 项可选模组缺席测试通过。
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
