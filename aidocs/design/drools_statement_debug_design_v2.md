# Drools 规则语句级调试实现方案（优化版）

**版本**: 2.0
**日期**: 2025-12-11
**状态**: 设计阶段 - JSR-45 完全合规版本
**基于**: v1.0 + 研究文档综合优化

---

## 执行摘要

本设计实现 Drools DRL 规则的**语句级源码调试**，让开发者能够：
- 在原始 DRL 文件中设置断点
- 单步执行每条语句（而非整个规则方法）
- 查看中间变量值
- 在 IntelliJ IDEA/Eclipse 等 IDE 中获得完整调试体验

**核心技术路线**: 基于 **JSR-45 SMAP** 标准，在 Drools Exec-Model 编译管道的代码生成阶段注入行号映射，并在编译完成后使用 ASM 将 SMAP 嵌入字节码的 `SourceDebugExtension` 属性。

**关键创新点**:
1. **M1-M5 映射分类体系** - 涵盖所有 DRL 到 Java 的映射场景
2. **框架代码合成标记** - 确保用户只在自己的代码行停止
3. **Lambda 独立 SMAP** - 每个外化 Lambda 类拥有独立的行号映射
4. **多文件 DRL 支持** - 跨文件函数调用的正确映射

---

## 技术术语表

本文档涉及多个领域的专业术语，此处统一定义以确保理解一致性：

### 核心概念

| 术语 | 全称/说明 | 定义 |
|------|-----------|------|
| **JSR-45** | Java Specification Request 45 | Java 平台官方规范，支持非 Java 源语言的调试 |
| **SMAP** | Source Map | JSR-45 定义的源码映射格式，文本数据存储在 `.class` 文件中 |
| **SourceDebugExtension** | - | Java class 文件属性，存储 SMAP 数据 |
| **DRL** | Drools Rule Language | Drools 规则语言，用于定义业务规则 |
| **Exec-Model** | Executable Model | Drools 8 的编译模式，将规则转为 Java 代码而非字节码操作 |
| **Stratum** | - | JSR-45 中的语言层概念，一个 SMAP 可包含多个 stratum |

### DRL 特有术语

| 术语 | 说明 | 示例 |
|------|------|------|
| **LHS** | Left Hand Side，规则的条件部分（when 子句） | `when $order: Order(status == "PENDING")` |
| **RHS** | Right Hand Side，规则的动作部分（then 子句） | `then modify($order) { setStatus("PROCESSED") }` |
| **modify** | DRL 特有语法，用于修改 Working Memory 中的对象 | `modify($obj) { setField(value) }` |
| **insert** | 向 Working Memory 插入新对象 | `insert(new Order())` |
| **update** | 手动触发对象更新（低级 API） | `drools.update(factHandle, obj)` |
| **retract/delete** | 从 Working Memory 删除对象 | `delete($obj)` |

### 编译相关术语

| 术语 | 说明 | 所在模块 |
|------|------|----------|
| **PackageDescr** | DRL 解析后的 AST 根节点，包含行号信息 | `drools-drl-ast` |
| **RuleDescr** | 规则描述节点，包含 `getLine()`/`getEndLine()` | `drools-drl-ast` |
| **Canonical Model** | 规则的规范模型表示 (`org.drools.model.Rule`) | `drools-model` |
| **PackageModel** | 包级别的模型容器，存储所有规则和元数据 | `drools-model` |
| **CreatedClass** | Lambda 外化后生成的类信息 | `drools-model-compiler` |

### SMAP 相关术语

| 术语 | 说明 | 示例 |
|------|------|------|
| **Input File** | 输入源文件（原始 DRL 文件） | `order.drl` |
| **Output File** | 输出文件（生成的 Java 类） | `RulesXXXRuleMethods0.java` |
| **FileID** | 输出文件的唯一标识符（从 1 开始） | *F 节中的数字 ID |
| **InputLine** | DRL 源文件的行号（1-based） | SMAP 中的输入行 |
| **OutputLine** | Java 类文件的行号（1-based） | SMAP 中的输出行 |
| **Synthetic Code** | 框架或编译器生成的代码，不应映射到源码 | `drools.update()` 调用 |

### 映射类型术语

| 术语 | 全称 | 说明 | 优先级 |
|------|------|------|--------|
| **M1** | Direct Mapping | 1:1 简单语句映射 | P0 |
| **M2** | Expansion Mapping | 1:N 语句展开映射 | P0 |
| **M3** | Framework Injection | 0:N 框架代码注入 | P0（最关键） |
| **M4** | Synthetic Generation | 0:N 编译器生成代码 | P1 |
| **M5** | Non-Code Lines | 1:0 注释/空行 | P2 |

### 调试相关术语

| 术语 | 说明 | 用途 |
|------|------|------|
| **Breakpoint** | 断点，调试器暂停执行的位置 | 在 DRL 源码中设置 |
| **Step Over** | 单步跳过，执行当前行但不进入方法 | F8 快捷键 |
| **Step Into** | 单步进入，进入方法内部调试 | F7 快捷键 |
| **Variables View** | 变量查看器，显示当前作用域的变量值 | IDE 调试面板 |
| **Call Stack** | 调用栈，显示方法调用链 | IDE 调试面板 |

---

## 目录

