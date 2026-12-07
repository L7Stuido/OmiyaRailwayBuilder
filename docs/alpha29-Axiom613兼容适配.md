# alpha.29：Axiom 6.1.3 兼容适配

适用：Minecraft 1.21.1、Java 21、NeoForge。此次提供一个兼容 Axiom **5.4.2 与 6.1.3** 的附属 JAR，保留现有铁路功能。不将 6.1.5 或其他未经检查的 Axiom 版本列入支持范围。

## 安装

1. 退出游戏，使用 `axiom-connected-loft-1.21.1-0.3.0-alpha.29.jar` 替换旧版附属。多人游戏客户端与服务端均更新附属到 alpha.29（协议 `rail-alpha-29`）。
2. 客户端使用 Axiom 6.1.3 的 **MC 1.21.1** JAR，替换旧 Axiom，不要同时放两个 Axiom 版本。也可以继续使用 5.4.2。
3. 提供的 Axiom 6.1.3 是 Fabric 发行包；在 NeoForge 环境仍需要 Sinytra Connector 与 Forgified Fabric API。本次使用 NeoForge 21.1.248 开发与验证，保留原整合包其他铁路依赖。
4. 启动后原模板预设、二维线路文件和设置继续使用原格式，不需要批量转换。已铺设的世界结构不会被自动重建。

本包没有自动安装到游戏目录，未修改玩家存档或个人模板。Axiom 原始 JAR、映射副本和测试模组均不打包分发。

## 接口处理

| 部分 | 适配方式 |
|---|---|
| 剪贴板放样遮罩 | 5.4.2 重置上下文后传入 XYZ；6.1.3 先调用 `setPosition` 再检测遮罩。运行时只解析一次对应接口。 |
| 红色冲突框、线路边界线和预览 | 改用两版共有的 `AxiomDrawBuffer` 接口。每次网格上传一次，正常深度／透视绘制共用缓冲，结束后释放；异常也释放并恢复颜色。线段顶点直接使用 Minecraft 接口，避免两版 `Shapes.line` 参数类型不同导致运行时找不到方法。 |
| 钢笔与回车施工 | 重新验证 PathTool 注入点、局部变量与撤销操作接口。 |
| 二维地图 | 重新验证顶部按钮、地图输入和三维世界渲染暂停的 Mixin 注入。 |
| 版本识别 | 依赖声明只接受 5.4.2、6.1.3，并以 NeoForge 所用 Maven 版本解析器测试。 |

保留此前的 15° 自动内倾超高修复、P&W/CEE 接口重叠识别、轨道与接触网施工、地形适配、二维地图、Xaero 缓存、模板预设和撤销重做。

## 验证及边界

两版 Axiom 分别进行编译、86 项单元／接口兼容测试和真实目标字节码 Mixin 转换检查；对附属全部直接 Axiom 方法与字段引用进行解析核对；最终使用同一份按 5.4.2 编译的发行代码完成 6.1.3 检查，不重新编译来掩盖方法签名差异。新增测试执行发行代码的遮罩适配器及预览资源管理，覆盖坐标变化、缓存重置、双绘制通道和上传／绘制异常。

原生服务端回归：带 P&W/CEE 接口重叠测试环境的 127 项，以及不安装 P&W/Copycats+ 的 94 项。此类测试验证铁路施工，不代表 Axiom 客户端渲染或 Connector 运行验证。最终结果及日志见随包 `alpha29-validation.json`。

**6.1.3 的编译输入是 TinyRemapper 生成的 Mojang 名称副本，不是实际 Connector 转换产物。** 按用户要求没有进行 computer use 或独立客户端窗口测试；尚未完成完整整合包中 Axiom 6.1.3 经 Connector 启动后的界面、显卡渲染与实际交互验收。因此这是完成自动化验证、可供游戏内验收的 alpha 版本。

建议游戏内验收：打开钢笔和二维地图，创建带遮罩的模板预览；检查远处边界线与红色冲突框；将二维路径应用回钢笔，再勘测、施工、撤销、重做。新旧版本不要混装。

## 构建复现

使用 Java 21。默认编译输入仍为开发环境现有的 5.4.2 Connector 映射产物。需要 6.1.3 编译输入时：

```text
python scripts/remap_axiom_compile.py <原始Axiom-6.1.3-for-MC1.21.1.jar> --output analysis/axiom-6.1.3
gradlew test -PaxiomApiJar=analysis/axiom-6.1.3/Axiom-6.1.3-mojmap-compile.jar -PaxiomClientApiJar=analysis/axiom-6.1.3/axiomclientapi-mojmap-compile.jar
gradlew build
```

映射脚本使用已有 Gradle 缓存中的 TinyRemapper 0.14.0、mapping-io 0.8.0、ASM 9.8，以及项目 1.21.1 的 Loom 命名映射；缓存不齐时明确停止。脚本记录输入 SHA-512 和映射来源，仅读写分析目录，不修改原始模组。两次构建应顺序执行。
