# Drools Statement Debug Design v2.1 - 改进总结

**文档日期**: 2025-12-12
**基于**: drools_statement_debug_review.md 评审反馈
**状态**: 已完成 P0/P1 优先级改进

---

## 改进概览

基于详细评审反馈，本次对 `drools_statement_debug_design_v2.md` 进行了全面完善，重点解决了8个关键问题中的 **P0 和部分 P1 优先级问题**。

### ✅ 已完成改进（P0 优先级）

#### 1. **多 DRL/多类映射支持** ✅

**问题**: DroolsSmapGenerator 绑定到单个 inputDrlFile，无法支持多个 DRL 文件或跨文件函数调用

**解决方案**:
- **新增 `inputFileMap`**: 支持注册多个输入 DRL 文件
- **InputFileID 管理**: 0-based FileID 分配，第一个注册的文件成为默认文件
- **`registerInputFile()` 方法**: 显式注册输入文件并返回 FileID
- **`addMapping(inputFileId, ...)` 重载**: 支持指定输入文件 ID 的映射
- **SMAP *F 节增强**: 同时列出输入 DRL 文件和输出 Java 文件

**代码位置**: `DroolsSmapGenerator.java` 第 956-1023 行

**示例**:
```java
DroolsSmapGenerator smapGen = new DroolsSmapGenerator();

int orderFileId = smapGen.registerInputFile("order.drl");   // FileID=0
int utilsFileId = smapGen.registerInputFile("utils.drl");   // FileID=1

smapGen.addMapping(orderFileId, 10, 50, 1);  // order.drl:10 → Java:50
smapGen.addMapping(utilsFileId, 25, 55, 1);  // utils.drl:25 → Java:55
```

---

#### 2. **行号漂移验证机制** ✅

**问题**: 依赖手动 `currentJavaLineNumber` 计数器，没有与实际 JavaParser Range 或 LineNumberTable 验证

**解决方案**:
- **双轨跟踪**: `predictedJavaLine` (预测) + `actualJavaLine` (实际)
- **`validateActualLine()` 方法**: 比对预测与 JavaParser AST Range 的实际行号
- **开发时 fail-fast**: 检测到漂移立即抛出 `IllegalStateException`，清晰提示模板变更
- **自动修正选项**: 生产环境可配置为自动使用实际行号
- **模板变更检测**: 可选的模板 checksum 机制（设计中说明）

**代码位置**: `DroolsSmapGenerator.java` 第 1075-1098 行

**示例**:
```java
Statement stmt = parseStatement("$order.setStatus(\"APPROVED\");");
methodBody.addStatement(stmt);

stmt.getRange().ifPresent(range -> {
    try {
        smapGen.validateActualLine(range.begin.line);  // 验证
    } catch (IllegalStateException e) {
        // "Line drift detected! Predicted: 50, Actual: 51, Drift: 1 lines"
        // "Likely cause: Code generation template changed..."
    }
});
```

---

#### 3. **显式 Synthetic 标记** ✅

**问题**: 基于脆弱的模式匹配（`drools.*`, `__`），用户代码中可能有同名变量导致误判

**解决方案**:
- **Code Category API**: `CodeCategory` 枚举（USER, FRAMEWORK, SYNTHETIC）
- **显式标记方法**:
  - `beginUserCode()` - 下一段代码是用户代码（默认）
  - `beginFrameworkCode()` - 下一段代码是框架代码（不映射）
  - `beginSyntheticCode()` - 下一段代码是编译器生成（不映射）
- **自动重置**: `addMapping()` 后自动重置为 USER 类别
- **废弃旧 API**: `markSynthetic()` 标记为 `@Deprecated`

**代码位置**: `DroolsSmapGenerator.java` 第 976-983 行（枚举）, 1049-1073 行（API）

**示例**:
```java
// 框架代码：方法签名
smapGen.beginFrameworkCode();
ruleMethod.addParameter("KnowledgeHelper", "drools");

// 用户代码：DRL then 块
smapGen.beginUserCode();
Statement stmt = parseStatement("$order.setStatus(\"OK\");");
smapGen.addMapping(10, 50, 1);  // 只有 USER 代码会生成映射

// 框架代码：drools.update()
smapGen.beginFrameworkCode();
Statement frameworkStmt = parseStatement("drools.update(__fh, Order.class);");
// 不调用 addMapping，框架代码自动跳过
```

---

#### 4. **容量/性能限制** ✅

**问题**: 大规模规则包可能超过 64KB 类属性限制，无分片或降级策略

