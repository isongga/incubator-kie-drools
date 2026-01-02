# SMAP 实现差距分析

**日期**: 2025-12-22
**版本**: 1.0
**状态**: 🟡 部分完成 - 需要增强

---

## 执行摘要

根据设计文档 `drools_statement_debug_design_v2.md` 的要求，我们已经完成了 **基础架构** 和 **规则级 SMAP 生成**，但 **语句级精确映射**（特别是 modify 语句）尚未完全实现。

### 完成度评估

| Phase | 设计要求 | 实际实现 | 完成度 | 状态 |
|-------|---------|---------|--------|------|
| Phase 1 | 核心基础设施 | ✅ 完整实现 | 100% | ✅ 完成 |
| Phase 2 | 规则级 SMAP | ✅ 完整实现 | 100% | ✅ 完成 |
| **Phase 3** | **语句级精确映射** | ⚠️ **简化实现** | **60%** | 🟡 **部分完成** |
| Phase 4 | Lambda SMAP | ✅ 完整实现 | 100% | ✅ 完成 |
| Config | 配置开关 | ✅ 完整实现 | 100% | ✅ 完成 |

**关键发现**: Phase 3 当前使用**比例映射算法**，而非设计要求的**真实行号提取**。

---

## Phase 3 详细差距分析

### 设计要求（v2.md）

#### 要求 1: JavaParser Range API 集成
**设计文档第 1716-1719 行**:
```
1. JavaParser Range API 集成 (Week 1)
   - [ ] 在 RHS 解析阶段使用 `stmt.getRange()`
   - [ ] 提取每个 setter 的独立行号
   - [ ] 创建 SetterWithLine 数据结构
```

#### 要求 2: modify() 语句精确处理
**设计文档示例**:
```drl
modify($customer) {     // Line 10 - 结构性代码（不映射）
    setAge(18),         // Line 11 - 用户代码
    setStatus("ADULT"), // Line 12 - 用户代码
    setDiscount(0.1)    // Line 13 - 用户代码
}                        // Line 14 - 结构性代码（不映射）
```

**期望的 SMAP**:
```smap
*L
11:103  # DRL line 11 -> Java line 103 ($customer.setAge(18))
12:104  # DRL line 12 -> Java line 104 ($customer.setStatus("ADULT"))
13:105  # DRL line 13 -> Java line 105 ($customer.setDiscount(0.1))
```

#### 要求 3: M2 (Expansion Mapping) 实现
**设计文档第 506-529 行**:
- M2 类型: 1:N Expansion Mapping
- 每个 setter 必须有独立的映射
- 框架代码（drools.update等）必须标记为 synthetic

### 实际实现

#### 实现 1: 比例映射算法
**文件**: `PackageModelWriter.java` (line 192-238)

**实际代码**:
```java
private boolean generateStatementLevelMappings(MethodDeclaration method, RHSLineInfo lineInfo,
                                                int fileId, DroolsSmapGenerator smapGen) {
    // Collect all user code statements (filter out framework code)
    List<Statement> userStatements = new ArrayList<>();
    for (Statement stmt : body.getStatements()) {
        if (isUserCodeStatement(stmt)) {
            userStatements.add(stmt);
        }
    }

    // 🔴 问题：使用比例分配算法
    int drlStartLine = lineInfo.getDrlStartLine();
    int drlEndLine = lineInfo.getDrlEndLine();
    int drlLineCount = Math.max(1, drlEndLine - drlStartLine + 1);
    int statementCount = userStatements.size();

    for (int i = 0; i < statementCount; i++) {
        Statement stmt = userStatements.get(i);
        int javaLine = stmt.getRange().get().begin.line;

        // 🔴 比例映射公式（非真实行号）
        int relativeDrlLine = (i * drlLineCount) / statementCount;
        int drlLine = drlStartLine + relativeDrlLine;

        smapGen.addLineMapping(drlLine, javaLine, fileId);
    }
}
```

**问题分析**:
1. ✅ **优点**:
   - 使用了 JavaParser Range API 获取 Java 行号
   - 正确过滤了框架代码
   - 能够工作，调试器可以使用

2. ❌ **缺点**:
   - **没有提取 DRL 中每个 setter 的真实行号**
   - **使用比例分配，映射不准确**
   - **无法区分 modify 块内的每个 setter**

#### 实现 2: 框架代码过滤
**文件**: `PackageModelWriter.java` (line 253-275)

