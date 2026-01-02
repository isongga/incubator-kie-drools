# Drools JSR-45 SMAP Implementation Plan

**文档日期**: 2025-12-21
**版本**: 1.0
**状态**: 实施计划
**基于**: drools_statement_debug_design_v2.md

---

**目标**: 实现完整的 DRL 源码到字节码的行号映射（JSR-45 SMAP），支持 IDE 语句级调试

**范围**: Phase 1-4 完整实现（包含 Lambda SMAP）

**策略**: 核心功能优先，测试后补；默认启用 SMAP，提供配置开关

---

## 总体架构

```
DRL 源码 (with line numbers)
    ↓ Stage 1: Parser
PackageDescr (RuleDescr.getLine(), getConsequenceLine())
    ↓ Stage 2: Model Generation
PackageModel (新增 rhsLineInfoMap 存储行号信息)
    ↓ Stage 3: Code Generation
PackageModelWriter (新增 generateSmap() 生成 SMAP)
    ↓ Stage 4: Compilation
JavaParserCompiler (新增 SmapEmbedder.embedSmap() 嵌入字节码)
    ↓
Bytecode with SourceDebugExtension (JSR-45)
```

---

## Phase 1: 核心基础设施 (2-3周)

### 1.1 新建核心类

#### DroolsSmapGenerator.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/DroolsSmapGenerator.java`

**职责**: 生成符合 JSR-45 规范的 SMAP 字符串

**关键方法**:
- `addInputFile(fileName, filePath)` - 注册输入 DRL 文件，返回 fileId
- `addLineMapping(drlLine, javaLine, fileId)` - 添加单行映射
- `addRangeMapping(drlStartLine, javaStartLine, lineCount, fileId)` - 添加多行映射
- `generate()` - 生成完整 SMAP 字符串

**SMAP 格式**:
```
SMAP
<OutputFileName>.java
DRL
*S DRL
*F
+ 0 order.drl
src/main/resources/order.drl
*L
10:50        # DRL line 10 -> Java line 50
11,3:55      # DRL lines 11-13 -> Java lines 55-57
*E
```

#### SmapEmbedder.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/SmapEmbedder.java`

**职责**: 使用 ASM 将 SMAP 嵌入字节码的 SourceDebugExtension 属性

**关键方法**:
- `embedSmap(MemoryFileSystem trgMfs, Map<String, String> smapMap)` - 批量嵌入
- `embedSmapIntoClass(byte[] bytecode, String smap)` - 单个类嵌入（使用 ASM ClassVisitor）

**ASM 实现**:
```java
ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
    @Override
    public void visitSource(String source, String debug) {
        super.visitSource(source, smapContent); // 嵌入 SMAP
    }
};
```

**依赖**: 添加 `org.ow2.asm:asm:9.5` 到 `drools-model-codegen/pom.xml`

#### RHSLineInfo.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/RHSLineInfo.java`

**职责**: 存储 RHS（consequence）的 DRL 行号信息

**字段**:
```java
private final String ruleName;
private final String drlFileName;      // "order.drl"
private final String drlFilePath;      // "src/main/resources/order.drl"
private final int drlStartLine;        // RHS 开始行号
private final int drlEndLine;          // RHS 结束行号
private final int javaStartLine;       // 生成的 Java 方法开始行号（可选）
```

### 1.2 扩展现有类

#### PackageModel.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModel.java`

**新增字段**:
```java
private final Map<String, RHSLineInfo> rhsLineInfoMap = new ConcurrentHashMap<>();
```

**新增方法**:
```java
public void registerRHSLineInfo(String ruleId, RHSLineInfo lineInfo)
public RHSLineInfo getRHSLineInfo(String ruleId)
public Map<String, RHSLineInfo> getAllRHSLineInfo()
```

#### PredicateInformation.java
**路径**: `drools-model/drools-canonical-model/src/main/java/org/drools/model/functions/PredicateInformation.java`

**新增字段**:
```java
private int drlLineNumber = -1;  // LHS 约束的行号
```

**新增构造函数**:
```java
public PredicateInformation(String stringConstraint, String ruleName,
                            String ruleFileName, int drlLineNumber)
```

---

## Phase 2: 规则级 SMAP 生成 (3-4周)

### 2.1 提取行号信息

#### ModelGenerator.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/ModelGenerator.java`

**修改**: `processRule()` 方法（约 line 218-279）