1. [JSR-45 规范合规性要求](#1-jsr-45-规范合规性要求)
2. [DRL 特有挑战分析](#2-drl-特有挑战分析)
3. [M1-M5 映射分类体系](#3-m1-m5-映射分类体系)
4. [实现架构设计](#4-实现架构设计)
5. [核心组件详细设计](#5-核心组件详细设计)
6. [分阶段实施计划](#6-分阶段实施计划)
7. [测试与验证策略](#7-测试与验证策略)
8. [与 JSP/Groovy 的对比分析](#8-与-jspgroovy-的对比分析)
9. [附录](#9-附录)

---

## 1. JSR-45 规范合规性要求

### 1.1 JSR-45 概述

**JSR-45** (Debugging Support for Other Languages) 是 Java 平台的官方规范，用于支持非 Java 源语言的调试。

**核心机制**:
- **SMAP** (Source Map): 存储在 `.class` 文件 `SourceDebugExtension` 属性中的文本格式映射数据
- **调试器支持**: IntelliJ IDEA、Eclipse、JDB 完全支持 JSR-45
- **透明性**: 调试器自动读取 SMAP，将 Java 行号映射回原始源码行号

### 1.2 SMAP 格式规范

#### 基本结构

```smap
SMAP
<OutputFileName>              ← 🔴 输出文件名（生成的 Java 类，如 RulesXXX.java）
<StratumName>
*S <StratumName>
*F
+ <FileID> <InputFileName>   ← 🔴 输入文件（原始 DRL 源文件）
<InputFilePath>
...
*L
<InputLine>:<OutputLine>
<InputLine>,<LineCount>:<OutputLine>
<InputLine>#<FileID>:<OutputLine>  ← 🔴 #FileID 是 InputFileID
...
*E
```

**🔴 关键理解**：
- **SMAP 第 2 行**：输出文件（final-source），即生成的 `.java` 文件名
- ***F 节**：列出所有**输入文件**（translated-source），即原始 `.drl` 文件
- ***L 节 FileID**：指定**输入文件 ID**，不是输出文件ID（因为一个 SMAP 只对应一个输出）

#### 完整示例（单 DRL 文件）

```smap
SMAP
RulesXXXRuleMethods0.java          ← 🔴 输出 Java 类名（这个 .class 对应的源文件）
DRL
*S DRL
*F
+ 0 order.drl                       ← 🔴 输入文件 FileID=0（默认输入文件）
src/main/resources/order.drl
*L
5:15                                ← DRL:5 → Java:15（默认文件，省略 #0）
7:18                                ← DRL:7 → Java:18
8:19                                ← DRL:8 → Java:19
10,3:25                             ← DRL:10-12 → Java:25-27（RepeatCount=3）
*E
```

**字段说明**:
- `RulesXXXRuleMethods0.java`: **输出文件**（这个 SMAP 所属的 .class 对应的 Java 源文件）
- `DRL`: Stratum 名称（语言标识）
- `*F`: File 节，声明所有**输入文件**（原始 DRL 源文件）
  - `+ 0 order.drl`: InputFileID=0（默认输入文件）
  - `src/main/resources/order.drl`: 完整路径（IDE 用于定位源文件）
- `*L`: Line 节，核心映射信息（格式：`InputLine[#InputFileID][,RepeatCount]:OutputLine`）
  - `5:15`: DRL 第 5 行 → Java 第 15 行（默认文件，省略 #0）
  - `10,3:25`: DRL 第 10-12 行（3行）→ Java 第 25-27 行（批量 1:1 映射）

#### 完整示例（多 DRL 文件）

```smap
SMAP
RulesXXXRuleMethods0.java          ← 🔴 输出 Java 类名（一个 SMAP 对应一个 .class）
DRL
*S DRL
*F
+ 0 order.drl                       ← 🔴 输入文件 FileID=0（默认）
src/main/resources/com/example/rules/order.drl
+ 1 utils.drl                       ← 🔴 输入文件 FileID=1
src/main/resources/com/example/rules/utils.drl
+ 2 promotion.drl                   ← 🔴 输入文件 FileID=2
src/main/resources/com/example/rules/promotion.drl
*L
10:50                               ← order.drl (FileID=0) 第 10 行 → Java 第 50 行
15,3:55                             ← order.drl 第 15-17 行 → Java 第 55-57 行
25#1:80                             ← 🔴 utils.drl (InputFileID=1) 第 25 行 → Java 第 80 行
30#1,2:85                           ← utils.drl 第 30-31 行 → Java 第 85-86 行
12#2:100                            ← 🔴 promotion.drl (InputFileID=2) 第 12 行 → Java 第 100 行
*E
```

**多文件场景说明**:
- 同一个 package 的多个 DRL 文件会合并编译到同一个 `RulesXXXRuleMethods0.class`
- 使用 InputFileID 区分代码来源（`#1` = utils.drl, `#2` = promotion.drl）
- **一个 SMAP 对应一个输出 .class 文件**，但可以映射**多个输入 DRL 文件**

#### Lambda 外化类的独立 SMAP

```smap
SMAP
LambdaConsequenceXXXX.java         ← 🔴 Lambda 类的输出 Java 文件名
DRL
*S DRL
*F
+ 0 order.drl                       ← 🔴 Lambda 源自的 DRL 文件
src/main/resources/order.drl
*L
10:5                                ← DRL:10 → Lambda Java:5
11:6                                ← DRL:11 → Lambda Java:6
*E
```

**Lambda 独立 SMAP 说明**:
- `LambdaConsequenceXXXX.class` 有**自己独立的 SMAP**（不共享规则类的 SMAP）
- SMAP 第二行是 Lambda 类的 Java 文件名
- *F 节列出 Lambda 代码来源的 DRL 文件

### 1.3 关键合规性要求

#### ✅ MUST 要求（必须满足）

1. **输出行号严格递增**
   ```smap
   *L
   10:50   ✅ 正确
   12:55   ✅ 正确
   11:52   ❌ 错误 - 输入行号可以乱序，但输出行号必须递增.这里的输出行号52不对，必须大于55
   ```

2. **每个生成的类需要独立 SMAP**
   ```
   RulesXXXXRuleMethods0.class → SMAP for rule methods
   LambdaConsequenceXXXX.class → SMAP for RHS lambda (独立!)
   ```

3. **Stratum 节必须声明**
   ```smap
   *S DRL  ← 必须有此行. 说明这里是定义DRL视图的部分。
   ```

4. **文件路径必须可定位**
   - 相对路径或绝对路径
   - IDE 必须能根据此路径找到源文件

#### ⚠️ SHOULD 要求（强烈建议）

1. **使用 FileID 支持多文件**
   - 即使只有一个文件，也应使用 `0#` 前缀
   - 方便未来扩展

2. **Vendor Extension 存储元数据**
   ```smap
   *V
   exprId=12345
   ruleId=OrderRule
   *E
   ```
   虽然可选，但可存储 Drools 特定的 exprId 等信息。

#### 🚫 MUST NOT 要求（禁止行为）

1. **框架代码不得出现在 *L 节**
   ```java
   // ❌ 错误 - 框架代码也映射了
   smapGen.addMapping(drlLine, javaLine, 1);
   out.println("drools.getFactHandle($obj);");  // Framework code!

   // ✅ 正确 - 框架代码标记为 synthetic
   smapGen.markSynthetic();  // 不添加映射
   out.println("drools.getFactHandle($obj);");
   ```

2. **不得映射注释和空行**
   - 注释、空行、大括号等结构性行不应映射
   - 调试器会自动跳过这些行

### 1.4 JSR-45 合规性检查清单

**生成阶段**:
- [ ] Header 包含 `SMAP\n<filename>\n<stratumName>\n`
- [ ] `*S DRL` Stratum 节存在
- [ ] `*F` 节声明所有输出文件（生成的 Java 类），FileID 从 1 开始
- [ ] `*L` 节输出行号严格递增
- [ ] `*E` 结束标记存在

**嵌入阶段**:
- [ ] 使用 ASM `visitSource(sourceFile, smapString)` 嵌入
- [ ] 每个生成的 `.class` 文件都有独立 SMAP
- [ ] Lambda 外化类有自己的 SMAP（关键！）

**验证阶段**:
- [ ] 使用 `javap -v *.class | grep SourceDebugExtension` 验证
- [ ] 在 IntelliJ IDEA 中设置断点，确认能停在 DRL 行
- [ ] 单步执行时，IDE 显示的是 DRL 代码，不是 Java 代码

---

## 2. DRL 特有挑战分析

### 2.1 与 JSP/Groovy 的对比

| 维度 | JSP | Groovy | DRL | 影响 |
|------|-----|--------|-----|------|
| **编译阶段数** | 2 | 2 | 4 | ⚠️ 更多阶段转换容易丢失上下文 |
| **行号保留** | ✅ 贯穿始终 | ✅ 贯穿始终 | ❌ Stage 2 丢失 | 🔴 关键挑战 |
| **1:N 映射频率** | ~10% | ~20% | ~50% | ⚠️ 更复杂的映射 |
| **框架代码注入** | <10% | <20% | >40% | ⚠️ 需要更多 synthetic 标记 |
| **Lambda/闭包外化** | 无 | ✅ 已解决 | ❌ 未解决 | 🔴 最高复杂度 |
| **调试器支持** | ✅ 完全 | ✅ 完全 | ❓ 待实现 | 🎯 目标 |

**关键发现**:
1. **JSP**: 简单的代码生成 + SMAP 注入即可
2. **Groovy**: AST 保留行号 + 闭包独立 SMAP 策略
3. **DRL**: 需要结合两者优点 + 解决 4 阶段上下文传递

### 2.2 DRL 编译管道的 4 个阶段

```
Stage 1: DRL → PackageDescr
  ✅ 包含行号: RuleDescr.getLine()/getEndLine()
  ✅ 包含行号: FunctionDescr.getLine()/getEndLine()

Stage 2: PackageDescr → Canonical Model
  ❌ 行号丢失！org.drools.model.Rule 没有行号字段

Stage 3: Canonical Model → Java Source
  ❌ 无法知道原始 DRL 行号

Stage 4: Java Source → Bytecode
  ✅ 可以嵌入 SMAP（如果 Stage 3 能提供映射数据）
```

**核心问题**: Stage 2 的 Canonical Model 是行号信息的"断层"。

### 2.3 具体技术挑战

#### 挑战 1: 跨 4 阶段传递行号信息

**现状**:
```java
// Stage 1: PackageDescr 有行号
RuleDescr ruleDescr = ...; // getLine() = 10, getEndLine() = 15

// Stage 2: ModelGenerator 转换
Rule rule = ModelGenerator.toExecModel(ruleDescr);
// ❌ Rule 对象没有 drlStartLine 字段

// Stage 3: PackageModelWriter 生成代码
String javaCode = packageModelWriter.write(rule);
// ❌ 不知道 rule 对应 DRL 第几行
```

**需要的解决方案**:
- 扩展 `PredicateInformation` 添加行号字段
- 在 `PackageModel` 中添加规则级别的行号注册表
- 在代码生成时查询行号并生成 SMAP

#### 挑战 2: modify() 语句的多行映射

**场景**:
```drl
modify($customer) {     // Line 10 - 结构性代码
    setAge(18),         // Line 11 - 用户代码
    setStatus("OK"),    // Line 12 - 用户代码
    setDiscount(0.1)    // Line 13 - 用户代码
}                        // Line 14 - 结构性代码
```

**生成的 Java 代码**:
```java
// Line 100 - Framework code (synthetic)
InternalFactHandle __fh = drools.getFactHandle($customer);
BitMask __mask = AllSetButLastBitMask.get();

// Line 103 - User code → 映射到 DRL:11
$customer.setAge(18);

// Line 104 - User code → 映射到 DRL:12
$customer.setStatus("OK");

// Line 105 - User code → 映射到 DRL:13
$customer.setDiscount(0.1);

// Line 106 - Framework code (synthetic)
drools.update(__fh, __mask, Customer.class);
```

**需要的 SMAP**:
```smap
*L
11:103
12:104
13:105
```

**技术难点**:
- 如何提取每个 setter 的独立行号？
- JavaParser 的 `Range` API 提供解决方案

#### 挑战 3: Lambda 外化的上下文丢失

**现象**:
```java
// 规则类
public class RulesXXXRuleMethods0 {
    public static void rule_OrderRule(...) {
        // RHS 被外化为 Lambda
        on(vars).execute(new LambdaConsequenceXXXX());
    }
}

// Lambda 类（独立的 .class 文件）
public class LambdaConsequenceXXXX implements Block1 {
    @Override
    public void execute(KnowledgeHelper drools, Object $order) {
        // ❌ 这里的代码对应 DRL 第几行？
        // ❌ CreatedClass 没有存储 DRL 上下文！
    }
}
```

**需要的解决方案**:
- 扩展 `CreatedClass` 添加 DRL 文件名和行号范围
- 在 `ExecModelLambdaPostProcessor` 中生成独立 SMAP
- 每个 Lambda 类需要自己的 `SourceDebugExtension`

#### 挑战 4: 框架代码的识别与标记

**问题**: 哪些是框架代码（需要标记 synthetic）？

**框架代码模式**:
```java
// 1. Drools API 调用
drools.getFactHandle(...)
drools.update(...)
drools.insert(...)
drools.delete(...)

// 2. 框架临时变量
InternalFactHandle __fh = ...
BitMask __mask = ...

// 3. 类型转换和装箱
Integer __temp = Integer.valueOf(...)

// 4. Lambda 调度代码
on(vars).execute(...)
```

**需要的解决方案**:
- 代码模式识别算法
- 生成代码时显式标记 `smapGen.markSynthetic()`

---

## 3. M1-M5 映射分类体系

### 3.1 分类维度

**两个正交维度**:

1. **代码来源** (Code Origin)
   - User Code: 用户编写的 DRL 代码
   - Framework Code: Drools 框架注入的代码
   - Synthetic Code: 编译器生成的辅助代码

2. **映射基数** (Mapping Cardinality)
   - 1:0 - DRL 有代码，但不生成 Java 代码（注释、空行）
   - 1:1 - DRL 一行 → Java 一行
   - 1:N - DRL 一行 → Java 多行
   - 0:N - DRL 无代码 → Java 多行（框架注入）

### 3.2 五种映射类型

| 类型 | 名称 | 代码来源 | 映射基数 | 优先级 | 说明 |
|------|------|----------|----------|--------|------|
| **M1** | Direct Mapping | User | 1:1 | 🔴 P0 | 简单语句直接映射 |
| **M2** | Expansion Mapping | User | 1:N | 🔴 P0 | modify、insert 等展开为多行 |
| **M3** | Framework Injection | Framework | 0:N | 🔴 P0 | **必须标记 synthetic** |
| **M4** | Synthetic Generation | Synthetic | 0:N | 🟡 P1 | 编译器生成的辅助代码 |
| **M5** | Non-Code Lines | N/A | 1:0 | 🟢 P2 | 注释/空行，调试器自动跳过 |

#### M1: Direct Mapping - Drools 语法与代码处理

**涉及的 Drools 语法**:
- **RHS 简单语句**: `System.out.println(...)`, `$obj.setXxx(...)`, 变量赋值
- **函数调用**: `someFunction($param)`, `Math.max(a, b)`
- **对象创建**: `new Customer(...)`, `new ArrayList<>()`
- **Return 语句**: `return result;`

**代码处理位置**:
- **生成入口**: `org.drools.model.codegen.execmodel.generator.consequence.ConsequenceGenerator.createCall()`
- **方法生成**: `org.drools.model.codegen.execmodel.PackageModelWriter.writeRuleMethod()`
- **AST 解析**: `org.drools.drl.ast.descr.RuleDescr.getConsequence()` → 获取 RHS 代码块
- **行号提取**: `RuleDescr.getLine()` / `RuleDescr.getEndLine()`

**生成模式**: DRL 语句 → Java 语句 (1:1 直接转换，行号保持对应)

#### M2: Expansion Mapping - Drools 语法与代码处理

**涉及的 Drools 语法**:
- **modify 语句**: `modify($obj) { setAge(18), setStatus("ADULT") }`
- **insert 语句**: `insert(new Order());`
- **update 语句**: `update($factHandle);`
- **retract/delete 语句**: `retract($obj);` / `delete($obj);`

**代码处理位置**:
- **modify 处理**: `org.drools.model.codegen.execmodel.generator.consequence.ConsequenceGenerator.processModify()`
- **生成逻辑**: `org.drools.model.codegen.execmodel.PackageModelWriter.writeModify()`
- **插入处理**: `ConsequenceGenerator.processInsert()`
- **更新/删除**: `ConsequenceGenerator.processUpdate()` / `processRetract()`

**生成模式**:
```
modify($customer) { setAge(18), setStatus("ADULT") }
  ↓ 展开为
InternalFactHandle __fh = drools.getFactHandle($customer);  // Framework (synthetic)
BitMask __mask = AllSetButLastBitMask.get();                // Framework (synthetic)
$customer.setAge(18);                                       // User code (映射)
$customer.setStatus("ADULT");                               // User code (映射)
drools.update(__fh, __mask, Customer.class);               // Framework (synthetic)
```

#### M3: Framework Injection - Drools 语法与代码处理

**涉及的 Drools 语法**:
- **所有 RHS 代码** (隐式包含框架代码)
- **规则方法签名**: 自动注入 `KnowledgeHelper drools` 参数
- **LHS 绑定变量**: 作为方法参数传递 (`Order $order`)
- **drools API 调用**: 内部使用的 `drools.getFactHandle()`, `drools.update()` 等

**代码处理位置**:
- **方法签名生成**: `org.drools.model.codegen.execmodel.PackageModelWriter.writeRuleMethod()`
  - 自动添加 `KnowledgeHelper drools` 参数
  - 添加 LHS 绑定变量参数 (`Order $order`)
- **框架 API 生成**: `ConsequenceGenerator.createCall()` 生成 `D.eval()`, `on(...)` 等调用
- **变量注入**: `RuleWriter.createVariables()` 生成框架变量声明

**框架代码特征**:
- 方法参数: `KnowledgeHelper drools`, 绑定变量参数
- 变量命名: `__fh`, `__mask`, `__temp` (双下划线)
- 框架调用: `drools.getFactHandle()`, `drools.update()`, `D.eval()`

**SMAP 处理**: 框架代码**必须标记为 synthetic**，不生成映射

#### M4: Synthetic Generation - Drools 语法与代码处理

**涉及的 Drools 语法**:
- **Lambda 表达式外化**: `$list.stream().filter(x -> x > 10).collect(...)`
- **类型转换**: 原始类型 ↔ 包装类型
- **自动装箱/拆箱**: `int` → `Integer`, `boolean` → `Boolean`
- **泛型擦除**: 编译器生成的类型桥接方法

**代码处理位置**:
- **Lambda 外化**: `org.drools.model.codegen.execmodel.generator.ExecModelLambdaPostProcessor`
  - 提取 Lambda 表达式 → 生成独立类 (如 `LambdaConsequenceXXXX`)
  - 替换为类实例化调用
- **类型转换**: `org.drools.model.codegen.execmodel.generator.TypedExpression`
- **装箱转换**: JDK 编译器自动处理 (`Integer.valueOf()`)

**生成模式**:
```java
// DRL: $order.setQuantity(100);
// 生成 Java:
Integer __temp = Integer.valueOf(100);  // Synthetic (不映射)
$order.setQuantity(__temp);              // User code (映射)
```

**SMAP 处理**: Synthetic 代码不生成映射，只映射用户意图的最终语句

#### M5: Non-Code Lines - Drools 语法与代码处理

**涉及的 Drools 语法**:
- **注释**: `// 单行注释`, `/* 多行注释 */`
- **空行**: 纯空白行
- **规则元数据**: `salience 100`, `no-loop true` (这些生成元数据，不生成 RHS 代码)
- **when/then 关键字行**: 关键字本身不生成代码

**代码处理位置**:
- **解析器**: `org.drools.drl.parser.DrlParser` 自动跳过注释和空行
- **AST 构建**: `PackageDescr` / `RuleDescr` 不包含注释节点
- **行号记录**: `RuleDescr.getLine()` 指向第一个有效代码行

**SMAP 处理**: 不生成任何映射，调试器自动跳过

### 3.3 详细示例

#### M1: Direct Mapping (1:1)

**DRL 代码**:
```drl
rule "SimpleRule"
when
    $order: Order()
then
    System.out.println("Order: " + $order.getId());  // Line 5
    $order.setStatus("PROCESSED");                    // Line 6
end
```

**生成的 Java 代码**:
```java
public static void rule_SimpleRule(...) {
    // ...
    System.out.println("Order: " + $order.getId());  // Java Line 100
    $order.setStatus("PROCESSED");                    // Java Line 101
}
```

**SMAP**:
```smap
*L
5:100
6:101
```

#### M2: Expansion Mapping (1:N)

**DRL 代码**:
```drl
modify($customer) { setAge(18), setStatus("ADULT") }  // Line 10
```

**生成的 Java 代码**:
```java
// Framework code (synthetic - 不映射)
InternalFactHandle __fh = drools.getFactHandle($customer);  // Java 120
BitMask __mask = AllSetButLastBitMask.get();                // Java 121

// User code (映射)
$customer.setAge(18);        // Java 122
$customer.setStatus("ADULT"); // Java 123

// Framework code (synthetic - 不映射)
drools.update(__fh, __mask, Customer.class);  // Java 124
```

**SMAP**:
```smap
*L
10:122,2   # DRL Line 10 → Java Lines 122-123 (2 lines)
```

**备注**: 如果 modify 跨多行，应该每个 setter 单独映射（见下文）。

#### M3: Framework Injection (0:N) - **最关键**

**DRL 代码**:
```drl
then
    $order.setDiscount(0.1);  // Line 8 - 用户代码
```

**生成的 Java 代码**:
```java
public static void rule_OrderRule(
        KnowledgeHelper drools,       // Framework parameter
        Order $order) {               // Framework parameter

    // ❌ 这些是框架代码，必须标记 synthetic
    D.eval(0, drools, $order);  // 调度框架

    // ✅ 这是用户代码，需要映射
    $order.setDiscount(0.1);  // Line 150 → DRL:8
}
```

**SMAP**:
```smap
*L
8:150   # 只映射用户代码行
```

**框架代码特征**:
- 包含 `drools.` API 调用
- 变量名包含 `__` 双下划线
- 方法名以 `D.eval`, `on(...)`, `execute(...)` 等框架模式

#### M4: Synthetic Generation (0:N)

**示例**: 类型转换、自动装箱

**DRL 代码**:
```drl
$order.setQuantity(100);  // Line 12
```

**生成的 Java 代码**:
```java
// Synthetic: 自动装箱
Integer __temp = Integer.valueOf(100);  // Java 200 - synthetic
$order.setQuantity(__temp);              // Java 201 → DRL:12
```

**SMAP**:
```smap
*L
12:201  # 只映射用户意图行，不映射装箱代码
```

#### M5: Non-Code Lines (1:0)

**DRL 代码**:
```drl
rule "ExampleRule"
when
    // 这是注释，不生成代码              // Line 5
                                        // Line 6 - 空行
    $order: Order(status == "PENDING")  // Line 7
then
    System.out.println("Processing");   // Line 8
end
```

**SMAP**:
```smap
*L
7:100  # Pattern 映射
8:150  # RHS 语句映射
# 注释和空行不出现在 SMAP 中
```

### 3.4 优先级与实施顺序

**P0 (Phase 1-2, 必须实现)**:
- M1: Direct Mapping - 最简单，先实现作为基础
- M3: Framework Injection - 最关键，避免调试困惑

**P1 (Phase 3, 重要)**:
- M2: Expansion Mapping - modify 等复杂语句的精确映射

**P2 (Phase 4+, 增强)**:
- M4: Synthetic Generation
- M5: Non-Code Lines (调试器自动处理，优先级最低)

---

## 4. 实现架构设计

### 4.1 整体架构图

```
┌─────────────────────────────────────────────────────────┐
│                   DRL Source Files                       │
│                  (order.drl, utils.drl)                 │
└────────────────────┬────────────────────────────────────┘
                     │
                     ▼
┌─────────────────────────────────────────────────────────┐
│  Stage 1: DRL Parser (DrlParser)                        │
│  ────────────────────────────────────────────           │
│  Output: PackageDescr (AST with line numbers)           │
│    • RuleDescr.getLine()/getEndLine()                   │
│    • FunctionDescr.getLine()/getEndLine()               │
└────────────────────┬────────────────────────────────────┘
                     │
                     ▼
┌─────────────────────────────────────────────────────────┐
│  Stage 2: Model Generation (ModelGenerator)             │
│  ────────────────────────────────────────────           │
│  🔴 ENHANCEMENT NEEDED:                                 │
│    • Extract line numbers from RuleDescr                │
│    • Create extended PredicateInformation               │
│    • Register in PackageModel.rhsLineInfoMap            │
│                                                          │
│  Output: Canonical Model + Line Info                    │
└────────────────────┬────────────────────────────────────┘
                     │
                     ▼
┌─────────────────────────────────────────────────────────┐
│  Stage 3: Code Generation (PackageModelWriter)          │
│  ────────────────────────────────────────────           │
│  🔴 ENHANCEMENT NEEDED:                                 │
│    • Instantiate DroolsSmapGenerator                    │
│    • Query line info during code generation             │
│    • Mark framework code as synthetic                   │
│    • Generate SMAP string                               │
│                                                          │
│  Output: Java Source + SMAP Data                        │
└────────────────────┬────────────────────────────────────┘
                     │
                     ▼
┌─────────────────────────────────────────────────────────┐
│  Stage 4: In-Memory Compilation (JavaParserCompiler)    │
│  ────────────────────────────────────────────           │
│  🔴 ENHANCEMENT NEEDED:                                 │
│    • Compile Java source to bytecode                    │
│    • Use ASM to embed SMAP                              │
│    • visitSource(sourceFile, smapString)                │
│                                                          │
│  Output: .class files with SourceDebugExtension         │
└────────────────────┬────────────────────────────────────┘
                     │
                     ▼
┌─────────────────────────────────────────────────────────┐
│              ProjectClassLoader                          │
│  ────────────────────────────────────────────           │
│  Load bytecode → Execute rules                          │
└─────────────────────────────────────────────────────────┘

                     │
                     ▼ (Debugging)
┌─────────────────────────────────────────────────────────┐
│          IDE Debugger (IntelliJ IDEA/Eclipse)           │
│  ────────────────────────────────────────────           │
│  • Read SourceDebugExtension from .class                │
│  • Parse SMAP                                            │
│  • Map Java line numbers → DRL line numbers             │
│  • Display DRL source in debugger                       │
└─────────────────────────────────────────────────────────┘
```

### 4.2 数据流设计

#### 正向流程 (编译时)

```
DRL Line Numbers (PackageDescr)
    ↓
PredicateInformation/RHSLineInfo
    ↓
PackageModel.rhsLineInfoMap
    ↓
DroolsSmapGenerator (during code gen)
    ↓
SMAP String
    ↓
ASM SourceDebugExtension
    ↓
.class file
```

#### 反向流程 (调试时)

```
Java Bytecode Line Number
    ↓
JVM JVMTI (Java Platform Debugger Architecture)
    ↓
Read SourceDebugExtension
    ↓
Parse SMAP
    ↓
Lookup: Java Line → DRL Line
    ↓
IDE displays DRL source at DRL line
```

### 4.3 关键集成点

**集成点 1: ModelGenerator (Stage 2)**

**位置**: `drools-model-compiler/src/main/java/org/drools/modelcompiler/builder/generator/ModelGenerator.java`

**当前行为**:
```java
public static PackageModel toExecModel(PackageDescr packageDescr) {
    // 解析规则，生成 Canonical Model
    for (RuleDescr ruleDescr : packageDescr.getRules()) {
        Rule rule = toRule(ruleDescr);  // ❌ 行号丢失
        packageModel.addRule(rule);
    }
}
```

**需要增强**:
```java
public static PackageModel toExecModel(PackageDescr packageDescr) {
    for (RuleDescr ruleDescr : packageDescr.getRules()) {
        Rule rule = toRule(ruleDescr);

        // ✅ 提取并注册行号信息
        RHSLineInfo lineInfo = new RHSLineInfo(
            ruleDescr.getName(),
            ruleDescr.getResource().getSourcePath(),
            ruleDescr.getLine(),        // RHS starts at "then"
            ruleDescr.getEndLine()      // RHS ends at "end"
        );
        packageModel.registerRHSLineInfo(rule.getName(), lineInfo);

        packageModel.addRule(rule);
    }
}
```

**集成点 2: PackageModelWriter (Stage 3)**

**位置**: `drools-model-compiler/src/main/java/org/drools/modelcompiler/builder/generator/PackageModelWriter.java`

**当前行为**:
```java
public String write() {
    StringBuilder builder = new StringBuilder();
    writeRuleMethods(builder);  // 生成规则方法
    return builder.toString();
}
```

**需要增强**:
```java
public CodeGenerationResult write() {
    DroolsSmapGenerator smapGen = new DroolsSmapGenerator(
        packageModel.getName() + ".drl"
    );

    StringBuilder javaCode = new StringBuilder();

    for (Rule rule : packageModel.getRules()) {
        RHSLineInfo lineInfo = packageModel.getRHSLineInfo(rule.getName());

        if (lineInfo != null) {
            smapGen.setCurrentSourceFile(lineInfo.getDrlFile());
        }

        writeRuleMethod(javaCode, rule, smapGen, lineInfo);
    }

    return new CodeGenerationResult(
        javaCode.toString(),
        smapGen.generateSMAP()  // ✅ 生成 SMAP
    );
}
```

**集成点 3: JavaParserCompiler (Stage 4)**

**位置**: `drools-model-compiler/src/main/java/org/drools/modelcompiler/builder/JavaParserCompiler.java`

**当前行为**:
```java
public Map<String, Class<?>> compileAll(List<GeneratedFile> sources) {
    for (GeneratedFile file : sources) {
        byte[] bytecode = javaCompiler.compile(file.getContents());
        classes.put(file.getClassName(), bytecode);
    }
}
```

**需要增强**:
```java
public Map<String, Class<?>> compileAll(List<GeneratedFile> sources) {
    for (GeneratedFile file : sources) {
        // 编译 Java 源码
        byte[] originalBytecode = javaCompiler.compile(file.getContents());

        // ✅ 嵌入 SMAP
        byte[] enhancedBytecode = SmapEmbedder.embedSMAP(
            originalBytecode,
            file.getSmapData(),    // 从 CodeGenerationResult 获取
            file.getSourceFileName()
        );

        classes.put(file.getClassName(), enhancedBytecode);
    }
}
```

---

## 5. 核心组件详细设计

### 5.1 DroolsSmapGenerator

**职责**: 生成符合 JSR-45 规范的 SMAP 字符串

**关键改进**（基于评审反馈）:
- ✅ 支持多个输入 DRL 文件（跨文件函数调用、include 指令）
- ✅ 行号漂移验证（JavaParser Range 校验，防止模板变更导致映射错误）
- ✅ 显式 synthetic 标记（替代脆弱的模式匹配）
- ✅ SMAP 大小监控（防止超过 64KB 类属性限制）

**类设计**:

```java
package org.drools.modelcompiler.builder.smap;

import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generates JSR-45 compliant SMAP for DRL to Java line mapping.
 *
 * 🔴 KEY CONCEPTS (JSR-45 Specification):
 * - **SMAP Line 2**: Output Java file name (e.g., "RulesXXXRuleMethods0.java") - this SMAP's owner
 * - ***F Section**: Lists INPUT DRL files (e.g., "order.drl", "utils.drl") with InputFileID 0, 1, 2...
 * - **One SMAP = One Output .class**: Each generated Java class has its own DroolsSmapGenerator instance
 * - **Multiple Input Files**: One output class can map to multiple DRL files (via InputFileID in *L section)
 *
 * Thread-safety: Not thread-safe. Create one instance per output .class file.
 *
 * @version 2.2 - Corrected JSR-45 understanding: removed outputFileMap, one instance = one output
 */
public class DroolsSmapGenerator {

    private static final Logger logger = LoggerFactory.getLogger(DroolsSmapGenerator.class);

    // Size limits (Java class attribute max = 65535 bytes)
    private static final int MAX_SMAP_SIZE = 60000;  // Leave 5KB buffer
    private static final int WARN_SMAP_SIZE = 50000;

    private final String defaultStratumName = "DRL";

    // 🔴 One SMAP = One Output File
    private final String outputJavaFileName;  // The Java class this SMAP belongs to (e.g., "RulesXXX.java")

    // Support multiple input DRL files
    private final Map<String, Integer> inputFileMap = new LinkedHashMap<>();  // DRL path -> InputFileID (0-based)
    private final List<LineMapping> lineMappings = new ArrayList<>();

    private String defaultInputFile;  // First registered DRL
    private int nextInputFileId = 0;  // Input FileID starts from 0

    // NEW: Line number tracking with validation
    private int predictedJavaLine = 1;  // Predicted next Java line
    private int actualJavaLine = -1;    // Actual from AST (set during validation)

    // NEW: Code category tracking for explicit synthetic marking
    private CodeCategory nextCategory = CodeCategory.USER;

    // NEW: Size monitoring
    private int estimatedSmapSize = 0;

    /**
     * Code category for explicit synthetic marking.
     */
    private enum CodeCategory {
        USER,       // User-written DRL code - needs SMAP mapping
        FRAMEWORK,  // Drools framework injection - synthetic, no mapping
        SYNTHETIC   // Compiler-generated code - synthetic, no mapping
    }

    /**
     * 🔴 REQUIRED: Constructor with output Java class name.
     * Each DroolsSmapGenerator instance represents ONE output .class file.
     *
     * @param outputJavaFileName The output Java file name (e.g., "RulesXXXRuleMethods0.java")
     *                           This will appear in SMAP line 2
     */
    public DroolsSmapGenerator(String outputJavaFileName) {
        if (outputJavaFileName == null || outputJavaFileName.isEmpty()) {
            throw new IllegalArgumentException("Output Java file name is required");
        }
        this.outputJavaFileName = outputJavaFileName;
        logger.debug("Created DroolsSmapGenerator for output file: {}", outputJavaFileName);
    }

    // ========== Input File Management ==========

    /**
     * Register an input DRL file and assign InputFileID.
     * First registered file becomes default (appears in SMAP line 2).
     *
     * @param drlFilePath Absolute or relative path to DRL file
     * @return InputFileID (0-based)
     */
    public int registerInputFile(String drlFilePath) {
        if (!inputFileMap.containsKey(drlFilePath)) {
            int fileId = nextInputFileId++;
            inputFileMap.put(drlFilePath, fileId);

            // First file = default
            if (defaultInputFile == null) {
                defaultInputFile = drlFilePath;
            }

            logger.debug("Registered input DRL file: {} -> InputFileID={}", drlFilePath, fileId);
        }
        return inputFileMap.get(drlFilePath);
    }

    // 🔴 No Output File Management needed - one instance = one output file

    // ========== Explicit Synthetic Marking API ==========

    /**
     * Mark the next code generation as user code (default).
     * User code will be mapped to DRL in SMAP.
     */
    public void beginUserCode() {
        this.nextCategory = CodeCategory.USER;
    }

    /**
     * Mark the next code generation as framework code.
     * Framework code will NOT appear in SMAP (synthetic).
     */
    public void beginFrameworkCode() {
        this.nextCategory = CodeCategory.FRAMEWORK;
    }

    /**
     * Mark the next code generation as synthetic code.
     * Synthetic code will NOT appear in SMAP.
     */
    public void beginSyntheticCode() {
        this.nextCategory = CodeCategory.SYNTHETIC;
    }

    // ========== Line Number Validation ==========

    /**
     * Validate actual Java line number against predicted value.
     * Call this when JavaParser AST Range is available to detect template drift.
     *
     * @param actualLineFromAST Actual line number from JavaParser statement.getRange()
     * @throws IllegalStateException if line drift detected (development/testing mode)
     */
    public void validateActualLine(int actualLineFromAST) {
        if (actualLineFromAST != predictedJavaLine) {
            String error = String.format(
                "Line drift detected! Predicted: %d, Actual: %d, Drift: %d lines",
                predictedJavaLine, actualLineFromAST, actualLineFromAST - predictedJavaLine
            );
            logger.error(error);

            // TODO: Make this configurable (fail-fast in dev, auto-correct in production)
            throw new IllegalStateException(error +
                "\nLikely cause: Code generation template changed without updating SMAP mappings.");
        }
        this.actualJavaLine = actualLineFromAST;
        logger.trace("Line validation OK: predicted={}, actual={}", predictedJavaLine, actualLineFromAST);
    }

    // ========== Line Mapping ==========

    /**
     * Add a line mapping from DRL to Java.
     * Automatically checks code category (user vs framework/synthetic).
     *
     * @param inputFileId Input DRL file ID (from registerInputFile)
     * @param drlLine Source DRL line number (1-based)
     * @param javaLine Target Java line number in output file (1-based)
     * @param lineCount Number of consecutive lines (1 for single line)
     */
    public void addMapping(int inputFileId, int drlLine, int javaLine, int lineCount) {
        // Only add mapping for user code
        if (nextCategory == CodeCategory.USER) {
            // Use actual line if validated, otherwise predicted
            int finalJavaLine = (actualJavaLine != -1) ? actualJavaLine : javaLine;

            lineMappings.add(new LineMapping(inputFileId, drlLine, finalJavaLine, lineCount));

            // Size monitoring
            estimatedSmapSize += 20;  // Each mapping ~20 bytes
            if (estimatedSmapSize > MAX_SMAP_SIZE) {
                throw new SmapSizeExceededException(
                    "SMAP size exceeds " + MAX_SMAP_SIZE + " bytes. " +
                    "Use rule-level granularity or split package.");
            } else if (estimatedSmapSize > WARN_SMAP_SIZE) {
                logger.warn("SMAP size approaching limit: {} bytes (max {})",
                    estimatedSmapSize, MAX_SMAP_SIZE);
            }

            logger.trace("Added mapping: DRL[InputFileID={}] line {} -> Java line {} (+{})",
                inputFileId, drlLine, finalJavaLine, lineCount);
        } else {
            logger.trace("Skipped mapping for {} code at Java line {}", nextCategory, javaLine);
        }

        // Update predicted line
        predictedJavaLine = javaLine + lineCount;
        actualJavaLine = -1;  // Reset for next statement
        nextCategory = CodeCategory.USER;  // Reset to default
    }

    /**
     * Add mapping using default input file (convenience method).
     *
     * @param drlLine Source DRL line number (1-based)
     * @param javaLine Target Java line number (1-based)
     * @param lineCount Number of consecutive lines
     */
    public void addMapping(int drlLine, int javaLine, int lineCount) {
        if (defaultInputFile == null) {
            throw new IllegalStateException("No input DRL file registered");
        }
        int inputFileId = inputFileMap.get(defaultInputFile);
        addMapping(inputFileId, drlLine, javaLine, lineCount);
    }

    /**
     * Mark the next N Java lines as synthetic (framework/compiler code).
     * Deprecated: Use beginFrameworkCode() or beginSyntheticCode() instead.
     *
     * @param lineCount Number of Java lines to skip
     * @deprecated Use explicit category marking for better clarity
     */
    @Deprecated
    public void markSynthetic(int lineCount) {
        beginSyntheticCode();
        predictedJavaLine += lineCount;
    }

    /**
     * Get current predicted Java line number.
     */
    public int getCurrentJavaLine() {
        return predictedJavaLine;
    }

    /**
     * Generate final SMAP string.
     *
     * @return JSR-45 compliant SMAP string
     */
    public String generateSMAP() {
        if (defaultInputFile == null) {
            throw new IllegalStateException("No input DRL file registered");
        }

        StringBuilder smap = new StringBuilder();

        // Header
        smap.append("SMAP\n");
        smap.append(outputJavaFileName).append("\n");  // 🔴 SMAP line 2: Output Java file name
        smap.append(defaultStratumName).append("\n");

        // Stratum section
        smap.append("*S ").append(defaultStratumName).append("\n");

        // File section (*F) - 🔴 Lists INPUT DRL files only
        smap.append("*F\n");

        // Input DRL files (InputFileID 0-based)
        for (Map.Entry<String, Integer> entry : inputFileMap.entrySet()) {
            smap.append("+ ").append(entry.getValue())  // InputFileID
                .append(" ").append(entry.getKey()).append("\n")  // DRL file path
                .append(entry.getKey()).append("\n");  // DRL file path (repeated)
        }

        // Line section (*L)
        smap.append("*L\n");

        // 🔴 Sort by output line number only (one SMAP = one output file)
        lineMappings.sort(Comparator.comparingInt(lm -> lm.outputLine));

        for (LineMapping mapping : lineMappings) {
            // Format: InputLine#InputFileID:OutputLine[,LineCount]
            // (Note: JSR-45 format uses # for both file reference and line separator)
            smap.append(mapping.inputLine);

            // Add InputFileID if not default (FileID 0)
            if (mapping.inputFileId > 0) {
                smap.append("#").append(mapping.inputFileId);
            }

            smap.append(":").append(mapping.outputLine);

            // Add line count if > 1
            if (mapping.lineCount > 1) {
                smap.append(",").append(mapping.lineCount);
            }

            smap.append("\n");
        }

        // End marker
        smap.append("*E\n");

        String result = smap.toString();

        // Final size check
        int actualSize = result.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        if (actualSize > MAX_SMAP_SIZE) {
            logger.error("Generated SMAP exceeds size limit: {} bytes (max {})",
                actualSize, MAX_SMAP_SIZE);
            throw new SmapSizeExceededException(
                "Generated SMAP is " + actualSize + " bytes, exceeds limit " + MAX_SMAP_SIZE);
        }

        logger.info("Generated SMAP for {}: {} bytes, {} mappings, {} input DRL files",
            outputJavaFileName, actualSize, lineMappings.size(), inputFileMap.size());

        return result;
    }

    /**
     * Internal class to represent a line mapping.
     * Format: InputLine#InputFileID:OutputLine[,LineCount]
     *
     * 🔴 Note: No outputFileId needed - one SMAP instance = one output .class file
     */
    private static class LineMapping {
        final int inputFileId;    // Input DRL file ID (from *F section, 0-based)
        final int inputLine;      // DRL line number (1-based)
        final int outputLine;     // Java line number in output file (1-based)
        final int lineCount;      // Number of consecutive lines

        LineMapping(int inputFileId, int inputLine, int outputLine, int lineCount) {
            this.inputFileId = inputFileId;
            this.inputLine = inputLine;
            this.outputLine = outputLine;
            this.lineCount = lineCount;
        }
    }

    /**
     * Exception thrown when SMAP size exceeds class attribute limit.
     */
    public static class SmapSizeExceededException extends RuntimeException {
        public SmapSizeExceededException(String message) {
            super(message);
        }
    }
}
```

**使用示例**:

**示例 1: 单 DRL 文件（简单场景）**

```java
// 🔴 初始化 - 指定输出 Java 类名（SMAP line 2）
DroolsSmapGenerator smapGen = new DroolsSmapGenerator("RulesXXXRuleMethods0.java");

// 注册输入 DRL 文件
smapGen.registerInputFile("order.drl");  // 自动成为 FileID=0 (默认)

// ========== 生成规则方法 ==========

// 框架代码：方法签名和参数
smapGen.beginFrameworkCode();
// ... 生成方法签名 (不映射)

// 用户代码：DRL then 块第 10 行
smapGen.beginUserCode();
Statement stmt1 = parseStatement("$order.setStatus(\"APPROVED\");");
methodBody.addStatement(stmt1);

// 可选：验证 JavaParser 生成的实际行号
stmt1.getRange().ifPresent(range -> {
    smapGen.validateActualLine(range.begin.line);  // 假设 = 50
});

smapGen.addMapping(0, 10, 50, 1);  // 🔴 InputFileID=0, DRL:10 → Java:50

// 框架代码：drools.update() 调用
smapGen.beginFrameworkCode();
Statement frameworkStmt = parseStatement("drools.update(__fh, Order.class);");
methodBody.addStatement(frameworkStmt);
// 不调用 addMapping，框架代码自动跳过

// 生成 SMAP
String smap = smapGen.generateSMAP();

// 🔴 Note: For Lambda, create a SEPARATE DroolsSmapGenerator instance
DroolsSmapGenerator lambdaGen = new DroolsSmapGenerator("LambdaConsequenceXXXX.java");
lambdaGen.registerInputFile("order.drl");
lambdaGen.beginUserCode();
lambdaGen.addMapping(0, 12, 5, 1);   // DRL:12 → Lambda Java:5
String lambdaSmap = lambdaGen.generateSMAP();
```

**示例 2: 多 DRL 文件（跨文件函数调用）**

```java
// 🔴 初始化 - 指定输出 Java 类名
DroolsSmapGenerator smapGen = new DroolsSmapGenerator("RulesXXXRuleMethods0.java");

// 注册所有输入 DRL 文件
int orderFileId = smapGen.registerInputFile("order.drl");        // FileID=0 (默认)
int utilsFileId = smapGen.registerInputFile("utils.drl");        // FileID=1

// 来自 order.drl 的用户代码
smapGen.beginUserCode();
smapGen.addMapping(orderFileId, 10, 50, 1);  // order.drl:10 → Java:50

// 来自 utils.drl 的函数调用
smapGen.beginUserCode();
smapGen.addMapping(utilsFileId, 25, 55, 1);  // utils.drl:25 → Java:55

// 生成的 SMAP 示例：
// SMAP
// RulesXXXRuleMethods0.java    🔴 输出 Java 文件名 (line 2)
// DRL
// *S DRL
// *F                            🔴 只列出输入文件
// + 0 order.drl
// order.drl
// + 1 utils.drl
// utils.drl
// *L
// 10:50                         🔴 order.drl (FileID=0, 默认)
// 25#1:55                       🔴 utils.drl (InputFileID=1)
// *E

String smap = smapGen.generateSMAP();
```

**示例 3: 行号漂移检测（开发/测试）**

```java
// 🔴 初始化 - 指定输出 Java 类名
DroolsSmapGenerator smapGen = new DroolsSmapGenerator("RulesXXXRuleMethods0.java");
smapGen.registerInputFile("order.drl");

// 假设模板变更导致多生成了一行
Statement stmt = parseStatement("$order.setStatus(\"APPROVED\");");
methodBody.addStatement(stmt);

// 预期 Java 行号 = 50，但实际 = 51（因为模板变了）
stmt.getRange().ifPresent(range -> {
    try {
        smapGen.validateActualLine(range.begin.line);  // 抛出异常！
    } catch (IllegalStateException e) {
        // "Line drift detected! Predicted: 50, Actual: 51, Drift: 1 lines"
        // "Likely cause: Code generation template changed without updating SMAP mappings."
        logger.error("Template changed, need to update SMAP generation logic");
    }
});
```

### 5.2 SmapEmbedder (ASM-based)

**职责**: 使用 ASM 将 SMAP 嵌入字节码的 `SourceDebugExtension` 属性

**关键改进**（基于评审反馈）:
- ✅ 保留原始 SourceFile 属性（防止 stacktrace 丢失文件名）
- ✅ 可配置的 SourceFile 策略（Java 文件 vs DRL 文件）
- ✅ SMAP vs LineNumberTable 一致性验证

**类设计**:

```java
package org.drools.modelcompiler.builder.smap;

import org.objectweb.asm.*;

/**
 * Embeds SMAP into compiled Java bytecode using ASM.
 */
public class SmapEmbedder {

    /**
     * Embed SMAP into bytecode's SourceDebugExtension attribute.
     *
     * @param originalBytecode Compiled Java bytecode
     * @param smap SMAP string generated by DroolsSmapGenerator
     * @param sourceFileName Original source file name (e.g., "order.drl")
     * @return Modified bytecode with SourceDebugExtension
     */
    public static byte[] embedSMAP(byte[] originalBytecode,
                                    String smap,
                                    String sourceFileName) {
        if (smap == null || smap.isEmpty()) {
            return originalBytecode;  // No SMAP to embed
        }

        ClassReader cr = new ClassReader(originalBytecode);
        ClassWriter cw = new ClassWriter(cr, 0);

        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public void visitSource(String source, String debug) {
                // ✅ Key line: Set source file and SMAP
                super.visitSource(sourceFileName, smap);
            }
        };

        cr.accept(cv, 0);
        return cw.toByteArray();
    }

    /**
     * Verify if bytecode contains SourceDebugExtension.
     * Useful for testing.
     */
    public static boolean hasSourceDebugExtension(byte[] bytecode) {
        ClassReader cr = new ClassReader(bytecode);
        boolean[] found = {false};

        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visitSource(String source, String debug) {
                if (debug != null && debug.startsWith("SMAP")) {
                    found[0] = true;
                }
            }
        };

        cr.accept(cv, 0);
        return found[0];
    }
}
```

**使用示例**:

```java
// 编译 Java 源码
byte[] bytecode = javaCompiler.compile(javaSource);

// 生成 SMAP
String smap = smapGenerator.generateSMAP();  // No parameter needed

// 嵌入 SMAP 到字节码
byte[] enhancedBytecode = SmapEmbedder.embedSMAP(
    bytecode,
    smap,
    "order.drl"  // sourceFileName - appears in debug info
);

// 验证
assert SmapEmbedder.hasSourceDebugExtension(enhancedBytecode);
```

### 5.3 RHSLineInfo (新增数据结构)

**职责**: 存储 RHS 块的 DRL 行号信息

**类设计**:

```java
package org.drools.modelcompiler.builder.smap;

/**
 * Stores DRL line number information for a rule's RHS block.
 */
public class RHSLineInfo {
    private final String ruleName;
    private final String drlFilePath;
    private final int rhsStartLine;  // Line number where "then" keyword appears
    private final int rhsEndLine;    // Line number where "end" keyword appears

    public RHSLineInfo(String ruleName, String drlFilePath,
                       int rhsStartLine, int rhsEndLine) {
        this.ruleName = ruleName;
        this.drlFilePath = drlFilePath;
        this.rhsStartLine = rhsStartLine;
        this.rhsEndLine = rhsEndLine;
    }

    public String getRuleName() { return ruleName; }
    public String getDrlFilePath() { return drlFilePath; }
    public int getRhsStartLine() { return rhsStartLine; }
    public int getRhsEndLine() { return rhsEndLine; }

    /**
     * Convert relative line number (within RHS block) to absolute DRL line.
     *
     * @param relativeLine Line number relative to RHS start (0-based)
     * @return Absolute line number in DRL file (1-based)
     */
    public int toAbsoluteLine(int relativeLine) {
        return rhsStartLine + relativeLine;
    }
}
```

### 5.4 PackageModel 扩展

**增强现有类**: `org.drools.model.impl.PackageModel`

**添加字段**:

```java
public class PackageModel {
    // Existing fields...

    // ✅ NEW: Map from rule name to RHS line info
    private final Map<String, RHSLineInfo> rhsLineInfoMap = new HashMap<>();

    /**
     * Register RHS line information for a rule.
     */
    public void registerRHSLineInfo(String ruleName, RHSLineInfo lineInfo) {
        rhsLineInfoMap.put(ruleName, lineInfo);
    }

    /**
     * Retrieve RHS line information for a rule.
     */
    public RHSLineInfo getRHSLineInfo(String ruleName) {
        return rhsLineInfoMap.get(ruleName);
    }

    /**
     * Get all registered RHS line info.
     */
    public Map<String, RHSLineInfo> getAllRHSLineInfo() {
        return Collections.unmodifiableMap(rhsLineInfoMap);
    }
}
```

### 5.5 PredicateInformation 扩展

**增强现有类**: `org.drools.model.impl.PredicateInformation`

**添加字段**:

```java
public class PredicateInformation {
    // Existing fields...
    private final String stringConstraint;
    private final Set<RuleDef> ruleDefs;

    // ✅ NEW: Line number information
    private final int drlLineNumber;     // Line number of the constraint in DRL

    public PredicateInformation(String constraint, Set<RuleDef> ruleDefs, int lineNumber) {
        this.stringConstraint = constraint;
        this.ruleDefs = ruleDefs;
        this.drlLineNumber = lineNumber;
    }

    public int getDrlLineNumber() {
        return drlLineNumber;
    }

    // Existing methods...
}
```

**说明**:
- 这个扩展主要用于 LHS 约束的行号映射
- RHS 使用单独的 `RHSLineInfo` 机制
- 两者可以共存，LHS 和 RHS 使用不同的存储结构

---

## 6. 分阶段实施计划

### Phase 1: 基础设施搭建 (2-3 周) 🔴 P0

**目标**: 建立 SMAP 生成的基础设施，实现规则级别的 SMAP

**任务清单**:

1. **创建核心类** (Week 1)
   - [ ] 实现 `DroolsSmapGenerator` 类
   - [ ] 实现 `SmapEmbedder` 类
   - [ ] 实现 `RHSLineInfo` 类
   - [ ] 编写单元测试验证 SMAP 格式正确性

2. **扩展数据结构** (Week 1)
   - [ ] 在 `PackageModel` 中添加 `rhsLineInfoMap`
   - [ ] 添加 `registerRHSLineInfo()` 和 `getRHSLineInfo()` 方法
   - [ ] 在 `PredicateInformation` 中添加 `drlLineNumber` 字段

3. **集成到编译管道** (Week 2)
   - [ ] 在 `ModelGenerator.toExecModel()` 中提取规则行号
   - [ ] 注册到 `PackageModel.rhsLineInfoMap`
   - [ ] 修改 `PackageModelWriter` 生成 SMAP
   - [ ] 修改 `JavaParserCompiler` 嵌入 SMAP

4. **测试验证** (Week 2-3)
   - [ ] 编写集成测试：DRL → SMAP → 字节码
   - [ ] 使用 `javap -v` 验证 SourceDebugExtension
   - [ ] 在 IntelliJ IDEA 中测试断点功能

**输出产物**:
- 完整的 SMAP 生成和嵌入基础设施
- 规则级别的 SMAP 支持（整个 RHS 块映射到一个行号）
- 通过的单元测试和集成测试

**成功标准**:
- ✅ 能生成符合 JSR-45 规范的 SMAP
- ✅ SMAP 成功嵌入字节码
- ✅ 在 IDE 中能在规则的 "then" 行设置断点并触发

---

### Phase 2: 规则级 SMAP (2-3 周) 🔴 P0

**目标**: 实现完整的规则级 SMAP，包括 M1 类型的基础映射

**任务清单**:

1. **M1 映射实现** (Week 1)
   - [ ] 在 `PackageModelWriter` 中识别用户代码行
   - [ ] 为每条简单语句生成 1:1 映射
   - [ ] 实现框架代码检测逻辑

2. **框架代码标记** (Week 1-2)
   - [ ] 实现 `isFrameworkCode()` 检测算法
   - [ ] 在代码生成时调用 `smapGen.markSynthetic()`
   - [ ] 验证框架代码不出现在 SMAP 中

3. **多文件 DRL 支持** (Week 2)
   - [ ] 支持 FileID 分配
   - [ ] 处理跨文件函数调用的映射
   - [ ] 测试多 DRL 文件场景

4. **完整测试** (Week 3)
   - [ ] 测试 M1 映射的所有场景
   - [ ] 测试 M3 (框架代码) 正确标记
   - [ ] 在 IDE 中逐语句调试验证

**输出产物**:
- 支持 M1 (Direct Mapping) 的完整实现
- 支持 M3 (Framework Injection) 的 synthetic 标记
- 多文件 DRL 的 FileID 支持

**成功标准**:
- ✅ 简单的 `System.out.println()` 能精确映射
- ✅ 框架代码 (`drools.update()` 等) 不会触发断点
- ✅ 多个 DRL 文件的规则能正确调试

---

### Phase 3: 语句级 SMAP - modify() 等复杂语句 (3-4 周) 🟡 P1

**目标**: 实现 M2 类型映射，支持 modify、insert 等展开语句的精确行号

**任务清单**:

1. **JavaParser Range API 集成** (Week 1)
   - [ ] 在 RHS 解析阶段使用 `stmt.getRange()`
   - [ ] 提取每个 setter 的独立行号
   - [ ] 创建 `SetterWithLine` 数据结构

2. **modify() 语句处理** (Week 2)
   - [ ] 解析 modify 块，提取所有 setter
   - [ ] 为每个 setter 生成独立映射
   - [ ] 处理单行和多行 modify 的不同策略

3. **insert/update/delete 处理** (Week 2-3)
   - [ ] 实现 insert 语句的映射
   - [ ] 实现 update 语句的映射
   - [ ] 实现 delete 语句的映射

4. **测试与验证** (Week 3-4)
   - [ ] 测试各种 modify 场景（单行/多行/嵌套）
   - [ ] 在 IDE 中单步调试，验证每个 setter 独立停止
   - [ ] 性能测试：SMAP 生成不应显著增加编译时间

**输出产物**:
- M2 (Expansion Mapping) 的完整实现
- 支持所有 DRL 特有语句的精确映射

**成功标准**:
- ✅ 多行 modify 的每个 setter 都能独立设置断点
- ✅ 单步执行时，IDE 显示当前执行的 setter 行
- ✅ 变量查看器能显示每个 setter 执行后的状态变化

---

### Phase 4: Lambda 外化 SMAP (3-4 周) 🟡 P1

**目标**: 解决 Lambda 外化类的行号映射问题

**任务清单**:

1. **CreatedClass 扩展** (Week 1)
   - [ ] 添加 `drlFileName` 字段
   - [ ] 添加 `drlStartLine` 和 `drlEndLine` 字段
   - [ ] 添加 `smapData` 字段

2. **上下文传递** (Week 1-2)
   - [ ] 在 `ModelGenerator` 创建 Lambda 时附加 RHS 上下文
   - [ ] 在 `ExecModelLambdaPostProcessor` 中读取上下文
   - [ ] 为每个 Lambda 类生成独立 SMAP

3. **独立 SMAP 生成** (Week 2-3)
   - [ ] 为 Lambda 类实例化独立的 `DroolsSmapGenerator`
   - [ ] 解析 Lambda 方法体的语句
   - [ ] 生成 Lambda 专用的 SMAP

4. **嵌入与测试** (Week 3-4)
   - [ ] 在 Lambda 类编译后嵌入 SMAP
   - [ ] 测试 Lambda 类的调试体验
   - [ ] 验证规则类和 Lambda 类的 SMAP 独立性

**输出产物**:
- Lambda 外化类的完整 SMAP 支持
- 每个 Lambda 类拥有独立的 `SourceDebugExtension`

**成功标准**:
- ✅ 能在 Lambda 外化的 RHS 代码中设置断点
- ✅ 单步执行能进入 Lambda 方法并正确显示 DRL 行号
- ✅ 规则类和 Lambda 类的 SMAP 不互相干扰

---

### Phase 5: 增强与优化 (2-3 周) 🟢 P2

**目标**: 性能优化、边缘情况处理、文档完善

**任务清单**:

1. **M4 和 M5 处理** (Week 1)
   - [ ] 实现 M4 (Synthetic Generation) 的处理
   - [ ] 处理 M5 (Non-Code Lines) - 确保注释不影响映射

2. **性能优化** (Week 1-2)
   - [ ] SMAP 生成性能分析
   - [ ] 优化大规则文件的映射生成
   - [ ] 减少内存占用

3. **边缘情况** (Week 2)
   - [ ] 处理没有 RHS 的规则
   - [ ] 处理空规则
   - [ ] 处理超长 RHS 块

4. **文档与培训** (Week 3)
   - [ ] 编写用户指南
   - [ ] 编写开发者文档
   - [ ] 创建调试最佳实践文档

**输出产物**:
- 完善的边缘情况处理
- 优化的性能指标
- 完整的用户和开发者文档

**成功标准**:
- ✅ 编译时间增加 < 10%
- ✅ 内存占用增加 < 5%
- ✅ 所有边缘情况测试通过

---

### 总体时间线

```
Phase 1: ██████░░ (2-3 weeks) - 基础设施
Phase 2: ░░██████░░ (2-3 weeks) - 规则级 SMAP
Phase 3: ░░░░██████████ (3-4 weeks) - 语句级 SMAP
Phase 4: ░░░░░░░░░██████████ (3-4 weeks) - Lambda 外化
Phase 5: ░░░░░░░░░░░░██████ (2-3 weeks) - 优化完善
─────────────────────────────────────────────
Total:   14-18 weeks (约 3.5-4.5 个月)
```

---

## 7. 测试与验证策略

### 7.1 单元测试

**测试目标**: 验证各个组件的独立功能

#### 测试 1: DroolsSmapGenerator 格式正确性

```java
@Test
public void testSmapGeneration() {
    DroolsSmapGenerator gen = new DroolsSmapGenerator("test.drl");

    // Set output file
    gen.setCurrentOutputFile("TestRuleMethods.java");

    gen.addMapping(10, 50, 1);
    gen.markSynthetic(2);
    gen.addMapping(11, 53, 1);

    String smap = gen.generateSMAP();

    // 验证格式
    assertTrue(smap.startsWith("SMAP"));
    assertTrue(smap.contains("test.drl"));  // Input file in header
    assertTrue(smap.contains("*S DRL"));
    assertTrue(smap.contains("*F"));
    assertTrue(smap.contains("1 TestRuleMethods.java"));  // Output file
    assertTrue(smap.contains("*L"));
    assertTrue(smap.contains("10#1:50"));  // InputLine#OutputFileID:OutputLine
    assertTrue(smap.contains("11#1:53"));
    assertTrue(smap.endsWith("*E\n"));
}
```

#### 测试 2: SmapEmbedder 嵌入验证

```java
@Test
public void testSmapEmbedding() {
    // 编译简单 Java 类
    byte[] bytecode = compileSimpleClass();

    String smap = "SMAP\nTest.java\nDRL\n*S DRL\n*F\n+ 0 test.drl\ntest.drl\n*L\n0#1:10\n*E\n";

    byte[] enhanced = SmapEmbedder.embedSMAP(bytecode, smap, "test.drl");

    // 验证嵌入成功
    assertTrue(SmapEmbedder.hasSourceDebugExtension(enhanced));
}
```

### 7.2 集成测试

**测试目标**: 验证端到端的编译和调试流程

#### 测试 3: 简单规则的 SMAP 生成

```java
@Test
public void testSimpleRuleSmapGeneration() {
    String drl = """
        package com.example;

        rule "TestRule"
        when
            $order: Order()
        then
            System.out.println("Line 7");
            $order.setStatus("OK");
        end
        """;

    KieServices ks = KieServices.Factory.get();
    KieFileSystem kfs = ks.newKieFileSystem();
    kfs.write("src/main/resources/test.drl", drl);

    // 构建并检查 SMAP
    KieBuilder kb = ks.newKieBuilder(kfs).buildAll();
    assertFalse(kb.getResults().hasMessages(Message.Level.ERROR));

    // 提取生成的类并验证 SMAP
    byte[] bytecode = extractGeneratedClass(kb, "TestRuleRuleMethods");
    assertTrue(SmapEmbedder.hasSourceDebugExtension(bytecode));

    // 验证 SMAP 内容
    String smap = extractSmap(bytecode);
    assertTrue(smap.contains("0#7:"));  // Line 7 映射
    assertTrue(smap.contains("0#8:"));  // Line 8 映射
}
```

#### 测试 4: modify() 语句的多行映射

```java
@Test
public void testModifyStatementMapping() {
    String drl = """
        rule "ModifyRule"
        when
            $c: Customer()
        then
            modify($c) {
                setAge(18),         // Line 6
                setStatus("ADULT")  // Line 7
            }
        end
        """;

    // 构建并提取 SMAP
    String smap = buildAndExtractSmap(drl);

    // 验证每个 setter 有独立映射
    assertTrue(smap.contains("0#6:"));  // setAge
    assertTrue(smap.contains("0#7:"));  // setStatus
}
```

### 7.3 IDE 调试测试

**测试目标**: 在真实 IDE 中验证调试体验

#### 手动测试清单

**测试 5: IntelliJ IDEA 断点测试**

- [ ] 在 DRL 文件的 RHS 语句上设置断点
- [ ] 运行规则引擎，断点应该触发
- [ ] 验证 IDE 显示的是 DRL 源码，不是 Java 代码
- [ ] 单步执行 (F8)，IDE 应该逐行执行 DRL 代码
- [ ] 变量查看器应该显示正确的变量值

**测试 6: modify() 单步执行**

- [ ] 在 modify 语句的每个 setter 行设置断点
- [ ] 执行规则，验证每个 setter 都能独立停止
- [ ] 单步执行时，IDE 高亮当前执行的 setter 行
- [ ] 变量查看器显示 setter 执行前后的对象状态变化

**测试 7: 多文件 DRL 调试**

- [ ] 创建两个 DRL 文件：main.drl 和 utils.drl
- [ ] main.drl 调用 utils.drl 中的函数
- [ ] 在两个文件中都设置断点
- [ ] 验证断点在两个文件中都能正常工作

### 7.4 性能测试

**测试目标**: 确保 SMAP 生成不会显著影响编译性能

#### 测试 8: 编译时间对比

```java
@Test
public void testCompilationPerformance() {
    String largeDrl = generateLargeDrlFile(1000);  // 1000 条规则

    long startWithoutSmap = System.currentTimeMillis();
    compileWithSmapDisabled(largeDrl);
    long timeWithoutSmap = System.currentTimeMillis() - startWithoutSmap;

    long startWithSmap = System.currentTimeMillis();
    compileWithSmapEnabled(largeDrl);
    long timeWithSmap = System.currentTimeMillis() - startWithSmap;

    // SMAP 生成应该增加 < 10% 编译时间
    double increase = (timeWithSmap - timeWithoutSmap) / (double) timeWithoutSmap;
    assertTrue(increase < 0.10, "SMAP generation should add < 10% overhead");
}
```

### 7.5 验证工具

#### 命令行验证

```bash
# 验证 SourceDebugExtension 是否存在
javap -v RulesXXXRuleMethods0.class | grep -A 50 SourceDebugExtension

# 提取 SMAP 内容
javap -v RulesXXXRuleMethods0.class | sed -n '/SourceDebugExtension/,/^[^ ]/p'
```

#### 自动化验证脚本

```java
public class SmapValidator {

    public static void validateSmap(byte[] bytecode) {
        ClassReader cr = new ClassReader(bytecode);

        AtomicReference<String> smapRef = new AtomicReference<>();

        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visitSource(String source, String debug) {
                smapRef.set(debug);
            }
        };

        cr.accept(cv, 0);

        String smap = smapRef.get();
        assertNotNull(smap, "SMAP should not be null");

        // 验证格式
        assertTrue(smap.startsWith("SMAP"), "SMAP should start with 'SMAP'");
        assertTrue(smap.contains("*S DRL"), "SMAP should contain stratum");
        assertTrue(smap.contains("*F"), "SMAP should contain file section");
        assertTrue(smap.contains("*L"), "SMAP should contain line section");
        assertTrue(smap.endsWith("*E\n"), "SMAP should end with '*E'");

        // 验证输出行号递增
        List<Integer> outputLines = extractOutputLines(smap);
        for (int i = 1; i < outputLines.size(); i++) {
            assertTrue(outputLines.get(i) > outputLines.get(i-1),
                "Output lines must be strictly increasing");
        }
    }

    private static List<Integer> extractOutputLines(String smap) {
        List<Integer> lines = new ArrayList<>();
        String[] smapLines = smap.split("\n");
        boolean inLineSection = false;

        for (String line : smapLines) {
            if (line.equals("*L")) {
                inLineSection = true;
                continue;
            }
            if (line.equals("*E")) {
                break;
            }
            if (inLineSection && line.contains(":")) {
                String[] parts = line.split(":");
                String outputPart = parts[1];
                int outputLine = Integer.parseInt(outputPart.split(",")[0]);
                lines.add(outputLine);
            }
        }

        return lines;
    }
}
```

---

## 8. 与 JSP/Groovy 的对比分析

### 8.1 技术相似性

#### JSP (Apache Jasper) 的 SMAP 实现

**编译流程**:
```
JSP Source
  ↓ (org.apache.jasper.compiler.JspReader)
Parse with line tracking
  ↓ (org.apache.jasper.compiler.Generator)
Generate Java + SmapGenerator.addMapping()
  ↓ (org.apache.jasper.compiler.JDTCompiler)
Compile + Embed SMAP
  ↓
.class with SourceDebugExtension
```

**关键类**:
- `org.apache.jasper.compiler.SmapGenerator`: 生成 SMAP
- `org.apache.jasper.compiler.SmapStratum`: 管理 Stratum
- `org.apache.jasper.compiler.Generator`: 在代码生成时调用 `smapGen.addLineData()`

**对 Drools 的启示**:
- ✅ 在代码生成阶段同步生成 SMAP
- ✅ 使用专用的 SmapGenerator 类
- ✅ 逐行生成代码时立即添加映射

#### Groovy 的闭包外化与 SMAP

**闭包外化**:
```groovy
// Groovy 源码
def closure = { x -> x * 2 }

// 编译后
class Script1 {
    def closure = new Script1$_run_closure1()
}

class Script1$_run_closure1 extends Closure {
    def doCall(x) { x * 2 }
}
```

**每个闭包类的独立 SMAP**:
```smap
// Script1.class 的 SMAP
SMAP
Script1.groovy
Groovy
*S Groovy
*F
+ 0 Script1.groovy
Script1.groovy
*L
1:10
2:15
*E

// Script1$_run_closure1.class 的 SMAP
SMAP
Script1.groovy
Groovy
*S Groovy
*F
+ 0 Script1.groovy
Script1.groovy
*L
2:5   # 闭包定义行
*E
```

**对 Drools 的启示**:
- ✅ **关键**: 每个外化的 Lambda 类需要独立的 SMAP
- ✅ Lambda 类的 SMAP 仍然引用原始 DRL 文件
- ✅ 在 Lambda 后处理阶段生成 SMAP

### 8.2 DRL 的独特挑战

**相比 JSP**:
- JSP: 2 阶段编译 (JSP → Java → Class)
- DRL: 4 阶段编译 (DRL → PackageDescr → Canonical Model → Java → Class)
- 挑战: 更多的阶段转换容易丢失上下文

**相比 Groovy**:
- Groovy: AST 节点始终保留行号
- DRL: Canonical Model 没有行号字段
- 挑战: 需要显式的行号注册机制

**DRL 特有的框架代码注入**:
- JSP/Groovy: 框架代码 < 20%
- DRL: 框架代码 > 40% (drools.update, getFactHandle, etc.)
- 挑战: 需要更严格的 synthetic 标记

### 8.3 技术选型对比表

| 技术选择 | JSP | Groovy | DRL (本设计) | 理由 |
|---------|-----|--------|-------------|------|
| **SMAP 生成时机** | 代码生成时 | AST 转换时 | 代码生成时 | 与 JSP 相同，在 PackageModelWriter 中 |
| **行号存储** | SmapGenerator 内部 | AST 节点 | PackageModel.rhsLineInfoMap | 需要跨阶段传递 |
| **闭包/Lambda 处理** | 无闭包 | 独立 SMAP | 独立 SMAP | 借鉴 Groovy 方案 |
| **框架代码标记** | 手动标记 | 自动识别 | 模式匹配 | DRL 框架代码模式明确 |
| **多文件支持** | ✅ include 指令 | ✅ import | ✅ FileID | 标准 JSR-45 机制 |

### 8.4 借鉴的关键模式

**从 JSP 借鉴**:
1. **SmapGenerator 设计模式** - 独立的 SMAP 生成器类
2. **同步生成策略** - 生成 Java 代码的同时生成 SMAP
3. **ASM 嵌入技术** - 使用 ClassVisitor.visitSource()

**从 Groovy 借鉴**:
1. **独立 SMAP 策略** - 每个生成的类有自己的 SMAP
2. **闭包上下文传递** - 通过元数据传递原始源码位置
3. **AST Range API** - 使用 AST 的 Range 信息提取行号

**DRL 独有的创新**:
1. **M1-M5 分类体系** - 系统化的映射类型分类
2. **RHSLineInfo 机制** - 跨编译阶段的行号传递
3. **框架代码模式匹配** - 自动识别需要标记 synthetic 的代码

---

## 9. 附录

### 9.1 术语表

| 术语 | 英文 | 说明 |
|------|------|------|
| **JSR-45** | Java Specification Request 45 | Java 平台调试规范 |
| **SMAP** | Source Map | 源码映射数据 |
| **SourceDebugExtension** | - | Class 文件的调试扩展属性 |
| **Stratum** | - | JSR-45 中的语言层概念 |
| **FileID** | - | SMAP 中的文件标识符 |
| **Exec-Model** | Executable Model | Drools 8 的可执行模型编译方式 |
| **PackageDescr** | - | DRL 解析后的 AST 根节点 |
| **RuleDescr** | - | 规则描述节点（包含行号） |
| **Canonical Model** | - | 规则的规范模型表示 |
| **RHS** | Right Hand Side | 规则的 then 部分 |
| **LHS** | Left Hand Side | 规则的 when 部分 |
| **Synthetic Code** | - | 编译器或框架生成的代码 |
| **Lambda 外化** | Lambda Externalization | 将 Lambda 表达式转为独立类 |

### 9.2 参考资料

**JSR-45 规范**:
- [JSR-45: Debugging Support for Other Languages](https://jcp.org/en/jsr/detail?id=45)
- SMAP 格式规范
- SourceDebugExtension 属性说明

**Apache Jasper (JSP 编译器)**:
- `org.apache.jasper.compiler.SmapGenerator`
- JSP 的 SMAP 实现参考

**Groovy 编译器**:
- `org.codehaus.groovy.ast.ASTNode.getLineNumber()`
- Groovy 闭包的 SMAP 处理

**ASM (Bytecode Manipulation)**:
- [ASM User Guide](https://asm.ow2.io/asm4-guide.pdf)
- `ClassVisitor.visitSource()` API

**Drools 源码**:
- `drools-model-compiler/`
- `org.drools.modelcompiler.builder.generator.ModelGenerator`
- `org.drools.modelcompiler.builder.generator.PackageModelWriter`
- `org.drools.modelcompiler.builder.JavaParserCompiler`

### 9.3 相关文档

**本项目 aidocs/ 目录**:
- `aidocs/research/jsr45/jsr45_smap_specification_guide.md` - JSR-45 完整规范
- `aidocs/research/senario/drl_line_mapping_complete_classification.md` - M1-M5 分类详解
- `aidocs/research/senario/drl_line_mapping_implementation_details.md` - 实现细节深入解析
- `aidocs/research/senario/modify_multiline_mapping_examples.md` - modify 语句示例
- `aidocs/research/jsr45/jsp_groovy_drl_jsr45_comparison.md` - 与 JSP/Groovy 对比
- `aidocs/research/sourcecode/RULE_COMPILATION_FLOW.md` - DRL 编译流程

### 9.4 代码仓库结构

```
drools-model-compiler/
├── src/main/java/org/drools/modelcompiler/
│   ├── builder/
│   │   ├── generator/
│   │   │   ├── ModelGenerator.java          [Stage 2: 需要增强]
│   │   │   ├── PackageModelWriter.java      [Stage 3: 需要增强]
│   │   │   └── RuleGenerator.java
│   │   ├── JavaParserCompiler.java          [Stage 4: 需要增强]
│   │   └── smap/                            [新增包]
│   │       ├── DroolsSmapGenerator.java     [新增类]
│   │       ├── SmapEmbedder.java            [新增类]
│   │       └── RHSLineInfo.java             [新增类]
│   └── ...
└── src/test/java/org/drools/modelcompiler/
    └── smap/                                [新增测试包]
        ├── DroolsSmapGeneratorTest.java
        ├── SmapEmbedderTest.java
        └── SmapIntegrationTest.java
```

### 9.5 配置项

**编译时配置** (未来可选):
```properties
# 启用/禁用 SMAP 生成
drools.smap.enabled=true

# SMAP 生成模式
drools.smap.mode=full  # full | rule-level | disabled

# 性能优化
drools.smap.cache.enabled=true
drools.smap.lazy.generation=false
```

---

## 总结

本设计文档基于 JSR-45 标准和参考 JSP/Groovy 的成熟实现，提供了一套完整的 Drools 语句级调试方案：

**核心创新**:
1. **M1-M5 映射分类体系** - 系统化覆盖所有映射场景
2. **跨阶段行号传递机制** - 解决 Canonical Model 断层问题
3. **Lambda 独立 SMAP 策略** - 借鉴 Groovy 的闭包处理
4. **框架代码自动标记** - 确保用户体验的关键

**实施路径**:
- Phase 1-2 (4-6 周): 基础设施 + 规则级 SMAP (🔴 P0)
- Phase 3-4 (6-8 周): 语句级 SMAP + Lambda 外化 (🟡 P1)
- Phase 5 (2-3 周): 优化完善 (🟢 P2)
- **总计**: 14-18 周 (约 3.5-4.5 个月)

**成功标准**:
- ✅ 符合 JSR-45 规范
- ✅ 支持主流 IDE (IntelliJ IDEA, Eclipse)
- ✅ 编译性能影响 < 10%
- ✅ 完整的测试覆盖

**下一步行动**:
1. 评审本设计文档
2. 搭建开发环境和测试基础设施
3. 启动 Phase 1 实施

---

**文档结束**
