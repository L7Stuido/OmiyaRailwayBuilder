"""Package the P&W/paver preview hotfix without touching a game installation."""
from pathlib import Path
import hashlib, json, re, shutil, zipfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
VERSION = '0.3.0-alpha.13'
NAME = f'axiom-connected-loft-{VERSION}-含图文教程'
release = ROOT/'build/releases'/NAME
jar = ROOT/'build/libs'/f'axiom-connected-loft-1.21.1-{VERSION}.jar'
log_names = ['alpha13-build.log','alpha13-native.log','alpha13-without-pw.log','alpha13-reproduction.log']
logs = {n:(ROOT/'build'/n).read_text(encoding='utf-8') for n in log_names}
assert all('BUILD SUCCESSFUL' in logs[n] for n in log_names[:3])
assert 'All 59 required tests passed' in logs['alpha13-native.log']
assert 'ACL combined ordinary-foot PW/paver preview regression: 16 cases' in logs['alpha13-native.log']
assert 'All 35 required tests passed' in logs['alpha13-without-pw.log']
assert 'combinedportalfootingsmovebeforeslopepaving failed' in logs['alpha13-reproduction.log']
assert 'java.util.Map.get(Object)' in logs['alpha13-reproduction.log']
reports = [ET.parse(p).getroot() for p in (ROOT/'build/test-results/test').glob('TEST-*.xml')]
assert sum(int(r.get('tests',0)) for r in reports) == 58
assert all(int(r.get('failures',0))+int(r.get('errors',0))+int(r.get('skipped',0)) == 0 for r in reports)
digest = hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as z:
    assert f'Implementation-Version: {VERSION}' in z.read('META-INF/MANIFEST.MF').decode()
    assert VERSION in z.read('META-INF/neoforge.mods.toml').decode()
    assert b'rail-alpha-13' in z.read('cn/axiomroads/loft/rail/RailPackets.class')
    assert not any('GameTests' in n or 'BuildTests' in n or '/harness/' in n for n in z.namelist())
md = (ROOT/'docs/铁路与接触网图文教程.md').read_text(encoding='utf-8')
refs = re.findall(r'!\[[^\]]*\]\(([^)]+)\)',md)
assert len(refs)==20 and all((ROOT/'docs'/r).is_file() for r in refs)
html = (ROOT/'docs/铁路与接触网图文教程.html').read_text(encoding='utf-8')
assert html.count('<figure>')==len(refs) and html.count('<h2 ')==13
assert html.count('data:image/png;base64,')==len(refs)
assert VERSION in html and 'alpha13-validation.json' in html
validation = {
    'version':VERSION,'date':'2026-10-18','sha256':digest,
    'jar':str(jar.relative_to(ROOT)),
    'protocol':'rail-alpha-13; update both client and server',
    'cause':'alpha.12 RailPaver.plan:45 dereferences deleted ordinary mast-foot cells retained in baseSourceY after P&W column relocation.',
    'fix':'Collect paving support heights from retained non-air plan.blocks entries that also have base provenance; ignore removed old cells.',
    'client_boundary':'Unexpected RuntimeException during preview is logged and returned as feedback; incomplete preview/request discarded, gizmos/settings retained.',
    'validation':{
        'junit_and_mixin':58,'native_with_pw_and_copycats':59,'native_without_pw_and_copycats':35,
        'reproduction':'New native test fails on old implementation with the same Map.get/isAir null dereference; intentionally failing reproduction log included.',
        'combined_regression':'16 full planning cases: 0/31/45/59 degrees, 0/35 per mille grade, repair off/on; all with 6 degree cant, ordinary iron feet, native P&W portal/insulators/wires, two tracks and three paving materials.',
        'checks':'Valid placement, nonempty paving/wires, retained native beam support and protection of functional nodes. All existing native updates, track geometry, 4000m construction and undo/redo regressions retained.',
        'guide':'13 sections and 20 embedded images checked; version and troubleshooting text updated.',
        'logs':['验证日志/'+n for n in log_names]
    },
    'limits':[
        'Full client modpack and original clipboard NBT were not available in the test harness; in-game visuals and unexpected-error feedback still require client confirmation.',
        'No automatic bridge/tunnel/terrain feature is implemented; design documents included for reference.'
    ],
    'deployment':'Workspace artifacts only; game installation and user saves not modified.'
}
analysis = ROOT/'analysis/rail-electrification/alpha13-validation.json'
analysis.write_text(json.dumps(validation,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
release.mkdir(parents=True,exist_ok=True)
sources = [
    (jar,jar.name), (analysis,analysis.name),
    (ROOT/'analysis/rail-electrification/alpha13-preview-crash.md','预览崩溃分析.md'),
    (ROOT/'docs/铁路与接触网图文教程.html','图文教程.html'),
    (ROOT/'docs/铁路与接触网图文教程.md','铁路与接触网图文教程.md'),
    (ROOT/'docs/固定半径与固定坡度线路方案.md','固定半径与固定坡度线路方案.md'),
    (ROOT/'docs/地形自适应多模板施工方案.md','地形自适应多模板施工方案.md')
]
sources += [(ROOT/'docs'/r,r) for r in sorted(set(refs))]
sources += [(ROOT/'build'/n,'验证日志/'+n) for n in log_names]
packaged = []
for source,relative in sources:
    target=release/relative;target.parent.mkdir(parents=True,exist_ok=True)
    shutil.copy2(source,target);packaged.append(target)
notes = release/'安装与更新说明.txt'
notes.write_text(f'''Axiom Connected Loft {VERSION} · Minecraft 1.21.1 · NeoForge

关闭游戏，将本包 JAR 替换旧版附属模组，不要同时保留多个版本。
多人游戏客户端和服务端均须更新到 alpha.13，协议为 rail-alpha-13。
本包没有自动安装，没有修改游戏存档。

修复：含 P&W 门架的混合模板启用坡道填隙时，旧柱脚外移后预览空指针崩溃。
填隙只读取计划中实际保留的轨基方块，继续补齐轨下空层。
预览的意外运行时异常改为反馈并记录完整日志，保留钢笔控制点和设置。

58 项单元／兼容检查、59 项完整原生测试、35 项无 P&W／Copycats+ 测试通过。
新增 16 组网架／填隙组合预览回归，修复前已复现同样异常。
验证日志中的 alpha13-reproduction.log 是特意保留的修复前失败记录。
完整客户端实景及异常反馈外观仍需游戏内确认。
本版修复不需要重建已正常完成的线路；之前的结构几何修复仍需重建相关旧区段。

图文教程.html 图片已内嵌，可直接打开；Markdown 使用同包图片目录。
地形自适应桥梁／隧道／路基组合与挖填护坡仍为规划，未实现。
JAR SHA-256：{digest}
''',encoding='utf-8')
packaged.append(notes)
archive=release.parent/(NAME+'.zip')
with zipfile.ZipFile(archive,'w',zipfile.ZIP_DEFLATED,compresslevel=6) as z:
    for path in packaged:z.write(path,path.relative_to(release.parent))
with zipfile.ZipFile(archive) as z:
    assert z.testzip() is None
    assert len(z.namelist())==len(packaged)==len(set(z.namelist()))
    assert hashlib.sha256(z.read(NAME+'/'+jar.name)).hexdigest()==digest
print(json.dumps({'version':VERSION,'jar':str(jar),'zip':str(archive),'zip_bytes':archive.stat().st_size,'sha256':digest,'tests':[58,59,35]},ensure_ascii=False))