**新增逻辑**:
```java
// 提取 RuleDescr 行号
int consequenceLine = ruleDescr.getConsequenceLine();
int ruleEndLine = ruleDescr.getEndLine();
Resource resource = ruleDescr.getResource();
String drlFilePath = resource != null ? resource.getSourcePath() : "unknown.drl";

// 注册到 PackageModel
RHSLineInfo lineInfo = new RHSLineInfo(
    ruleDescr.getName(),
    extractFileName(drlFilePath),
    drlFilePath,
    consequenceLine,
    ruleEndLine
);
packageModel.registerRHSLineInfo("rule_" + toId(ruleDescr.getName()), lineInfo);
```

### 2.2 生成 SMAP

#### PackageModelWriter.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModelWriter.java`

**新增方法**:
```java
public Map<String, String> generateSmapForRules(CompilationUnit cu, PackageModel packageModel) {
    String className = extractClassName(cu);
    String outputFileName = extractSimpleClassName(cu) + ".java";

    DroolsSmapGenerator smapGen = new DroolsSmapGenerator(outputFileName);

    // 注册所有 DRL 文件
    Map<String, Integer> fileIdMap = registerDrlFiles(smapGen, packageModel);

    // 为每个规则方法生成映射
    cu.findAll(MethodDeclaration.class).forEach(method -> {
        RHSLineInfo lineInfo = packageModel.getRHSLineInfo(method.getNameAsString());
        if (lineInfo != null) {
            generateMethodSmap(smapGen, method, lineInfo, fileIdMap);
        }
    });

    String smap = smapGen.generate();
    return smap != null ? Map.of(className, smap) : Collections.emptyMap();
}
```

**规则级映射策略**:
- Phase 2 实现简单的 1:1 映射
- 将整个规则方法映射到 DRL consequence 开始行
- 后续 Phase 3 再细化到语句级

### 2.3 嵌入字节码

#### JavaParserCompiler.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/JavaParserCompiler.java`

**修改**: `compileAll()` 方法（line 76-97）

**新增参数**:
```java
public static Map<String, Class<?>> compileAll(
        BuildResultCollector resultAccumulator,
        ClassLoader classLoader,
        List<GeneratedClassWithPackage> classes,
        Map<String, String> smapMap) {  // 新增参数

    // ... 原有编译逻辑 ...

    CompilationResult result = compiler.compile(resources, srcMfs, trgMfs, classLoader);

    // 新增: 嵌入 SMAP
    if (smapMap != null && !smapMap.isEmpty()) {
        SmapEmbedder.embedSmap(trgMfs, smapMap);
    }

    // ... 加载类 ...
}
```

**所有调用点**: 搜索 `JavaParserCompiler.compileAll` 的调用，添加 `smapMap` 参数

---

## Phase 3: 语句级精确映射 (4-5周)

### 3.1 使用 JavaParser Range API

#### Consequence.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/Consequence.java`

**目标**: 提取 modify、insert、update 等语句的精确行号

**关键改动**:
```java
private void generateModifySmap(ModifyStatement modifyStmt,
                                 DroolsSmapGenerator smapGen) {
    // 使用 JavaParser Range API
    modifyStmt.getRange().ifPresent(range -> {
        int drlLine = range.begin.line;  // 从 RuleDescr offset 计算
        int javaLine = range.begin.line; // 生成的 Java 行号
        smapGen.addLineMapping(drlLine, javaLine, fileId);
    });

    // 遍历每个 setter
    for (Statement setter : modifyStmt.getSetters()) {
        setter.getRange().ifPresent(range -> {
            smapGen.addLineMapping(range.begin.line, javaLine++, fileId);
        });
    }
}
```

**M2 映射示例**:
```drl
modify($customer) {      // Line 10 - 结构性代码（不映射）
    setAge(18),          // Line 11 - 用户代码
    setStatus("ADULT")   // Line 12 - 用户代码
}                        // Line 13 - 结构性代码（不映射）
```

生成 SMAP:
```
11:103   # DRL line 11 -> Java line 103 ($customer.setAge(18))
12:104   # DRL line 12 -> Java line 104 ($customer.setStatus("ADULT"))
```

### 3.2 框架代码检测

**策略**: 在代码生成时显式标记框架代码

**Consequence.java 修改**:
```java
// 生成框架代码时标记
smapGen.markSynthetic();  // 通知 SMAP 生成器跳过映射
out.println("InternalFactHandle __fh = drools.getFactHandle($obj);");
out.println("BitMask __mask = AllSetButLastBitMask.get();");

// 用户代码恢复映射
smapGen.beginUserCode();
out.println("$obj.setAge(18);");  // 这行会生成映射
```