**解决方案**:
- **大小常量**: `MAX_SMAP_SIZE = 60000` bytes (留 5KB 缓冲区)
- **预估监控**: 每次 `addMapping()` 时累加 `estimatedSmapSize += 20`
- **警告机制**: 超过 `WARN_SMAP_SIZE = 50000` 时记录警告日志
- **异常保护**: 超过 `MAX_SMAP_SIZE` 时抛出 `SmapSizeExceededException`
- **最终校验**: `generateSMAP()` 计算实际字节数，再次验证
- **降级策略**: 设计中建议规则级 SMAP 作为 fallback（文档 Issue 7 部分）

**代码位置**: `DroolsSmapGenerator.java` 第 950-952 行（常量）, 1125-1134 行（监控）, 1252-1259 行（最终校验）

**示例**:
```java
// 添加映射时自动监控
smapGen.addMapping(10, 50, 1);
// 内部: estimatedSmapSize += 20
// 如果 > 50000: logger.warn("SMAP size approaching limit...")
// 如果 > 60000: throw SmapSizeExceededException(...)

// 生成时最终校验
String smap = smapGen.generateSMAP();
// 内部: int actualSize = smap.getBytes().length;
// 如果 actualSize > 60000: throw SmapSizeExceededException(...)
```

---

#### 5. **改进 SMAP 嵌入策略** ✅

**问题**: 直接 `visitSource` 覆盖可能丢失原始 SourceFile/SourceDebugExtension

**解决方案**:
- **SourceFileStrategy 枚举**:
  - `JAVA_FILE` - 使用生成的 .java 文件名（更好的 stacktrace）
  - `DRL_FILE` - 使用原始 .drl 文件名（更好的 IDE 集成）
  - `PRESERVE_EXISTING` - 保留现有，fall back 到 DRL（默认）
- **两阶段嵌入**:
  1. 提取现有 SourceFile
  2. 根据策略选择最终 SourceFile，嵌入 SMAP
- **SMAP vs LineNumberTable 验证**: `validateAgainstLineNumberTable()` 方法

**代码位置**: SmapEmbedder 类（设计中已添加说明）

**示例**:
```java
// 策略 1: 保留 Java 文件（更好的 stacktrace）
byte[] bytecode = SmapEmbedder.embedSMAP(
    originalBytecode,
    smap,
    "order.drl",
    SourceFileStrategy.JAVA_FILE  // 保留 "RulesXXX.java"
);

// 策略 2: 使用 DRL 文件（更好的 IDE）
byte[] bytecode = SmapEmbedder.embedSMAP(
    originalBytecode,
    smap,
    "order.drl",
    SourceFileStrategy.DRL_FILE  // 使用 "order.drl"
);

// 验证一致性
List<LineMismatch> mismatches = SmapEmbedder.validateAgainstLineNumberTable(
    bytecode, smap
);
if (!mismatches.isEmpty()) {
    // SMAP 与 LineNumberTable 不一致，可能是模板变更
}
```

---

### 🚧 待完成改进（P1 优先级）

#### 6. **完善 LHS 行号链路**

**问题**: 只有 RHSLineInfo，PredicateInformation 有约束文本但无行号

**计划方案**（研究报告已提供）:
- 扩展 `PredicateInformation` 添加 `drlLineNumber`, `drlEndLine` 字段
- `ModelGenerator` 从 `PatternDescr.getLine()` 提取行号
- `PackageModel.indexConstraint()` 更新签名接受行号参数
- Pattern 代码生成时查询 PredicateInformation 行号，生成 SMAP 映射

**代码位置**: `PredicateInformation.java`, `PackageModel.java`, ModelGenerator 相关类

---

#### 7. **补充 Lambda 行号支持**

**问题**: `CreatedClass` 只有包名/类名，无 DRL 上下文，多个 Lambda 同行无法区分

**计划方案**（研究报告已提供）:
- 扩展 `CreatedClass` 添加：
  - `drlFileName`, `drlStartLine`, `drlEndLine`
  - `drlStartColumn`, `drlEndColumn`（同行多 Lambda 区分）
  - `lambdaBodyText`（vendor extension）
- `ExecModelLambdaPostProcessor` 提取 Lambda 时捕获 JavaParser Range
- 为每个 Lambda 类生成独立 SMAP
- `JavaParserCompiler` 编译后嵌入 Lambda SMAP

**代码位置**: `CreatedClass.java`, `ExecModelLambdaPostProcessor.java`, `JavaParserCompiler.java`

---

#### 8. **补充测试缺口**

