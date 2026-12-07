> 状态更新：0.3.0-alpha.5 已完成腕臂、I/U/V 独立绝缘子、原生连线和施工历史接入。以下保留早期调研；实际范围见 [图文教程](../docs/铁路与接触网图文教程.md)。

# P&W 接触网、腕臂与绝缘子：后续适配范围

依据用户截图和本机 `pantographsandwires-neoforge-1.21.1-beta-0.2.3-C6.jar` 的实现核对。alpha.3 已完成 Create／RailX、CEE 接线端子与门架部分；按已确定的阶段安排，本文件列明下一阶段的 P&W 接入要求，不表示当前版本已经支持 P&W 施工。

## 需要识别的节点

| 方块 | 原生角色／连接数据 | 自动连接方式 |
|---|---|---|
| `pantographsandwires:insulator_brown`、`insulator_green` | 独立 I 型绝缘子，`BasicConnectorDataProvider`，有实际方块实体和挂点 | 对应副本之间使用 P&W 普通电线；保留朝向、上下安装状态及分段偏移 |
| `u_insulator_brown`、`u_insulator_green` | 悬挂 U 型绝缘子，基础连接数据 | 对应挂点之间使用 P&W 普通电线，保留上方支撑 |
| `v_insulator_brown`、`v_insulator_green` | 悬挂 V 型绝缘子，基础连接数据 | 同上，读取 V 型自己的挂点，不套用 U 型坐标 |
| `cantilever_*` | 可配置腕臂，`CantileverConnectorDataProvider`，提供接触线与承力索的挂点 | 对应腕臂／子腕臂之间使用 P&W 接触网线型 |

上述六种独立绝缘子都属于用户要求的自动连接范围。截图中的棕色 I 型即 `pantographsandwires:insulator_brown`。

普通绝缘子不能仅因名称含 insulator 就接成完整接触网：当前 `CatenaryWireType.buildWire` 要求两端均提供 `CantileverConnectorDataProvider`，类型不符时返回空线束。`PowerWireType` 使用基础挂点数据，适合这六种独立绝缘子。

还存在“把绝缘子装饰挂在线上”的另一种用法，由 `InsulatorWireDecoration` 保存在线边上，不是独立方块节点。第一步识别剪贴板中的六种方块；线中装饰的复制需要额外读取原有线图及附件，不能从方块剪贴板恢复。

## 支撑与角度

腕臂必须在原模组认可的支撑上存活。放置顺序为杆件／支撑、腕臂／绝缘子、参数恢复、节点、最后电线；连接前再次执行原生存活检查。不能通过强制写方块制造悬空腕臂。

`AbstractSupportedRotatableWireConnectorBlock.canSurvive` 同时检查支撑位置、可连接支撑和相对旋转是否相同。某些旋转档会改变支撑块的实际位置，不能只旋转外观。I 型绝缘子的 `half` 决定上／下支撑，U／V 型要求上方有效支撑。

用户界面中看到的 0／22.5／45 档应映射为原模组状态，并读取实际挂点。**本机安装包有一个必须注意的差异**：`AbstractRotatableBlock` 的 `rotation` 为 0～3，实际角度计算是 `degrees(atan((rotation−1)/2))`，即约 −26.565°、0°、26.565°、45°，再叠加 facing 朝向；已直接核对该安装包字节码。因此后续实现不能硬编码“中间档一定为 22.5°”，应调用当前模组的旋转及挂点接口，并在客户端核对显示效果。

这与轨道的 1.40625° 量化是两套规则。轨道仍沿连续曲线拟合，网架选择有效的杆件／腕臂朝向后，使用实际挂点检查接触线是否覆盖对应轨道；不要求两者角度值相等。

## 腕臂参数白名单

复制并验证 `Width`、`Height`、`YOffset`、`InsulatorType`、`CatenaryHeight`、`PostConnectionOffset`、`MastConnectionType` 以及 `SubCantileverSettings` 中的索引、绝缘子位置、定位臂类型和支撑显示参数。以当前版本的实际 NBT 字段为准；宽、高、接触线高度存在联动约束，不能只逐项裁剪到单独范围。

读取模板后，旧世界节点 ID、位置和网络连接必须清除。恢复参数后重新取得挂点坐标，不能用方块中心代替挂点。多子腕臂须有稳定的“轨道—子腕臂—连接点”对应关系。

## 与当前两模板模式的衔接

延续用户确定的“一次施工”：轨基模板保存 1～4 条轨道，网架模板保存支撑、腕臂、绝缘子。对齐应使用接触线的真实挂点，而非腕臂方块位置；杆距与高度滑块继续作用于整个网架。每条股道的接触网、每组绝缘子的普通电线分别连接。

CEE 与 P&W 使用不同世界网络。不要直接把 CEE 的节点 ID 当作 P&W 节点；需要互联供电时另按兼容模组的设备接口处理。本次用户指定的 CEE 接线端子是 `electroenergetics:connector`，它在 alpha.3 已使用 CEE 铜线连接，不属于 P&W 适配对象。

后续施工事务应记录所有新方块、P&W 节点和线边。撤销先检查外部连接与参数改动，移除线边、节点，再恢复方块。异常回滚不得遗留孤立线边；复制后的网络须保存重载，且不能引用模板原位置。

## 接入时的验收

1. 六种绝缘子分别完成支撑、旋转、普通电线、保存重载和撤销重做，核对 U／V／I 型挂点差异。
2. 三类界面角度组合使用实际状态与接口验证；支撑缺失或朝向不匹配时完整拒绝施工。
3. 不同宽高、接触线高度、定位臂和多子腕臂设置恢复正确；四线弯道不跨线连接。
4. 网架高度变化后重新计算挂点与受流高度，不能只移动可见模型。
5. 实际客户端验收完整网架外观、预览与成品一致性，试车检查受电弓受流，再接入电源进行电气验证。

证据位于 `analysis/rail-electrification/decompiled/paw`，包括 `AbstractPlaceableInsulatorBlock`、`InsulatorBlock`、`UInsulatorBlock`、`VInsulatorBlock`、`AbstractSupportedRotatableWireConnectorBlock`、`AbstractRotatableBlock`、`CantileverBlockEntity`、`CatenaryWireType` 和 `PowerWireType`。
