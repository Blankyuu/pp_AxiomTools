# 从源码构建 1.0.15

使用完整的 **JDK 21**。在仓库根目录运行 `java -version` 和 `javac -version`，两者都应为 21。脚本使用 JDK 的源码启动模式，无需 Gradle、旧版附属或游戏存档。

## 1. 准备本地依赖

将下列六个 JAR 直接放入仓库根目录的 `libs/`。可复用合法取得的本地游戏库。文件名与 SHA-256 以 [dependencies.sha256](dependencies.sha256) 为准，构建脚本会逐个核对。校验失败时请先核对版本和来源。

| 依赖 | 来源或 Maven 坐标 |
| --- | --- |
| Axiom 6.2.1 for MC 1.21.1 | [官方下载安装页](https://axiom.moulberry.com/download)，使用官方原件 |
| Gson | `com.google.code.gson:gson:2.10.1` |
| fastutil | `it.unimi.dsi:fastutil:8.5.12` |
| JOML | `org.joml:joml:1.10.5` |
| Sponge Mixin | [Fabric Maven](https://maven.fabricmc.net/net/fabricmc/sponge-mixin/) · `net.fabricmc:sponge-mixin:0.15.2+mixin.0.8.7` |
| Guava | `com.google.guava:guava:32.1.2-jre` |

Gson、fastutil、JOML 和 Guava 可按坐标从 [Maven Central](https://central.sonatype.com/) 获取。构建脚本不联网。

## 2. 编译和打包

从项目根目录执行以下命令。先创建 `build` 目录，确保 `build/local` 尚不存在，再次构建可换用新目录名。

```text
java Build.java libs build/local
```

也可直接执行 `java Build.java`，脚本在 `build/` 内为每次编译创建独立目录。输出目录中仅 `[Axiom附属]pp_AxiomTools-1.0.15-MC1.21.1.jar` 是附属成品。中间文件只供本地编译使用，勿上传整个输出目录。

- `src/main/java/niuma/axiom/` 为附属代码，含 8 个 Mixin。`src/main/resources/` 为两份 Fabric 配置。
- `src/compileOnly/java/` 只提供编译所需的 Minecraft 与 Fabric 类型签名，包含空构造器和无实现的方法声明。它们不提供游戏功能，也不进入成品。
- 构建时从本地 Axiom 原件中读取内嵌的客户端 API 到输出目录。只将 `niuma/axiom/` 下的类和两份 JSON 装入附属 JAR。
- 1.0.15 参考构建共 215 个类、2 份资源。参考 SHA-256 为 `5bce679ec27328dff84f8124c285432d34660d305f0e933ce3715269c1f0c181`。不同 JDK 补丁版本可能影响字节结果。

## 3. 离线测试

用上一步的目录运行下列命令。Windows 使用分号，macOS 和 Linux 请将双引号内的分号改为冒号。

```text
javac -proc:none -encoding UTF-8 -cp "build/local/classes;libs/*;build/local/axiomclientapi.jar" -d build/local/tests tests/Smoke.java
java -cp "build/local/tests;build/local/classes;libs/*;build/local/axiomclientapi.jar" niuma.axiom.Smoke
```

通过时会输出 `OK: 5 gradient and 2 iteration checks`。测试覆盖线性插值、反向、范围两端、延伸端值、137 轮设置往返以及拒绝零轮。实际渲染、Mixin 注入、联机权限与撤销请按[游戏内测试清单](docs/游戏内测试.md)另行验证。

## 4. 核对公开下载文件

发布时可将附件命名为 `pp_AxiomTools-MC1.21.1.jar`。它与本地构建生成的带版本号文件内容相同，安装时二选一。可用 PowerShell 的 `Get-FileHash -LiteralPath 'pp_AxiomTools-MC1.21.1.jar' -Algorithm SHA256` 与本版本发布页的 SHA256.txt 对照。

分发本版本时请保留许可和版权通知，并与 JAR 并列提供对应源码。若改动代码，应重新编译、更新版本与校验值，并提供实际生成该 JAR 的源码和构建脚本。
