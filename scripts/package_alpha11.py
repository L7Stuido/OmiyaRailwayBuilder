"""Package verified workspace artifacts; never modify a game installation."""
from pathlib import Path
import hashlib, json, re, shutil, zipfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.11'
name = f'axiom-connected-loft-{VERSION}-含图文教程'
release = ROOT / 'build/releases' / name
jar = ROOT / 'build/libs' / f'axiom-connected-loft-1.21.1-{VERSION}.jar'
logs = {key:(ROOT/'build'/filename).read_text(encoding='utf-8') for key,filename in {
    'build':'alpha11-build.log', 'native':'alpha11-native.log',
    'without_pw':'alpha11-without-pw.log'}.items()}
assert all('BUILD SUCCESSFUL' in value for value in logs.values())
assert 'All 55 required tests passed' in logs['native']
assert 'All 35 required tests passed' in logs['without_pw']
reports = [ET.parse(path).getroot() for path in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports) == 58
assert all(int(r.get('failures',0))+int(r.get('errors',0))+int(r.get('skipped',0)) == 0 for r in reports)
digest = hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    manifest = z.read('META-INF/MANIFEST.MF').decode()
    assert f'Implementation-Version: {VERSION}' in manifest
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert 'cn/axiomroads/loft/core/RailAlignment.class' in z.namelist()
    assert not any('GameTests' in n or '/harness/' in n for n in z.namelist())