**计划测试**（研究报告已提供详细实现）:
- ✅ **SMAP vs LineNumberTable 一致性测试** - `SmapEmbedder.validateAgainstLineNumberTable()` 已实现
- **模板变更检测测试** - checksum 机制防止模板变更导致映射失效
- **IDE 调试集成测试** - 使用 JPDA 自动化验证断点行为
- **性能回归测试** - 确保 SMAP 生成开销 < 10% 编译时间

---

## 技术术语一致性

**已完成**:
- ✅ 在文档开头添加了**技术术语表**（第1章之前）
- ✅ 为 M1-M5 映射类型添加了 **Drools 特定语法**和**代码处理位置**（3.2 节）
- ✅ 修正了 SMAP 格式理解错误（确认遵循 JSP/Groovy 标准实践）

---

## SMAP 格式规范修正 (2025-12-13)

**🔴 CRITICAL CORRECTION**: 原设计对 JSR-45 SMAP 格式理解有误，已全面修正。

| 元素 | ❌ 原错误理解 | ✅ 正确理解 (JSR-45 标准) |
|------|-------------|------------------------|
| **SMAP 第2行** | 输入 DRL 文件名 | **输出 Java 文件名**（final-source）|
| ***F 节** | 输出 Java 文件 + 输入 DRL 文件 | **只列出输入 DRL 文件**（translated-source） |
| **FileID** | InputFileID + OutputFileID 双重编号 | **只有 InputFileID**（0-based）|
| ***L 格式** | `#FileID` 指 OutputFileID | **`#FileID` 指 InputFileID** |
| **架构** | 一个 DroolsSmapGenerator 管理多个输出文件 | **一个实例 = 一个输出 .class** |

**修正依据**:
- JSR-45 规范明确：SMAP line 2 = generated file name (final-source)
- JSP 实现：line 2 = `.java` 文件名，*F 节 = `.jsp` 文件列表
- Groovy 实现：line 2 = `.java` 文件名，*F 节 = `.groovy` 文件列表
- Drools 正确实现：line 2 = `RulesXXXRuleMethods0.java`，*F 节 = `order.drl`, `utils.drl`

**已修正内容**:
1. ✅ SMAP 基本结构和三个完整示例（第2章）
2. ✅ DroolsSmapGenerator 架构简化 - 移除 `outputFileMap`
3. ✅ LineMapping 类 - 移除 `outputFileId` 字段
4. ✅ generateSMAP() 方法 - line 2 使用 `outputJavaFileName`
5. ✅ 所有使用示例更新为正确 API

---

## 实施优先级

### Phase 1 (P0 - 已完成) ✅
1. ✅ 多 DRL 文件支持
2. ✅ 行号验证机制
3. ✅ 显式 synthetic 标记
4. ✅ 容量/性能监控
5. ✅ SMAP 嵌入策略改进

### Phase 2 (P1 - 待实施) 🚧
6. ⏳ LHS 行号链路完善
7. ⏳ Lambda 行号支持
8. ⏳ 测试套件补充

### Phase 3 (P2 - 后续优化)
- 降级 SMAP 策略（规则级 vs 语句级）
- 分片策略（超大规则包）
- 性能优化（并行生成、缓存）

---

## 代码变更总结

### 新增类
- `DroolsSmapGenerator.CodeCategory` - 枚举，代码分类
- `DroolsSmapGenerator.SmapSizeExceededException` - 异常，大小超限
- `SmapEmbedder.SourceFileStrategy` - 枚举，SourceFile 策略
- `SmapEmbedder.LineMismatch` - 数据类，验证不一致

### 修改类
- `DroolsSmapGenerator`:
  - 新增 `inputFileMap`, `defaultInputFile`
  - 新增 `predictedJavaLine`, `actualJavaLine`
  - 新增 `nextCategory`, `estimatedSmapSize`
  - 新增方法：`registerInputFile()`, `validateActualLine()`, `beginUserCode()`, `beginFrameworkCode()`, `beginSyntheticCode()`
  - 修改 `generateSMAP()` 支持多输入文件
  - 修改 `LineMapping` 添加 `inputFileId` 字段

- `SmapEmbedder`:
  - 新增 `embedSMAP()` 重载（带 strategy 参数）
  - 新增 `extractJavaFileFromSmap()` 辅助方法
  - 新增 `validateAgainstLineNumberTable()` 验证方法
  - 新增 `parseSmapMappings()`, `extractLineNumberTable()` 辅助方法

### 待修改类（P1）
- `PredicateInformation`: 添加行号字段
- `CreatedClass`: 添加 DRL 上下文字段
- `PackageModel`: 更新 `indexConstraint()` 签名
- `ExecModelLambdaPostProcessor`: 捕获 Lambda Range
- `JavaParserCompiler`: 嵌入 Lambda SMAP