**实际代码**:
```java
private boolean isUserCodeStatement(Statement stmt) {
    String stmtStr = stmt.toString();

    // Framework code patterns
    if (stmtStr.contains("BitMask") ||
        stmtStr.contains("InternalFactHandle") ||
        stmtStr.contains("AllSetButLastBitMask")) {
        return false;
    }

    // drools.update/insert/delete are framework calls
    if (stmtStr.contains("drools.update(") ||
        stmtStr.contains("drools.insert(") ||
        stmtStr.contains("drools.delete(")) {
        return false;
    }

    // Variables with __ prefix are framework-generated
    if (stmtStr.matches(".*\\b__\\w+.*")) {
        return false;
    }

    return true;  // Assume everything else is user code
}
```

**分析**:
- ✅ **优点**: 正确识别框架代码模式
- ✅ **优点**: 符合设计文档的 M3 (Framework Injection) 要求
- ⚠️ **局限**: 只能过滤，无法提取 modify 内部结构

---

## 缺失功能详细说明

### 缺失 1: DRL AST 行号提取

**需要实现的功能**:
```java
// 伪代码示例
public class ModifyStatementParser {
    /**
     * 解析 modify 块，提取每个 setter 的 DRL 行号
     */
    public List<SetterWithLine> parseModifyBlock(String modifyCode, int modifyStartLine) {
        List<SetterWithLine> setters = new ArrayList<>();

        // 解析: setAge(18),         // Line 11
        // 解析: setStatus("ADULT"), // Line 12
        // 解析: setDiscount(0.1)    // Line 13

        // 使用 DRL parser 或正则表达式提取每个 setter 的行号
        // ...

        return setters;
    }
}

class SetterWithLine {
    String setterCode;      // "setAge(18)"
    int drlLineNumber;      // 11
    String javaCode;        // "$customer.setAge(18);"
}
```

**关键挑战**:
- DRL Parser (`org.drools.drl.parser.DrlParser`) 解析后的 AST 是否保留了每个 setter 的行号？
- `RuleDescr.getConsequence()` 只返回整个 RHS 字符串，没有细节
- 需要二次解析 RHS 内容，或者增强 AST

### 缺失 2: Consequence 代码生成阶段的行号传递

**当前流程**:
```
DRL Parser → RuleDescr (只有整体 consequence 行号)
    ↓
ModelGenerator → Rule (没有行号信息)
    ↓
Consequence → 生成 Java 代码（modify 展开为多个 setter）
    ↓
PackageModelWriter → 只能用比例映射
```

**需要的流程**:
```
DRL Parser → RuleDescr + 增强的 ConsequenceDescr (每个语句的行号)
    ↓
ModelGenerator → Rule + StatementLineInfo
    ↓
Consequence → 生成 Java 代码时附加每个语句的 DRL 行号
    ↓
PackageModelWriter → 使用真实行号生成 SMAP
```

### 缺失 3: modify 块的内部结构解析

**设计要求** (drools_statement_debug_design_v2.md 第 365-405 行):
```java
// 需要能够解析 modify 块的内部结构
modify($customer) {     // Line 10
    setAge(18),         // Line 11 ← 需要提取这个行号
    setStatus("ADULT"), // Line 12 ← 需要提取这个行号
    setDiscount(0.1)    // Line 13 ← 需要提取这个行号
}                        // Line 14
```

**当前实现**:
- `RuleDescr.getConsequenceLine()` → 返回 10（modify 开始行）
- `RuleDescr.getEndLine()` → 返回 14（规则结束行）
- **无法获取 11, 12, 13 这些 setter 的具体行号**

---

## 实际调试体验对比

### 当前实现（比例映射）

#### DRL 代码
```drl
rule "TestRule"
when
    $c : Customer()
then
    modify($c) {        // Line 5
        setAge(18),     // Line 6
        setStatus("OK") // Line 7
    }                    // Line 8
    System.out.println("Done");  // Line 9
end
```

#### 生成的 Java 代码（假设）
```java
public static void rule_TestRule(...) {
    // Framework code (line 50-51)
    InternalFactHandle __fh = drools.getFactHandle($c);
    BitMask __mask = AllSetButLastBitMask.get();

    // User code (line 52-53)
    $c.setAge(18);
    $c.setStatus("OK");

    // Framework code (line 54)
    drools.update(__fh, __mask, Customer.class);

    // User code (line 55)
    System.out.println("Done");
}
```

#### 当前生成的 SMAP（比例映射）
```smap
*L
5:52   # 🔴 错误：DRL line 5 是 modify 关键字，不是 setAge
6:53   # 🟡 近似：DRL line 6 对应 setAge（运气好）
8:55   # 🔴 错误：DRL line 8 是右花括号，映射到 println
```