**框架代码特征**:
- `drools.update()`, `drools.insert()`, `drools.delete()` 调用
- `InternalFactHandle`, `BitMask` 等临时变量
- 变量名包含 `__` 双下划线前缀

---

## Phase 4: Lambda 外化 SMAP (3-4周)

### 4.1 扩展 CreatedClass

**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/util/lambdareplace/CreatedClass.java`

**新增字段**:
```java
private final String smapContent;  // Lambda 类的 SMAP
```

**新增构造函数**:
```java
public CreatedClass(String contents, String className,
                    String packageName, String smapContent) {
    this.contents = contents;
    this.className = className;
    this.packageName = packageName;
    this.smapContent = smapContent;
    // ... 其他初始化 ...
}
```

### 4.2 传递 DRL 上下文

#### MaterializedLambdaConsequence.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/util/lambdareplace/MaterializedLambdaConsequence.java`

**新增字段**:
```java
private final RHSLineInfo rhsLineInfo;  // DRL 上下文
```

**修改构造函数**:
```java
public MaterializedLambdaConsequence(String packageName,
                                      String ruleClassName,
                                      List<BitMaskVariable> bitMaskVariables,
                                      RHSLineInfo rhsLineInfo) {  // 新增
    super(packageName, ruleClassName, ...);
    this.rhsLineInfo = rhsLineInfo;
}
```

#### Consequence.java 调用点修改
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/Consequence.java`

**修改**: `extractLambdaFromMethodCall()` 调用（约 line 183）

```java
// 从 context 获取 RHS 行号信息
RHSLineInfo lineInfo = packageModel.getRHSLineInfo(context.getRuleName());

extractLambdaFromMethodCall(methodCallExpr,
    (a) -> new MaterializedLambdaConsequence(
        packageName, ruleClassName, bitMaskVariables, lineInfo  // 传递 lineInfo
    )
);
```

### 4.3 生成 Lambda SMAP

#### MaterializedLambda.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/util/lambdareplace/MaterializedLambda.java`

**修改**: `create()` 方法（约 line 81-106）

**新增逻辑**:
```java
// 在 return new CreatedClass(...) 之前生成 SMAP
String smapContent = null;
if (this instanceof MaterializedLambdaConsequence) {
    MaterializedLambdaConsequence conseq = (MaterializedLambdaConsequence) this;
    RHSLineInfo lineInfo = conseq.getRhsLineInfo();

    if (lineInfo != null) {
        DroolsSmapGenerator lambdaSmap = new DroolsSmapGenerator(className + ".java");
        int fileId = lambdaSmap.addInputFile(lineInfo.getDrlFileName(),
                                              lineInfo.getDrlFilePath());

        // 解析 Lambda 方法体，生成行号映射
        generateLambdaBodyMappings(lambdaSmap, classDeclaration, lineInfo, fileId);

        smapContent = lambdaSmap.generate();
    }
}

return new CreatedClass(fullContents, className, isolatedPackageName, smapContent);
```

### 4.4 嵌入 Lambda SMAP

#### PackageSources.java
**路径**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageSources.java`

**修改**: 收集 Lambda SMAP（约 line 75-79）

```java
// 收集所有 Lambda 类的 SMAP
Map<String, String> lambdaSmapMap = new HashMap<>();
for (CreatedClass lambdaClass : packageModel.getLambdaClasses().values()) {
    if (lambdaClass.getSmapContent() != null) {
        lambdaSmapMap.put(lambdaClass.getCanonicalName(), lambdaClass.getSmapContent());
    }
}

// 传递给编译器
JavaParserCompiler.compileAll(resultAccumulator, classLoader,
                               lambdaClasses, lambdaSmapMap);
```

**关键点**: Lambda 类和规则类都需要独立的 SMAP

---

## 配置开关实现

### KnowledgeBuilderConfigurationImpl.java
**路径**: `drools-compiler/src/main/java/org/drools/compiler/builder/impl/KnowledgeBuilderConfigurationImpl.java`

**新增配置项**:
```java
public static final String PROPERTY_ENABLE_SMAP = "drools.debug.enableSmap";

private boolean smapEnabled = true;  // 默认启用

public boolean isSmapEnabled() {
    String prop = System.getProperty(PROPERTY_ENABLE_SMAP);
    return prop != null ? Boolean.parseBoolean(prop) : smapEnabled;
}