md = (ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs = re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
assert all((ROOT/'docs'/ref).is_file() for ref in refs)
html = (ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert html.count('<figure>') == len(refs) and html.count('<h2 ') == 13
assert html.count('data:image/png;base64,') == len(refs)
validation = {
 'version':VERSION, 'date':'2026-10-18', 'jar':str(jar.relative_to(ROOT)), 'sha256':digest,
 'validation':{'junit_and_mixin':58,'native_with_pw_and_copycats':55,'native_without_pw_and_copycats':35,
   'logs':{'build':'验证日志/alpha11-build.log','native':'验证日志/alpha11-native.log','without_pw':'验证日志/alpha11-without-pw.log'},
   'alignment_geometry':'5 radii 100/150/300/1000/3000, both turns, all 256 straight headings and 512 arc-end snapping cases, PI trims, clothoid continuity, parabolic vertical profile, inward cant and concentric offsets.',
   'alignment_native':'Native track graphs, four CEE/PW tracks and span shortening, NBT/packet, endpoint extension and termination preserving old graph/undo/redo, stale/infeasible anchors, 4000m four-track planning, tunnel excavation/undo, three copycat materials/undo.',
   'mast_repair':'13 headings, three beam heights, both raw mast foot cells occupied by ballast, exactly two shared columns, native beam support checks.',
   'guide':'13 sections; all image references verified and embedded in HTML; three new schematic diagrams visually inspected.'},
 'implementation':{
   'stage1':'Analytic straights/circles, PI radii and segment editor, R100..3000, 256 heading steps, uniform grade, save/reopen.',
   'stage2':'Horizontal-station grade profile and parabolic vertical curves, concentric multi-track construction and existing electrification/span shortening.',
   'stage3':'Clothoids, inward automatic smooth cant, constrained existing single-track RailX endpoints and native graph history.',
   'pw_masts':'Move a ballast-clashing foot outward one cardinal cell; select an outward reachable far native joint; reuse whole-column and attachment mapping at every height.'},
 'limits':[
   'Existing endpoints require a single-track template and a RailX FlexiTrack endpoint with exactly one curve. Sequential mode auto-matches the start pose; PI start must be aligned. End constraints validate current route, not a route solver.',
   'One saved route slot uses absolute coordinates and dimension; current templates remain separate. Different worlds sharing a dimension are not distinguished.',
   'Native curve fitting uses sampled 0.025m position / 0.35deg normal tolerance. Local-coordinate validation avoids derivative cancellation; upstream Create far-coordinate rendering is not patched.',
   'Foot repair detects occupied foot cells, not a full railway structure gauge. Fixed full-template periods do not automatically shorten; separate pole mode does.',
   'Exact user template NBT and full-client rendering, real train travel and pantograph collection were not validated.'],
 'deployment':'Workspace JAR/ZIP only. No installed game files or user saves were modified.'}
analysis = ROOT/'analysis/rail-electrification/alpha11-validation.json'
analysis.write_text(json.dumps(validation,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
release.mkdir(parents=True,exist_ok=True)
shutil.copy2(jar,release/jar.name)
shutil.copy2(analysis,release/analysis.name)
for source,target in [('铁路与接触网图文教程.html','图文教程.html'),('铁路与接触网图文教程.md','铁路与接触网图文教程.md'),('固定半径与固定坡度线路方案.md','固定半径与固定坡度线路方案.md')]:
    shutil.copy2(ROOT/'docs'/source,release/target)
shutil.copytree(ROOT/'docs/rail-guide-assets',release/'rail-guide-assets',dirs_exist_ok=True)
(release/'验证日志').mkdir(exist_ok=True)
for filename in ['alpha11-build.log','alpha11-native.log','alpha11-without-pw.log']:
    shutil.copy2(ROOT/'build'/filename,release/'验证日志'/filename)
(release/'安装与更新说明.txt').write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge

关闭游戏，用本包 JAR 替换旧版附属模组，不要同时保留多个版本。
多人游戏客户端和服务端都须更新到 alpha.11，本版网络协议已更新。
依赖版本见图文教程；Axiom／Connector 仅客户端需要。
本包未自动安装到游戏目录，没有修改游戏存档。

新入口：钢笔工具 → 形状「铁路」 → 线路编辑「交点＋半径」或「逐段延伸」。
半径 100～3000m，直线 256 档；输入超高角度大小，自动朝弯内侧倾斜。
分段坡度、竖曲线、回旋线和保存重开见教程第 12 节。
既有末端仅支持单线约束；终点检查不自动求解线路。
P&W 轨基占柱脚时整柱外移一格；横杆与对侧柱按原生接头对齐。
已生成旧结构需重新施工才应用几何修复。

图文教程.html 可直接打开，图片已内嵌；Markdown 版使用随包图片目录。
58 项单元／兼容检查、55 项完整原生测试、35 项无 P&W／Copycats+ 测试通过。
测试不代表完整客户端外观和真实列车／受电弓已验收，仍需实际试车。
JAR SHA-256：{digest}
''',encoding='utf-8')
(release/'修复说明.md').write_text('''# alpha.11 更新说明

## 三阶段铁路定线

新增独立于旧贝塞尔的定线模型与编辑器：解析直线／定半径圆弧、PI 交点半径、逐段延伸、256 档方向和 R100～3000 滑块。切线不足时反馈需要的长度，保持指定半径；圆弧终向对齐可微调转角。

高程采用水平里程、分段坡度与抛物线竖曲线。回旋线连接直线与圆曲线，超高根据曲率自动朝内并渐变。复线／四线为同心偏置，各股长度与坡度分别校验；CEE／P&W 架网、拉线、自动缩跨、隧道与填隙共用同一线形。

保存一个线路槽，恢复绝对坐标钢笔点、维度及施工参数，模板单独保存。既有单线 RailX 曲线末端可作为起终约束；逐段延伸自动贴合起点，终点检查当前线路参数，原图及撤销重做保留。并非任意两端线路求解器。

## P&W 立杆与横杆

针对柱脚靠近／进入轨基、立杆停在横杆旁的截图：柱脚目标被生成轨基占据时整柱向外移动一格。对侧立杆使用横杆可到达的外侧原生接头；多层横杆、腕臂和端子共用同一迁移映射，避免再次生成旧柱。接头仍接受原生支撑检查，不能维持连接时反馈冲突。该规则不代替完整建筑限界检测。

## 验证与限制

58 项单元／兼容检查、55 项完整原生测试、35 项无 P&W／Copycats+ 原生测试通过。门架修复覆盖 13 个方向和三个横梁高度；定线覆盖半径、坡度、缓和、超高、复线、电网、旧轨保护、隧道、填隙与历史操作。

拟合按采样位置 0.025m／法线 0.35° 细分；法线检查改用局部坐标，避免大世界绝对坐标的浮点抵消，未修改 Create 自身的远坐标渲染。

详细操作、保存边界和接线限制见图文教程第 12 节与定线实施说明，日志和计数见 alpha11-validation.json。无用户完整模板 NBT；完整客户端渲染、真实列车和受电弓运行仍待实机验证。仅输出工作区发布包，未修改游戏目录或用户存档。
''',encoding='utf-8')
archive = release.parent/(release.name+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for path in sorted(release.rglob('*')):
        if path.is_file():z.write(path,path.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None
    assert hashlib.sha256(z.read(name+'/'+jar.name)).hexdigest() == digest
print(json.dumps({'jar':str(jar),'zip':str(archive),'zip_bytes':archive.stat().st_size,'sha256':digest,'guide_images':len(refs),'tests':[58,55,35]},ensure_ascii=False))