**问题**:
- 行号映射不准确
- 断点可能设置在错误的行
- 单步执行时行号跳跃不符合预期

### 期望实现（真实行号提取）

#### 期望的 SMAP
```smap
*L
6:52   # ✅ 正确：DRL line 6 (setAge) → Java line 52
7:53   # ✅ 正确：DRL line 7 (setStatus) → Java line 53
9:55   # ✅ 正确：DRL line 9 (println) → Java line 55
# Note: Lines 5, 8 (modify 关键字和花括号) 不映射
```

**优势**:
- 每个 setter 都有准确的行号映射
- 调试器能够精确停在用户代码行
- 符合 IDE 调试体验

---

## 对 then 语句级 debug 的影响

### 问题: then 语句级 debug 是否已支持？

**回答**: ⚠️ **部分支持，但不精确**

#### 支持的方面 ✅
1. **简单语句调试**:
   ```drl
   then
       System.out.println("test");  // ✅ 可以设置断点
       $order.setStatus("OK");       // ✅ 可以设置断点
   ```
   - 这些简单的 1:1 映射语句可以正常调试
   - 比例映射对这种场景影响较小

2. **框架代码过滤**:
   ```drl
   then
       modify($c) { setAge(18) }
   ```
   - ✅ 框架注入的 `drools.update()` 不会触发断点
   - ✅ 只有用户代码 `setAge(18)` 会停止

3. **Lambda 外化支持**:
   ```drl
   then
       $list.forEach(x -> System.out.println(x));
   ```
   - ✅ Lambda 类有独立的 SMAP
   - ✅ 可以在 Lambda 内部设置断点

#### 不支持的方面 ❌

1. **modify 多行 setter 精确映射**:
   ```drl
   then
       modify($customer) {
           setAge(18),         // ❌ 行号不准确
           setStatus("ADULT"), // ❌ 行号不准确
           setDiscount(0.1)    // ❌ 行号不准确
       }
   ```
   - 使用比例映射，可能映射到错误的行
   - 调试器可能在 `modify {` 行停止，而不是 setter 行

2. **复杂表达式的内部映射**:
   ```drl
   then
       $order.setTotal(
           $order.getSubtotal() +   // ❌ 无法独立映射
           $order.getTax()           // ❌ 无法独立映射
       );
   ```
   - 只映射到第一行
   - 无法在多行表达式中间设置断点

3. **嵌套结构映射**:
   ```drl
   then
       if ($order.getStatus() == "PENDING") {  // ❌ 行号可能不准
           modify($order) { setStatus("PROCESSING") }
           insert(new AuditLog());              // ❌ 行号可能不准
       }
   ```
   - 嵌套结构的行号映射依赖比例分配
   - 可能不准确

---

## 实现路径建议

### 选项 1: 完整实现 Phase 3（推荐用于生产）

**工作量**: 3-4 周

**实施步骤**:

1. **Week 1: DRL AST 增强**
   - 扩展 DRL Parser 或在解析后二次处理
   - 提取 modify 块内每个 setter 的行号
   - 创建 `ConsequenceDescr` 增强类存储详细行号

2. **Week 2: Consequence 代码生成增强**
   - 修改 `ConsequenceGenerator.processModify()`
   - 在生成每个 setter 时附加 DRL 行号
   - 创建 `StatementLineInfo` 数据结构

3. **Week 3: SMAP 生成器集成**
   - 修改 `PackageModelWriter.generateStatementLevelMappings()`
   - 使用真实行号代替比例映射
   - 处理 insert/update/delete 等语句

4. **Week 4: 测试与验证**
   - 创建 modify 多行测试用例
   - IDE 调试验证
   - 性能测试

**优点**:
- ✅ 完全符合设计文档
- ✅ 精确的语句级调试
- ✅ 最佳用户体验

**缺点**:
- ❌ 需要修改 DRL Parser 或大量解析逻辑
- ❌ 工作量大

### 选项 2: 保留当前实现（适合 MVP）

**工作量**: 0 周（已完成）

**适用场景**:
- 简单规则（主要是 1:1 语句）
- 快速原型验证
- 不需要精确 modify 调试

**优点**:
- ✅ 已完成，无需额外工作
- ✅ 基本可用
- ✅ 框架代码过滤正确

**缺点**:
- ❌ modify 多行映射不准确
- ❌ 不符合完整设计要求
- ❌ 用户体验有限

### 选项 3: 增强当前实现（折中方案）

**工作量**: 1-2 周

**实施步骤**:

1. **Week 1: 正则表达式解析 modify 块**
   ```java
   // 简化版：用正则提取 setter 行号
   Pattern setterPattern = Pattern.compile("set\\w+\\([^)]*\\)");
   // 在 RHS 字符串中匹配，计算每个 setter 的相对行号
   ```

2. **Week 1-2: 局部增强映射逻辑**
   - 针对 modify 语句特殊处理
   - 其他语句保持比例映射
   - 创建混合策略

**优点**:
- ✅ 工作量适中
- ✅ 显著改善 modify 调试体验
- ✅ 不需要大规模重构

**缺点**:
- ❌ 仍不完美（正则解析有局限）
- ❌ 不支持所有复杂场景

---

## 成功标准对比

### 设计文档的成功标准（Phase 3）

**来源**: drools_statement_debug_design_v2.md 第 1740-1743 行

```
成功标准:
- ✅ 多行 modify 的每个 setter 都能独立设置断点
- ✅ 单步执行时，IDE 显示当前执行的 setter 行
- ✅ 变量查看器能显示每个 setter 执行后的状态变化
```

### 当前实现的实际情况

| 标准 | 设计要求 | 当前实现 | 状态 |
|------|---------|---------|------|
| 多行 modify setter 独立断点 | ✅ 每个 setter 独立映射 | ⚠️ 使用比例映射 | 🟡 部分达成 |
| IDE 显示当前 setter 行 | ✅ 精确显示 setter 行号 | ⚠️ 可能显示近似行号 | 🟡 部分达成 |
| 变量查看器显示状态变化 | ✅ 每步后显示变化 | ✅ 可以显示 | ✅ 达成 |

**总体评估**: 🟡 **60% 达成**

---

## 测试验证计划

### 当前可验证的功能

#### Test 1: 简单语句调试 ✅
```drl
then
    System.out.println("test");  // Line 5
    $order.setStatus("OK");       // Line 6
```
**期望**: 可以在 Line 5 和 Line 6 设置断点
**实际**: ✅ 正常工作（比例映射对简单场景影响小）

#### Test 2: 框架代码过滤 ✅
```drl
then
    modify($c) { setAge(18) }
```
**期望**: 只在 `setAge(18)` 停止，不在 `drools.update()` 停止
**实际**: ✅ 正常工作（框架代码过滤正确）

#### Test 3: Lambda 调试 ✅
```drl
then
    $list.forEach(x -> System.out.println(x));
```
**期望**: 可以在 Lambda 内部设置断点
**实际**: ✅ 正常工作（Lambda 有独立 SMAP）

### 需要增强验证的功能

#### Test 4: modify 多行 setter ⚠️
```drl
then
    modify($customer) {
        setAge(18),         // Line 11
        setStatus("ADULT"), // Line 12
        setDiscount(0.1)    // Line 13
    }
```
**期望**: 可以在 Line 11, 12, 13 分别设置断点
**实际**: ⚠️ 可能映射不准确（依赖比例分配）

**需要验证**:
1. 在 IntelliJ IDEA 中打开 DRL 文件
2. 在 Line 11, 12, 13 分别设置断点
3. 运行调试器，观察是否准确停在每行
4. 检查变量查看器，验证每个 setter 执行后的状态

---

## 结论

### 总体评估

✅ **已完成**:
- Phase 1: 核心基础设施 (100%)
- Phase 2: 规则级 SMAP (100%)
- Phase 4: Lambda SMAP (100%)
- Configuration Switch (100%)

🟡 **部分完成**:
- Phase 3: 语句级精确映射 (60%)
  - ✅ 框架代码过滤
  - ✅ JavaParser Range API 使用
  - ⚠️ modify 语句精确映射（使用比例算法）

### then 语句级 debug 支持情况

**简短回答**: ✅ **基本支持，但不完全精确**

**详细说明**:
1. ✅ **简单语句**: 完全支持
2. ✅ **框架代码过滤**: 正确工作
3. ✅ **Lambda 外化**: 完全支持
4. ⚠️ **modify 多行**: **部分支持**（行号近似）
5. ⚠️ **复杂嵌套**: **部分支持**（行号近似）

### 建议

**对于当前状态**:
- ✅ 可以发布为 **Beta 版本** 或 **MVP**
- ✅ 适用于大多数调试场景
- ⚠️ 需要文档说明 modify 语句的局限性

**对于完整实现**:
- 📋 按照**选项 3**（1-2 周增强）作为快速改进
- 📋 或按照**选项 1**（3-4 周完整实现）达到设计目标

---

**文档创建日期**: 2025-12-22
**审查者**: Claude Code
**下一步**: 根据产品优先级选择实现路径