public void setSmapEnabled(boolean enabled) {
    this.smapEnabled = enabled;
}
```

### 条件生成 SMAP

在 `PackageModelWriter.generateSmapForRules()` 开头添加:
```java
if (!configuration.isSmapEnabled()) {
    return Collections.emptyMap();
}
```

**禁用方式**:
```bash
# JVM 参数
java -Ddrools.debug.enableSmap=false ...

# 或代码方式
KnowledgeBuilderConfiguration config = KnowledgeBuilderFactory.newKnowledgeBuilderConfiguration();
config.setProperty("drools.debug.enableSmap", "false");
```

---

## 实现顺序和关键步骤

### Week 1-2: Phase 1 核心类
1. 创建 `DroolsSmapGenerator.java`
   - 实现 SMAP 格式生成逻辑
   - 支持多文件注册和行号映射
2. 创建 `SmapEmbedder.java`
   - 添加 ASM 依赖到 pom.xml
   - 实现字节码 SourceDebugExtension 嵌入
3. 创建 `RHSLineInfo.java`
   - 简单数据结构，存储行号元数据

### Week 3: Phase 1 扩展现有类
1. 扩展 `PackageModel.java`
   - 添加 `rhsLineInfoMap` 字段
   - 添加注册和查询方法
2. 扩展 `PredicateInformation.java`
   - 添加 `drlLineNumber` 字段（LHS 支持）

### Week 4-5: Phase 2 行号提取
1. 修改 `ModelGenerator.processRule()`
   - 提取 RuleDescr 行号信息
   - 注册到 PackageModel
2. 验证行号提取
   - 添加日志打印，确认行号正确

### Week 6-7: Phase 2 SMAP 生成和嵌入
1. 在 `PackageModelWriter` 添加 `generateSmapForRules()`
   - 遍历所有规则方法
   - 生成规则级 SMAP（简单 1:1 映射）
2. 修改 `JavaParserCompiler.compileAll()`
   - 添加 `smapMap` 参数
   - 调用 `SmapEmbedder.embedSmap()`
3. 更新所有调用点
   - 传递 SMAP map 到编译器
4. 端到端验证
   - 使用 `javap -v` 检查 SourceDebugExtension
   - 在 IDE 设置断点测试

### Week 8-10: Phase 3 语句级映射
1. 修改 `Consequence.java`
   - 使用 JavaParser Range API
   - 为 modify、insert 等语句生成精确映射
2. 实现框架代码检测
   - 添加 `markSynthetic()` 调用
   - 识别框架注入代码
3. 细化 SMAP 生成
   - 每个用户语句独立映射
   - 框架代码不生成映射

### Week 11-14: Phase 4 Lambda SMAP
1. 扩展 `CreatedClass`
   - 添加 `smapContent` 字段
2. 修改 `MaterializedLambdaConsequence`
   - 添加 `rhsLineInfo` 字段
   - 修改构造函数接收 RHS 上下文
3. 修改 `Consequence.java` 调用点
   - 传递 `RHSLineInfo` 到 Lambda 创建
4. 在 `MaterializedLambda.create()` 生成 Lambda SMAP
   - 为 Lambda 方法体生成独立 SMAP
5. 在 `PackageSources` 收集 Lambda SMAP
   - 传递给编译器嵌入

### Week 15: 配置开关和完善
1. 添加配置项到 `KnowledgeBuilderConfiguration`
2. 在生成逻辑添加条件判断
3. 文档更新（CLAUDE.md）

---

## 关键文件清单

### 新建文件 (3个)
1. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/DroolsSmapGenerator.java`
2. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/SmapEmbedder.java`
3. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/RHSLineInfo.java`

### 修改文件 (8个)
1. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModel.java`
   - 添加 `rhsLineInfoMap` 及相关方法
2. `drools-model/drools-canonical-model/src/main/java/org/drools/model/functions/PredicateInformation.java`
   - 添加 `drlLineNumber` 字段
3. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/ModelGenerator.java`
   - 修改 `processRule()` 提取行号
4. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModelWriter.java`
   - 添加 `generateSmapForRules()` 方法
5. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/JavaParserCompiler.java`
   - 修改 `compileAll()` 接受 `smapMap` 参数
6. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/Consequence.java`
   - Phase 3: 添加语句级映射
   - Phase 4: 传递 RHSLineInfo 到 Lambda
7. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/util/lambdareplace/CreatedClass.java`
   - 添加 `smapContent` 字段
8. `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/util/lambdareplace/MaterializedLambdaConsequence.java`
   - 添加 `rhsLineInfo` 字段

