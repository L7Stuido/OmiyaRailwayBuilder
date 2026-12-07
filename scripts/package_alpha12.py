"""Package verified workspace artifacts; never modify a game installation."""
from pathlib import Path
import hashlib, json, re, shutil, zipfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.12'
name = f'axiom-connected-loft-{VERSION}-含图文教程'
release = ROOT / 'build/releases' / name
jar = ROOT / 'build/libs' / f'axiom-connected-loft-1.21.1-{VERSION}.jar'
log_files = {'build':'alpha12-build.log', 'native':'alpha12-native.log', 'without_pw':'alpha12-without-pw.log'}
logs = {key:(ROOT/'build'/filename).read_text(encoding='utf-8') for key,filename in log_files.items()}
assert all('BUILD SUCCESSFUL' in value for value in logs.values())
assert 'All 58 required tests passed' in logs['native']
assert 'All 35 required tests passed' in logs['without_pw']
reports = [ET.parse(path).getroot() for path in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports) == 58
assert all(int(r.get('failures',0))+int(r.get('errors',0))+int(r.get('skipped',0)) == 0 for r in reports)
digest = hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert f'Implementation-Version: {VERSION}' in z.read('META-INF/MANIFEST.MF').decode()
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-12' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    assert not any('GameTests' in n or 'BuildTests' in n or '/harness/' in n for n in z.namelist())
md = (ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs = re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
assert all((ROOT/'docs'/ref).is_file() for ref in refs)
html = (ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert html.count('<figure>') == len(refs) and html.count('<h2 ') == 13
assert html.count('data:image/png;base64,') == len(refs)
assert VERSION in html and 'alpha12-validation.json' in html
terrain_plan = ROOT/'docs/地形自适应多模板施工方案.md'
assert '规划，尚未实现' in terrain_plan.read_text(encoding='utf-8')
validation = {
    'version':VERSION, 'date':'2026-10-18', 'jar':str(jar.relative_to(ROOT)), 'sha256':digest,
    'validation':{
        'junit_and_mixin':58, 'native_with_pw_and_copycats':58, 'native_without_pw_and_copycats':35,
        'logs':{key:'验证日志/'+filename for key,filename in log_files.items()},
        'paver_raster':'All 256 headings, 5 lateral ribbons, analytic independent coverage and quantized height at 70 per mille / 6 degree cant, negative distant coordinates.',
        'paver_native':'Raised two-track 96m grade joins generated bed to rail surface, protects real nodes, checks partial-layer cells below raised anchors, native connections/materials and helper updates after 25 ticks, undo. Existing three-material persistence/redo and fixed-alignment paving regressions retained.',
        'pw_portals':'All 256 headings, 3 beam heights, independent native model offsets and rotations verify collinearity of every segment and reverse cap. Inner-neighbour and lower-step ballast clearance, exactly 2 shared 13-block upright columns; existing native support/update/undo tests retained.',
        'regressions':'4000m four-track queued construction and undo; dense queued overwrite of old rails/CEE struts, undo/redo; existing geometry, fixed alignment, CEE/PW native wires, tunnels and Copycats+ tests.',
        'fixture_loading':'Dense fake-player fixture explicitly retains old/new plan chunks during direct delayed native shape assertions, after queue tickets expire.',
        'guide':'13 sections; all image references embedded and verified; updated mast diagram visually inspected.'
    },
    'implementation':{
        'paver':'OmiyaPlus profile with local double-precision cubic evaluation and winding-independent barycentric raster; include node straight sections; fill intermediate layers to generated bed; retain center/left/right materials.',
        'anchors':'Free track storage cell uses ceil(Y) when paving enabled. Exact rail center, normal and tangent preserved via native sub-block height; existing constrained endpoints retain their original storage cell.',
        'pw_cap':'Native diagonal AT_POST uses phase 2, ON_POST phase 1; reverse cap is moved by old/new model-offset delta, preserving beam world axis; shared far column follows actual reachable joint.',
        'pw_clearance':'Check foot and inner neighbour at same/lower/upper height, move root column outward one cardinal cell, reuse whole-column and attachment mappings.',
        'protocol':'rail-alpha-12, matching client/server versions required.',
        'terrain_adaptation':'Design only: server survey/preview, bridge-tunnel-bed template composition, then cut/fill slopes and piers. No terrain-aware feature added to UI in this release.'
    },
    'limits':[
        'Exact user clipboard NBT was not available. Full-client visuals, real train travel and pantograph collection still require in-game verification.',
        'Mast repair checks foot and immediate inward neighbours/steps, not a full railway building gauge. Native support rules and geometric conflicts still apply.',
        'Paving joins the generated trackbed only; it does not automatically fill to arbitrary terrain or build bridge piers. Actual constrained endpoints retain their native occupied cell.',
        'Paver calculations use local doubles; upstream Create far-coordinate track rendering remains unchanged.',
        'Existing generated structures are not migrated automatically. Rebuild affected sections with this version.',
        'Terrain classification, bridge/tunnel template sets and procedural earthworks are planned, not implemented.'
    ],
    'deployment':'Workspace JAR/ZIP only. No installed game files or user saves were modified.'
}
analysis = ROOT/'analysis/rail-electrification/alpha12-validation.json'
analysis.write_text(json.dumps(validation,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
release.mkdir(parents=True,exist_ok=True)
shutil.copy2(jar,release/jar.name)
shutil.copy2(analysis,release/analysis.name)
for source,target in [
    ('铁路与接触网图文教程.html','图文教程.html'),
    ('铁路与接触网图文教程.md','铁路与接触网图文教程.md'),
    ('固定半径与固定坡度线路方案.md','固定半径与固定坡度线路方案.md'),
    ('地形自适应多模板施工方案.md','地形自适应多模板施工方案.md')
]:
    shutil.copy2(ROOT/'docs'/source,release/target)
shutil.copytree(ROOT/'docs/rail-guide-assets',release/'rail-guide-assets',dirs_exist_ok=True)
(release/'验证日志').mkdir(exist_ok=True)
for filename in log_files.values():
    shutil.copy2(ROOT/'build'/filename,release/'验证日志'/filename)
(release/'安装与更新说明.txt').write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge

关闭游戏，用本包 JAR 替换旧版附属模组，不要同时保留多个版本。
多人游戏客户端和服务端都须更新到 alpha.12，本版协议标识已更新。
依赖版本见图文教程；Axiom／Connector 仅客户端需要。
旧结构不会自动修补，需要重新生成相关区段。

本版修复：坡道伪装板漏格及抬高后中间空层；P&W 斜向接头错位；柱脚内侧贴近轨基时整柱外移。
三种填隙材质、定线、复线／四线及 CEE／P&W 拉线继续保留。
自动桥隧／路基组合和挖填护坡仅完成规划，见地形自适应多模板施工方案.md。

图文教程.html 可直接打开，图片已内嵌；Markdown 版使用随包图片目录。
58 项单元／兼容检查、58 项完整原生测试、35 项无 P&W／Copycats+ 测试通过。
实际客户端外观、真实列车和受电弓仍需实机检查。
本包未自动安装，没有修改游戏存档。
JAR SHA-256：{digest}
''',encoding='utf-8')
(release/'修复说明.md').write_text('''# alpha.12 更新说明

## 坡道伪装板

修正倾斜三角形的覆盖判断，以局部双精度计算曲面及高度，补回斜向漏格；将轨面与本次生成轨基之间的中间空层填满。沿用 OmiyaPlus 铺面剖面、原生 1～8 层板及中间／左右材质。

启用填隙时，自由轨道的隐形节点存储到上方格，用 RailX 高度偏移保持实际轨面位置，避免占用应放层板的格子。既有约束端点仍保留原占格。原生辅助轨更新不会替换实体层板。不会向任意地面自动填筑，桥墩与地形自适应另行规划。

## P&W 横杆与立杆

斜向反向接头按原生侧挂／杆顶分段相位生成，并补偿反转前后的模型偏移，保持横梁共轴，再由接头实际位置确定对侧整柱。多层横杆和附属电气件复用同一组柱位。

柱脚避让除实际占格外，还检查内侧邻格及其上下一格；贴住轨基时整柱向外移动，横梁及附属件随动。依然执行原生支撑校验。CEE 横梁形状校验失败反馈增加具体坐标和预期／实际连接。

## 验证及后续

58 项单元／兼容检查、58 项完整原生测试、35 项无 P&W／Copycats+ 测试通过。新增全 256 方向的坡度／超高铺面覆盖和三层门架模型轴线检查，以及抬高双线的间隙填充、原生更新和撤销验证。长线原生测试中的假玩家不保留区块，直接延时断言阶段现显式保持测试区块加载，避免队列票据释放后误判原生形状缓存。

随包新增地形自适应方案，按“勘测预览→桥隧路基组合→护坡与桥墩”推进；此功能未在 alpha.12 实现。保留设计线路半径、坡度与超高，按整体净空和地基／覆土分类，支持手动指定区段及统一撤销。

完整结果见 alpha12-validation.json 与验证日志。没有用户完整模板 NBT，客户端外观和真实列车／受电弓运行仍待实机验证。两端同步更新，旧结构需重新施工才应用修复。
''',encoding='utf-8')
archive = release.parent/(release.name+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for path in sorted(release.rglob('*')):
        if path.is_file():z.write(path,path.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None
    assert hashlib.sha256(z.read(name+'/'+jar.name)).hexdigest() == digest
    assert z.read(name+'/'+terrain_plan.name) == terrain_plan.read_bytes()
print(json.dumps({'jar':str(jar),'zip':str(archive),'zip_bytes':archive.stat().st_size,'sha256':digest,'guide_images':len(refs),'tests':[58,58,35]},ensure_ascii=False))