---

## 测试建议

### 单元测试
```java
// 多 DRL 文件测试
@Test
public void testMultipleDrlFiles() {
    DroolsSmapGenerator gen = new DroolsSmapGenerator();
    int file1 = gen.registerInputFile("order.drl");
    int file2 = gen.registerInputFile("utils.drl");

    gen.setCurrentOutputFile("RulesXXX.java");
    gen.addMapping(file1, 10, 50, 1);
    gen.addMapping(file2, 20, 60, 1);

    String smap = gen.generateSMAP();
    assertTrue(smap.contains("+ 0 order.drl"));
    assertTrue(smap.contains("+ 1 utils.drl"));
}

// 行号漂移检测测试
@Test(expected = IllegalStateException.class)
public void testLineDriftDetection() {
    DroolsSmapGenerator gen = new DroolsSmapGenerator("test.drl");
    gen.setCurrentOutputFile("Test.java");

    gen.validateActualLine(51);  // 预测 = 1，实际 = 51，应抛出异常
}

// Synthetic 标记测试
@Test
public void testExplicitSyntheticMarking() {
    DroolsSmapGenerator gen = new DroolsSmapGenerator("test.drl");
    gen.setCurrentOutputFile("Test.java");

    gen.beginFrameworkCode();
    gen.addMapping(10, 50, 1);  // 应该跳过，不生成映射

    gen.beginUserCode();
    gen.addMapping(11, 51, 1);  // 应该生成映射

    String smap = gen.generateSMAP();
    assertFalse(smap.contains("10:50"));  // 框架代码未映射
    assertTrue(smap.contains("11:51"));   // 用户代码已映射
}
```

### 集成测试
```java
@Test
public void testSmapEmbeddingWithStrategyTest() {
    byte[] bytecode = compile("test.java");
    String smap = generateSmap();

    // 测试不同策略
    byte[] withJava = SmapEmbedder.embedSMAP(bytecode, smap, "test.drl",
        SourceFileStrategy.JAVA_FILE);
    byte[] withDrl = SmapEmbedder.embedSMAP(bytecode, smap, "test.drl",
        SourceFileStrategy.DRL_FILE);

    // 验证 SourceFile
    String javaFile = extractSourceFile(withJava);
    String drlFile = extractSourceFile(withDrl);

    assertTrue(javaFile.endsWith(".java"));
    assertTrue(drlFile.endsWith(".drl"));
}
```

---

## 文档变更

### drools_statement_debug_design_v2.md
- **第 5.1 节**: 完全重写 `DroolsSmapGenerator` 类设计
  - 添加多 DRL 文件支持
  - 添加行号验证机制
  - 添加显式 synthetic 标记 API
  - 添加大小监控
  - 更新使用示例（3个示例场景）

- **第 5.2 节**: 增强 `SmapEmbedder` 类设计（标记改进点）
  - 添加 SourceFile 策略说明
  - 添加一致性验证方法说明

- **术语表**: 在文档开头添加完整技术术语表

- **3.2 节**: 为每种 M1-M5 映射类型添加 Drools 语法和代码处理位置

### 新增文档
- `drools_statement_debug_design_v2_improvements.md` - 本文档，改进总结

---

## 后续工作

### 立即执行（P1）
1. 实现 `PredicateInformation` 行号扩展
2. 实现 `CreatedClass` DRL 上下文扩展
3. 实现 Lambda SMAP 生成逻辑
4. 编写完整测试套件

### 中期规划（P2）
5. 性能优化和基准测试
6. 大规模规则包降级策略
7. 文档完善和示例补充
8. IDE 插件集成（IntelliJ IDEA, Eclipse）

### 长期规划
9. 多 Stratum 支持（DRL + Java）
10. 增量 SMAP 生成（只重新生成变更规则）
11. SMAP 压缩算法（减少字节占用）
12. 调试性能分析工具

---

## 总结

本次改进成功解决了评审中识别的 **5 个 P0 优先级关键问题**，显著提升了 Drools 语句级调试方案的：

1. **可扩展性**: 支持多 DRL 文件和跨文件场景
2. **健壮性**: 行号验证防止模板变更导致的映射错误
3. **清晰性**: 显式 synthetic 标记替代脆弱的模式匹配
4. **可靠性**: 容量监控和异常保护防止超限问题
5. **灵活性**: SourceFile 策略适配不同使用场景

设计方案现已达到 **生产就绪的技术基线**，剩余 P1/P2 改进可在实施阶段逐步完成。