### 依赖变更 (1个)
- `drools-model/drools-model-codegen/pom.xml`
  - 添加 `org.ow2.asm:asm:9.5`

---

## 验证方法

### 1. 编译验证
```bash
mvn clean install -DskipTests
```

### 2. SMAP 格式验证
```bash
# 编译示例 DRL
mvn test -Dtest=YourTest

# 检查生成的类
javap -v target/classes/your/package/RulesXXXRuleMethods0.class | grep -A 20 SourceDebugExtension
```

**期望输出**:
```
SourceDebugExtension:
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 0 order.drl
src/main/resources/order.drl
*L
10:50
11:51
*E
```

### 3. IDE 调试验证
1. 在 IntelliJ IDEA 打开 DRL 文件
2. 在 RHS 语句上设置断点
3. 运行规则引擎（调试模式）
4. 验证断点能正确触发
5. 单步执行时显示 DRL 源码而非 Java 代码

### 4. 禁用 SMAP 测试
```bash
mvn test -Ddrools.debug.enableSmap=false
# 验证不生成 SMAP，不影响正常功能
```

---

## 风险和缓解

### 风险1: ASM 版本冲突
**缓解**: 使用 Drools 已有的 ASM 版本（检查 `drools-mvel` 模块），或使用 shaded ASM

### 风险2: 性能影响
**缓解**:
- SMAP 生成仅在编译期，运行时无影响
- 提供配置开关，生产环境可禁用
- 目标: 编译时间增加 < 10%

### 风险3: 复杂语句的行号映射不准确
**缓解**:
- Phase 2 先实现规则级映射（保守策略）
- Phase 3 再细化到语句级（需要充分测试）
- 使用 JavaParser Range API 获取准确行号

### 风险4: Lambda 外化后丢失上下文
**缓解**:
- 在 Lambda 创建时传递 RHSLineInfo
- 为每个 Lambda 类生成独立 SMAP
- 存储在 CreatedClass 中随类一起编译

---

## 成功标准

### 功能完整性
- ✅ 能在 DRL 文件的 RHS 语句设置断点
- ✅ 断点触发时 IDE 显示 DRL 源码
- ✅ 单步执行时逐行执行 DRL 代码
- ✅ 变量查看器显示正确的变量值
- ✅ Lambda 外化的代码也能调试

### 质量标准
- ✅ SMAP 格式符合 JSR-45 规范
- ✅ 行号映射准确（DRL line ↔ Java line）
- ✅ 框架代码不触发断点
- ✅ 多文件 DRL 支持（FileID 正确）
- ✅ 编译性能影响 < 10%

### 兼容性
- ✅ 不影响现有规则的运行时行为
- ✅ 提供配置开关可禁用 SMAP
- ✅ 不破坏现有测试用例
- ✅ 支持所有 DRL 语法（Java/MVEL dialect）

---

## 后续测试计划（Phase 实现完成后）

### 单元测试
- `DroolsSmapGeneratorTest` - SMAP 格式生成测试
- `SmapEmbedderTest` - 字节码嵌入测试
- `RHSLineInfoTest` - 行号信息提取测试

### 集成测试
- `SimpleRuleSmapTest` - 简单规则调试测试
- `ModifyStatementSmapTest` - modify 语句调试测试
- `MultiFileDrlSmapTest` - 多文件 DRL 调试测试
- `LambdaSmapTest` - Lambda 外化调试测试

### IDE 集成测试
- IntelliJ IDEA 断点调试验证
- Eclipse 调试器验证
- JDB 命令行调试验证

---

## 文档更新

### CLAUDE.md
添加调试支持说明:
```markdown
## Debugging DRL Rules

Drools 8.x supports JSR-45 source-level debugging for DRL files.

### Enable/Disable SMAP
```bash
# Enable (default)
mvn clean install -Ddrools.debug.enableSmap=true

# Disable
mvn clean install -Ddrools.debug.enableSmap=false
```

### IDE Setup
1. Set breakpoints in .drl files (RHS statements)
2. Run in debug mode
3. Debugger will stop at DRL lines, not Java

### Supported Features
- Rule-level debugging (Phase 2)
- Statement-level debugging (Phase 3)
- Lambda debugging (Phase 4)
```

---

**预计总工期**: 14-18 周

**优先级**: Phase 1+2 (P0) → Phase 3+4 (P1) → 测试补充

**验收标准**: 能在 IntelliJ IDEA 中对 DRL 文件的 RHS 语句设置断点并单步调试
