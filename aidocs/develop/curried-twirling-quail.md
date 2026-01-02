# 修复 PackageModelWriter.java 的两个问题

## 问题概述

在code review中发现PackageModelWriter.java存在以下问题：

1. **编译错误**：缺少 `ArrayList` 导入
2. **比例分配算法bug**：跳过无Range的语句时，索引计算会偏移

## 修复方案

### 问题1：添加ArrayList导入

**位置**：`/Users/ws/opensourcecode/incubator-kie-drools/drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModelWriter.java`

**当前代码**（第19-25行）：
```java
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
```

**问题**：第197行使用了 `new ArrayList<>()` 但没有导入ArrayList类

**修复**：在第22行后添加：
```java
import java.util.ArrayList;
```

---

### 问题2：修复空Range语句跳过时的比例计算偏移

**位置**：`PackageModelWriter.java` 的 `generateStatementLevelMappings()` 方法（第217-235行）

**当前代码**：
```java
for (int i = 0; i < statementCount; i++) {
    com.github.javaparser.ast.stmt.Statement stmt = userStatements.get(i);
    if (!stmt.getRange().isPresent()) {
        continue;  // ❌ 跳过后i继续增加，导致比例计算偏移
    }

    int javaLine = stmt.getRange().get().begin.line;
    int relativeDrlLine = (i * drlLineCount) / statementCount;  // ❌ 使用i计算
    int drlLine = drlStartLine + relativeDrlLine;
    drlLine = Math.min(drlLine, drlEndLine);

    smapGen.addLineMapping(drlLine, javaLine, fileId);
    hasMappings = true;
}
```

**问题分析**：
- 如果第2个语句没有Range，`continue` 跳过它
- 循环继续，`i=2`，但实际只映射了2个语句（第1和第3个）
- 第3个语句使用 `i=2` 计算比例，但应该使用 `mappedCount=1`
- 导致后续语句的DRL行号计算偏移

**修复后的代码**：
```java
int mappedCount = 0;  // 新增：实际映射的语句计数器
for (int i = 0; i < statementCount; i++) {
    com.github.javaparser.ast.stmt.Statement stmt = userStatements.get(i);
    if (!stmt.getRange().isPresent()) {
        continue;  // ✅ 跳过但不影响比例计算
    }

    int javaLine = stmt.getRange().get().begin.line;

    // ✅ 使用mappedCount而不是i来计算比例
    int relativeDrlLine = (mappedCount * drlLineCount) / statementCount;
    int drlLine = drlStartLine + relativeDrlLine;
    drlLine = Math.min(drlLine, drlEndLine);

    smapGen.addLineMapping(drlLine, javaLine, fileId);
    mappedCount++;  // 新增：每次映射后递增
    hasMappings = true;
}
```

**修复效果**：
- 只有实际映射的语句才参与比例计算
- 跳过的语句不会影响后续语句的DRL行号分配
- 保证映射的准确性

---

## 影响分析

### 问题1影响
- **编译失败**：当前代码无法通过Java编译
- **影响范围**：所有调用 `generateStatementLevelMappings()` 的代码路径

### 问题2影响
- **SMAP映射不准确**：如果某些语句缺少Range信息（罕见情况），后续语句的DRL行号会偏移
- **调试体验下降**：断点可能停在错误的DRL行
- **影响范围**：包含无Range语句的规则方法（实际很少见）

---

## 测试建议

修复后应该验证：
1. ✅ 代码能够成功编译
2. ✅ 生成的SMAP格式正确
3. ✅ 在调试器中设置断点能停在正确的DRL行

---

## 关键文件

- `/Users/ws/opensourcecode/incubator-kie-drools/drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModelWriter.java`
  - 修改imports（添加ArrayList）
  - 修改generateStatementLevelMappings方法（修复比例计算）
