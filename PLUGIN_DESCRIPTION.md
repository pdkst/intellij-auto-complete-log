# Auto Complete Log

Keep your logging statements clean and in sync: the `{}` placeholders in the message always match the arguments that follow — and you can complete variables right where you write the log message.

## Features

- **Delete a placeholder, delete its argument.** Remove `var1={}` from the message and the trailing `var1` argument is removed with it — instantly, no shortcut needed. Works with Backspace, Delete, selection delete and Cut.
- **Add an argument, add its placeholder.** Press `Ctrl+;` on a log call to rebuild the message from the current argument list: adding `var2` appends `var2={}`, and removing an argument drops its placeholder.
- **Complete variables inside the string.** Type a variable prefix in the log message and get suggestions from the current scope — locals, parameters, fields, static and inherited members. Choosing one appends the variable to the argument list and writes `={}` for you.
- **All common log levels.** Works with `debug`, `info`, `warn`, `error`, `trace` and `fatal`.

## Example

```java
log.info("method=> var1={}", var1);

// Add argument var2, then press Ctrl+;
log.info("method=> var1={}, var2={}", var1, var2);

// Delete "var1={}" from the string — var1 is removed automatically
log.info("method=> var2={}", var2);
```

**Shortcut:** `Ctrl+;` — sync placeholders with the argument list.

Compatible with IntelliJ IDEA 2022.1 (221) – 2026.3 (263.*).

---

# Auto Complete Log（中文说明）

让日志语句始终整洁：字符串中的 `{}` 占位符与后面的参数保持一致，并且可以直接在日志字符串中补全变量。

## 功能特性

- **删除占位符即删除参数。** 删除字符串中的 `var1={}` 时，后面的 `var1` 参数同步删除，实时生效、无需快捷键；支持退格、Delete、选中删除与剪切。
- **添加参数即添加占位符。** 在日志调用处按 `Ctrl+;`，以当前参数列表重建字符串：新增 `var2` 会追加 `var2={}`，删除参数则移除对应占位符。
- **字符串内变量补全。** 在日志字符串中输入变量名前缀，即可从当前作用域（局部变量、方法参数、成员变量、静态变量及继承成员）获得补全建议；选中后自动把变量加入参数列表并写入 `={}`。
- **覆盖常用日志级别。** 支持 `debug`、`info`、`warn`、`error`、`trace`、`fatal`。

## 示例

```java
log.info("method=> var1={}", var1);

// 新增参数 var2，按 Ctrl+;
log.info("method=> var1={}, var2={}", var1, var2);

// 删除字符串中的 "var1={}" —— var1 参数自动移除
log.info("method=> var2={}", var2);
```

**快捷键：** `Ctrl+;` —— 将占位符与参数列表双向同步。

兼容 IntelliJ IDEA 2022.1 (221) – 2026.3 (263.*)。
