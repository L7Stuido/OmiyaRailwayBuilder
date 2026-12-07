# Connected Loft alpha.35 开发交接

## 在游戏里验证

1. 在 Axiom 铁路钢笔中用组合模板铺设主线。包含 P&W 腕臂的长跨在急弯处自动增设网架。预览按摆放后的挂点计算每跨的接触线偏移，上限为 0.75 格。模板中原有的路基、CEE 设备和 strut 横梁保持自己的重复周期。
2. 横杆可从单侧 P&W 柱伸出。混用涂蜡、氧化与普通横杆时，各段保留原材质。桥上启用整架精调后，横移和纵移每档 1/16 格，偏航每档 1/256 圈。超出横向 ±1 格、纵向 ±4 格的可调范围时，预览会报告脚座情况。
3. 在二维地图右键单线主线的中间轨道节点，选向左或向右，再在前方所选侧点击第一点。继续点击可延伸支线。道岔入口需要主线两段共切、同法线且无超高；首弯半径至少 100 米。已检查的草稿也能选中间节点，施工时先铺主线，再铺支线。
4. 二维地图「文件 → 读取施工历史／下一条」按从新到旧的顺序读取当前玩家在此世界、此维度的最近 128 条路径。记录保存在维度的 `data/axiom_connected_loft_routes.dat` 中，撤销的线路仍可作为草稿读取。「读取旧版钢笔线路」打开 `config/axiom-connected-loft/rail-alignment.nbt`；「读取此线路」打开 `map-routes` 下的命名 SNBT 文件。旧版未保存的钢笔控制点没有历史记录。

## 构建

使用 JDK 21、项目自带的 Gradle 8.14.3 Wrapper、Minecraft 1.21.1 和 NeoForge 21.1.248。源码包包含模组代码、Mixin、资源、单元测试、NeoForge GameTest 和构建脚本。映射后的 Axiom 和各游戏模组由开发者从自己的开发实例提供。

| 依赖 | 本轮开发与验证版本 |
| --- | --- |
| Axiom | 实机客户端 6.1.3。默认编译接口取自 Connector 映射的 5.4.2 |
| Connector / Forgified Fabric API | 2.0.0-beta.16 / 0.116.15+2.3.1 |
| Create / RailX / RailxOmiyaPlus | 6.0.10 / 0.2.0-build.14 / 1.0.16-astra0925.32 |
| CEE / Railways / Struts | 1.2.0-127 / 0.3.0-beta.2 / 1.3.0 |
| Pantographs & Wires / DragonLib | beta-0.2.3-C6 / beta-3.0.28 |
| Architectury / GeckoLib / Copycats+ | 13.0.11 / 4.9.2 / 3.0.11 |
| Xaero World Map / Kotlin for Forge | 1.45.0 / 5.11.0 |
| 道路资源测试 | k_roads-1.0-neoforge-1.21.1.jar |

在 PowerShell 中从解压后的项目根目录运行，按本机位置填写以下四个路径。映射输入是 Mojang 名称的 JAR。在已有 Connector 实例的 `mods/.connector` 或开发用编译依赖目录中选取对应的 Axiom 与 axiomclientapi。首次构建需要联网下载 Gradle 和 Maven 依赖。

```powershell
$env:JAVA_HOME = 'D:/JDK21'
$railMods = 'D:/Minecraft/RailDev/mods'
$axiomJar = 'D:/RailDev/api/Axiom-6.1.3-mojmap-compile.jar'
$clientApi = 'D:/RailDev/api/axiomclientapi-mojmap-compile.jar'
$railArgs = @("-PgameMods=$railMods", "-PaxiomApiJar=$axiomJar", "-PaxiomClientApiJar=$clientApi")
.\gradlew.bat build @railArgs
.\gradlew.bat runRailGameTest -PrailIntegration -PrailPWCEEOverlap @railArgs
.\gradlew.bat runRailGameTest -PrailIntegration -PrailWithoutPW @railArgs
```

单元测试报告位于 `build/reports/tests/test/index.html`。原生集成测试分别在 `build/rail-gametest-pw-cee` 和 `build/rail-gametest-without-pw` 创建独立服务端世界。测试代码中，`RailPWGameTests` 覆盖小半径组合模板与单侧混合涂蜡横杆，`RailProjectGameTests` 覆盖道岔连接、工程历史与撤销重做。

## 本版实测

- 在 Axiom 6.1.3 独立客户端中，用同一份 36 米周期双线门架建造 174.5 米长的 R100 弯道。alpha.34 生成 5 架并报告 8 处偏线，alpha.35 生成 9 架、24 段轨道、88 段原生连线，通过施工、线网核对和撤销重做。反向弯道在默认网架设置下也完成了施工。
- 在这份窄桥模板的 R100 精调样例中，仍有 6 组脚座无法在位移限界内完全落座。另一份 72 米直桥样例的 6 个脚座均落在桥面，错位支承平台的 2 组门架通过整体偏航落座。
- 在 96 米单线主线的二维地图缩小视图中，右键实际节点后连续点击两点，成功铺成 58.3 米支线。施工、撤销、重做后，节点的原生轨道连接数依次为 3、2、3。
- 实机读回旧 NBT 中的 5 个绝对坐标点，应用至 Axiom 钢笔后逐点一致。客户端和集成服务端重启后，主线与支线的施工记录均可读回。已验证从客户端未加载的历史线路节点开启分岔。
- 86 项单元测试、145 项含 P&W/CEE 接口重叠的原生测试、99 项无 P&W 的原生测试全部通过。源码解压后使用 Axiom 6.1.3 的映射接口重新构建并通过单元测试。
