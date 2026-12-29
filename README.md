# pp_AxiomTools

Minecraft Java 版 1.21.1 的非官方 Axiom 客户端附属模组。用笔刷平滑雪层、沿路径绘制方块状态渐变、批量替换材料，或一次调整多个图章和控制点。

**1.0.13** · 模组 ID `niuma_axiom_tools` · [使用指南](docs/使用指南.md) · [构建与测试](BUILDING.md) · [游戏内测试清单](docs/游戏内测试.md)

## 玩家下载

**[直接下载 1.0.13 的 JAR · Minecraft 1.21.1](https://github.com/Blankyuu/pp_AxiomTools/releases/download/v1.0.13/pp_AxiomTools-MC1.21.1.jar)**　·　[查看全部版本](https://github.com/Blankyuu/pp_AxiomTools/releases)

点击上面的下载链接，保存 `pp_AxiomTools-MC1.21.1.jar`，无需解压或编译。如果进入版本页面，请在 **Assets** 下点以 `.jar` 结尾的文件。名称中有 `source` 的压缩包供开发者使用。

## 可以做什么

| 建造任务 | 选用工具 | 操作要点 |
| --- | --- | --- |
| 平整高低不一的雪面 | 状态平滑 | 添加雪并勾选 `layers`。打开「表面」可跳过上面有方块的雪层。 |
| 画一条由薄到厚的积雪带 | 状态渐变 | 第一次右键定起点，移到终点后按住右键拖绘。需要限制范围时勾选「夹紧到边缘」。 |
| 给一排楼梯换木材 | 批量替换 | 选择「整类方块」，开启「保留状态」，保留双方兼容的朝向、上下半部和形状。 |
| 整组移动路灯或旋转图章 | 控制点多选 | 在原工具里生成控制点，再框选并调整。确认放置前检查遮挡和视野外的选中点。 |

## 安装

1. 准备 Java 21、Minecraft 1.21.1、Fabric Loader 0.14.21 或更高版本，以及匹配游戏版本的 Fabric API。
2. 从 [Axiom 官网](https://axiom.moulberry.com/download) 单独获取 **Axiom 6.2.1** 的 Minecraft 1.21.1 版本。附属使用了该版本的内部接口，不建议混用其他版本。
3. 退出游戏，备份世界与预设。将下载的 `pp_AxiomTools-MC1.21.1.jar` 和所需模组放入客户端实例的 `mods` 目录。同一模组仅保留一版。无需在服务端安装本附属。
4. 在备份世界打开 Axiom 编辑器。联机时仍须满足 Axiom 的使用条件，并由服务端授予编辑权限。

## 试画一笔

在同一高度相邻放置 1 层和 7 层雪，附近不要有其他雪层。用状态平滑工具添加雪并勾选 `layers`，使用 Box 均值、半径 1、包含中心、混合 100%、抖动 0，开启平滑边缘，让笔刷覆盖两格。按住右键，预期两格都预览为 4 层。松开提交，提交前可按 `Esc` 取消。

「增加方块」和「减少方块」会改变方块数量。首次试画请保持两项关闭。停用模组不会撤销已提交的世界编辑。

## 作者与致谢

**paipai_paipai（派派 / paddy）** · [GitHub](https://github.com/Blankyuu) · [哔哩哔哩](https://space.bilibili.com/1378769696)

特别感谢 [方熊](https://github.com/BearFangle) 提供本模组的创意。

## 许可与依赖

原创代码采用 [GNU GPL v3.0 only](LICENSE)。可以自己使用或私下修改。向他人分发受 GPL 约束的修改版时，须沿用该许可。分发 JAR 时须按许可提供完整对应源码。

本项目独立开发，与 Axiom 官方无隶属关系。仓库不包含 Axiom 本体、Minecraft 客户端或第三方依赖 JAR。Axiom 的使用受 [官方许可协议](https://axiom.moulberry.com/eula) 约束。作者署名、依赖和当前许可状态见 [NOTICE](NOTICE.md)。
