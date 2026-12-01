# Auto Complete Log

一个 JetBrains IDE 插件，用于自动补全日志占位符。

## 功能介绍

### 功能一：日志占位符同步

当用户编辑类似 `log.info("method=> var1={}", var1);` 这样的日志代码时：
- **删除字符串中的 `var1` 占位符时，自动删除后面的参数 `var1`**（删除时即时触发，无需按快捷键；支持退格、Delete、选中删除、剪切等）
- 按 `CTRL+;` 快捷键可双向同步：以当前参数列表为准重建字符串占位符（添加参数 `var2` 时追加 `var2={}`）

**快捷键：`CTRL+;`**

### 功能二：日志变量自动补全

在日志字符串中输入变量名前缀时，自动补全上下文可用的变量：
- 支持的日志方法：`debug`, `info`, `warn`, `error`, `trace`, `fatal`
- 补全范围：局部变量、方法参数、类成员变量、静态变量、继承的成员等
- 选中变量后自动添加到参数列表

**示例**：
```java
public void process(String userId, Order order) {
    String status = "pending";
    // 输入 log.info("user={}") 
    // 在 ={} 前输入变量名前缀时，会弹出补全提示
    // 选择 userId 后自动变为：log.info("userId={}", userId)
}
```

## 项目结构

```
intellij-auto-complete-log/
├── build.gradle.kts          # Gradle 构建配置
├── settings.gradle.kts       # Gradle 设置
├── gradle/                   # Gradle Wrapper
│   └── wrapper/
│       ├── gradle-wrapper.jar
│       └── gradle-wrapper.properties
├── gradlew                   # Gradle Wrapper 脚本 (Unix)
├── gradlew.bat               # Gradle Wrapper 脚本 (Windows)
├── src/
│   └── main/
│       ├── java/
│       │   └── io/github/pdkst/autocompletelog/
│       │       ├── AutoCompleteAction.java       # 核心动作类，实现日志占位符同步
│       │       ├── completion/
│       │       │   ├── LogVariableCompletionContributor.java  # 补全贡献者入口
│       │       │   ├── LogVariableCompletionProvider.java     # 补全提供者
│       │       │   └── LogParameterInsertHandler.java        # 参数插入处理器
│       │       ├── util/
│       │       │   └── VariableCollector.java    # 变量收集工具类
│       │       └── Sample.java                   # 示例代码
│       └── resources/
│           ├── META-INF/
│           │   └── plugin.xml   # 插件配置文件
│           └── logback.xml      # 日志配置
└── README.md
```

## 技术栈

- **Java 25 工具链**（-release 21，兼容旧版 IDE）
- **IntelliJ Platform SDK** (target: 2026.3 / build 263)
- **Gradle 9.9.1** + `org.jetbrains.intellij.platform` 2.20.1

## 依赖

- `org.apache.commons:commons-lang3:3.18.0`
- `org.projectlombok:lombok:1.18.48` (compile only)

## 兼容性

- **since-build**: 221
- **until-build**: 263.*
- 支持 IDE: IntelliJ IDEA (IC / 2025.3+ 统一产物)

## 使用方法

1. 在日志方法调用处（如 `log.info()`, `log.debug()`, `log.warn()`, `log.error()` 等）
2. 添加变量参数
3. 按下快捷键 `CTRL+;`
4. 插件会自动在日志字符串中补全对应的 `{}` 占位符

## 版本历史

### v1.5.2
- 修复删除占位符自动同步删参数不生效的问题（监听器注册方式修正）

### v1.5.1
- 删除日志字符串占位符时自动同步删除对应参数（无需按快捷键）

### v1.5.0
- 升级目标平台到 IntelliJ IDEA 2026.3 (263)
- 迁移到 IntelliJ Platform Gradle Plugin 2.x（Gradle 9 / Java 25）
- 替换过时 API：`WriteCommandAction` Builder、`CompletionConfidence` 4 参重载

### v1.4.0
- 兼容 IntelliJ 2026.1 (261)

### v1.3.0
- 版本升级

### v1.1.2
- 兼容 IntelliJ 2024.1 版本

### v1.1.1-SNAPSHOT
- 兼容 IntelliJ 2023.3 版本

### v1.1.0-SNAPSHOT
- 修复部分情况下无法自动补全的问题

## 作者

pdk studio (pdkstudio@163.com)

## 许可证

详见 [GitHub](https://github.com/pdkst)
