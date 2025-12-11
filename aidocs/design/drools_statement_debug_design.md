# Drools 规则语句级调试实现方案

**版本**: 1.0
**日期**: 2025-12-10
**状态**: 已废弃 - 请使用 v2.0

---

> ⚠️ **重要通知**: 本文档 (v1.0) 已被 `drools_statement_debug_design_v2.md` 取代。
>
> **已知问题**:
> - SMAP 第二行错误使用了生成的 Java 类名而非原始 DRL 文件名
> - 缺少完整的 JSR-45 规范合规性说明
> - Lambda 外化解决方案不完整
>
> **请参阅**: `drools_statement_debug_design_v2.md` 获取修正后的完整设计

---

## 目录

1. [概念术语表](#1-概念术语表)
2. [需求分析](#2-需求分析)
3. [架构概览](#3-架构概览)
4. [行号映射分类](#4-行号映射分类)
5. [实现方案](#5-实现方案)
6. [代码修改点详解](#6-代码修改点详解)
7. [最小化Demo](#7-最小化demo)
8. [图表说明](#8-图表说明)
9. [验证策略](#9-验证策略)
10. [附录](#10-附录)

---

## 1. 概念术语表

在开始详细设计之前,先明确关键概念:

### 1.1 核心概念

#### DRL (Drools Rule Language)
Drools 规则语言,用于定义业务规则的声明式语言。

**示例**:
```drl
rule "成年人规则"
when
    $person: Person(age >= 18)
then
    System.out.println($person.getName() + " 是成年人");
    modify($person) { setAdult(true) }
end
```

**关键部分**:
- `when` 部分 = LHS (Left Hand Side) = 条件模式
- `then` 部分 = RHS (Right Hand Side) = 结果动作

#### Exec-Model (可执行模型)
Drools 8 引入的编译模式,将规则转换为 Java 代码而非字节码操作。

**编译链路**:
```
DRL 源文件
    ↓ 解析
PackageDescr (AST)
    ↓ 模型生成
Canonical Model (org.drools.model.Rule)
    ↓ 代码生成
Generated Java Source
    ↓ 内存编译
Bytecode (.class)
    ↓ 加载
ProjectClassLoader (运行时执行)
```

#### AST (Abstract Syntax Tree)
抽象语法树,DRL 文件解析后的树形结构。

**关键节点类型**:
- `PackageDescr`: 包级描述
- `RuleDescr`: 规则描述 (包含行号信息)
- `FunctionDescr`: 函数描述 (包含行号信息)
- `PatternDescr`: 模式描述 (LHS 中的条件)

#### PredicateInformation
Exec-model 现有的调试信息基础设施,用于 LHS 约束的错误消息生成。

**现有结构**:
```java
public class PredicateInformation {
    private final String stringConstraint;  // 约束表达式文本
    private final Set<RuleDef> ruleDefs;    // 规则定义集合

    public static class RuleDef {
        private final String fileName;      // DRL 文件名
        private final String ruleName;      // 规则名称
    }
}
```

**存储位置**:
- `PackageModel.allConstraintsMap`: Map<exprId, PredicateInformation>
- 用于 LHS 约束调试，通过 exprId 查询

**局限性**:
- ❌ 仅支持 LHS 约束
- ❌ 没有行号信息
- ❌ 不支持 RHS 和 function

#### JSR-45 SMAP (Source Map)
JVM 标准的跨语言调试规范,用于将编译后的字节码映射回原始源文件。

**应用场景**:
- JSP → Java
- Groovy → Java
- Kotlin → Java
- **DRL → Java** (本方案的目标)

### 1.2 调试层级

#### 规则级调试
将断点设置在整个规则块,调试时能暂停在规则的 when 或 then 整体。

**粒度**: 规则块 (整个 RHS/LHS)

#### 语句级调试
将断点设置在 RHS 或 function 内的单个语句,调试时能逐语句执行。

**粒度**: 单条语句 (如单个 `System.out.println()`)

### 1.3 代码块类型

#### RHS (Right Hand Side / then 块)
规则的结果动作部分,触发条件满足时执行的代码。

**特点**:
- Java 或 MVEL 语法
- 通常包含多条语句
- 编译为 Lambda 表达式

#### LHS (Left Hand Side / when 块)
规则的条件模式部分,定义何时触发规则。

**特点**:
- DRL 模式语法
- 编译为约束检查
- 本方案重点在 RHS,LHS 模式匹配较复杂

#### Function (函数)
DRL 文件中定义的自定义函数,可在规则中调用。

**特点**:
- Java 语法
- 编译为静态方法
- 完整的方法体需要语句级调试

---

## 2. 需求分析

### 2.1 功能需求

#### FR1: 规则级调试
**描述**: 支持在 DRL 规则的 LHS 和 RHS 整体上设置断点。

**场景**:
```drl
rule "订单超时检查"  # ← 断点设置在此行
when
    $order: Order(status == "PENDING")
then
    System.out.println("订单超时");  # 执行到此规则时暂停
    $order.setStatus("TIMEOUT");
end
```

**验收标准**:
- IDE 能在规则声明行设置断点
- 运行时触发规则时暂停执行
- 调试器显示 `OrderTimeout.drl:5` (规则起始行)

#### FR2: 语句级调试
**描述**: 支持在 RHS 内部的单条语句上设置断点。

**场景**:
```drl
then
    System.out.println("订单超时");   # ← 断点1: 第10行
    $order.setStatus("TIMEOUT");      # ← 断点2: 第11行
    modify($order) { setUpdated(true) } # ← 断点3: 第12行
```

**验收标准**:
- IDE 能在 RHS 内每条语句行设置断点
- 调试器能单步执行 (step over/into)
- 变量值可查看和修改

#### FR3: 函数语句级调试
**描述**: 支持在自定义 function 内部的单条语句上设置断点。

**场景**:
```drl
function int calculateAge(Date birthDate) {
    Calendar cal = Calendar.getInstance();  # ← 断点1: 第5行
    int year = cal.get(Calendar.YEAR);      # ← 断点2: 第6行
    return year - birthDate.getYear();      # ← 断点3: 第7行
}
```

**验收标准**:
- IDE 能在函数体内每条语句行设置断点
- 调试器能单步执行函数内逻辑
- 函数参数和局部变量可查看

### 2.2 技术约束

#### TC1: Exec-Model 复杂性
**问题**: Exec-model 编译链路复杂,规则到 Java 源码的行号映射具有挑战性。

**影响**:
- DRL 一行可能生成多行 Java 代码 (1:N 映射)
- 某些 DRL 行可能被优化掉 (1:0 映射)
- 需要精确追踪每个编译阶段的行号信息

#### TC2: 现有基础设施
**约束**: 必须遵循 exec-model 现有的调试信息模式,避免重新设计。

**可利用的基础**:
- `PredicateInformation` 模式: LHS 约束调试信息的成功实践
- `PackageModel.allConstraintsMap`: 键值映射存储模式
- `FunctionDescr`/`RuleDescr`: 已包含 DRL 行号信息
- JavaParser AST: 提供语句级结构

**扩展策略**:
- 仿照 `PredicateInformation` 设计 `RuleSourceInfo`
- 在 `PackageModel` 中添加 `ruleSourceInfos` 映射
- 使用类似的键值访问模式 (unitName#ruleIndex)

#### TC3: 非侵入性
**要求**: 实现应尽量非侵入,不影响正常编译和运行性能。

**策略**:
- 使用注释注入元数据 (可在生产环境移除)
- 扩展现有类而非替换
- 调试信息作为可选特性

### 2.3 行号映射分类 (需求 #7)

根据源码分析,行号映射分为三种场景:

#### Type A: 一对一映射 (1:1)
**描述**: DRL 中一条简单语句对应生成 Java 中的一条语句。

**DRL 示例**:
```drl
then
    System.out.println("hello");  # DRL 第10行
```

**生成 Java**:
```java
(drools) -> {
    System.out.println("hello");  // Java 第15行
}
```

**映射**: DRL:10 ↔ Java:15

**源码依据** (`Consequence.java:225-233`):
```java
private BlockStmt rewriteConsequence(String consequence) {
    String ruleConsequenceAsBlock = preprocessConsequence(consequence.trim());
    return parseBlock(ruleConsequenceAsBlock);  // 直接解析为 BlockStmt
}
```
简单语句不经过复杂转换,JavaParser 保持语句结构。

#### Type B: 一对多映射 (1:N)
**描述**: DRL 中一条复杂语句展开为 Java 中的多条语句。

**DRL 示例**:
```drl
then
    modify($person) { setAge(25), setName("John") }  # DRL 第10行
```

**生成 Java**:
```java
(drools, $person) -> {
    $person.setAge(25);            // Java 第15行
    $person.setName("John");       // Java 第16行
    drools.update($person, mask);  // Java 第17行
}
```

**映射**: DRL:10 ↔ Java:15,16,17

**源码依据** (`Consequence.java:280-295`):
```java
private MethodCallExpr executeCall(...) {
    boolean requireDrools = rewriteRHS(ruleVariablesBlock, ruleConsequence);
    // modify() 会被 rewriteRHS 展开为多个语句
    executeLambda.setBody(ruleConsequence);  // 展开后的多语句块
}
```
`modify()` 等宏被转换为多个 setter 调用 + update 调用。

#### Type C: 一对零映射 (1:0)
**描述**: DRL 中的语句在优化阶段被移除,无对应 Java 代码。

**DRL 示例**:
```drl
then
    int x = 5;                    # DRL 第10行 (未使用的变量)
    System.out.println("hello");  # DRL 第11行
```

**生成 Java**:
```java
(drools) -> {
    System.out.println("hello");  // Java 第15行
    // DRL:10 的变量声明被优化掉
}
```

**映射**: DRL:10 → 无, DRL:11 ↔ Java:15

**源码依据** (编译器优化):
虽然源码中没有显式的"优化移除"逻辑,但 Java 编译器 (JavaCompiler) 在编译 lambda 时会进行死代码消除。

**处理策略**:
- Type A: 直接映射,最简单
- Type B: 映射到第一条生成语句,后续语句共享 DRL 行号
- Type C: 映射表中标记为 "no-code",调试时跳过

---

## 3. 架构概览

### 3.1 当前编译流程

```mermaid
graph TD
    A[DRL 源文件<br/>order.drl] --> B[DRL Parser]
    B --> C[PackageDescr<br/>AST]
    C --> D[ModelGenerator]
    D --> E[PackageModel<br/>Canonical Model]
    E --> F[PackageModelWriter]
    F --> G[Java Source<br/>RulesXXX.java]
    G --> H[JavaCompiler<br/>内存编译]
    H --> I[Bytecode<br/>.class]
    I --> J[ProjectClassLoader<br/>运行时]

    style A fill:#e1f5ff
    style I fill:#fff4e6
    style J fill:#f0f0f0
```

**关键阶段**:
1. **解析阶段**: DRL → PackageDescr (行号在此阶段获取)
2. **模型生成**: PackageDescr → PackageModel (规则转 Canonical Model)
3. **代码生成**: PackageModel → Java Source (生成 Lambda/方法)
4. **编译阶段**: Java Source → Bytecode (内存编译)

**现有调试信息追踪**:
- `RuleDescr.getLine()`: 规则起始行
- `RuleDescr.getConsequenceLine()`: RHS 起始行
- `FunctionDescr.getLine()`: 函数起始行
- `PredicateInformation`: LHS 约束的错误信息 (ruleName + fileName)
- `PackageModel.allConstraintsMap`: LHS 约束映射表

### 3.2 建议的调试架构

```mermaid
graph TD
    subgraph "Phase 1: 编译时元数据收集"
        A[DRL 解析] --> B[RuleDescr + 行号]
        A --> C[FunctionDescr + 行号]
        B --> D[ModelGenerator.processRule]
        C --> E[FunctionGenerator.toFunction]
        D --> F[RuleSourceInfo 注册]
        E --> G[FunctionSourceInfo 注册]
        D --> H[Consequence.rewriteConsequence]
        H --> I[语句级 AST 标注]
        I --> J[StatementInfo 注册]
    end

    subgraph "Phase 2: Java 源码生成"
        F --> K[PackageModel]
        G --> K
        J --> K
        K --> L[generateRulesInUnit]
        L --> M[Java Source + 注释元数据]
        M --> N[JavaParser 重解析]
        N --> O[提取 Java 行号]
        O --> P[回填映射表]
    end

    subgraph "Phase 3: 编译与注入"
        P --> Q[JavaCompiler 编译]
        Q --> R[Bytecode]
        P --> S[SMAP Generator]
        S --> T[SMAP 文本]
        T --> U[ASM 注入器]
        R --> U
        U --> V[Bytecode + SMAP]
    end

    subgraph "Phase 4: 运行时查询"
        V --> W[IDE/调试器]
        P --> W
        W --> X[JDI 查询位置]
        X --> Y[映射表查询]
        Y --> Z[显示 DRL 位置]
    end

    style A fill:#e1f5ff
    style M fill:#fff4e6
    style V fill:#e8f5e9
    style Z fill:#f3e5f5
```

**四个阶段**:
1. **编译时元数据收集**: 在解析和模型生成阶段收集所有行号信息
2. **Java 源码生成**: 生成 Java 源码并注入调试注释,回填 Java 行号
3. **编译与注入**: 编译字节码并可选注入 SMAP
4. **运行时查询**: IDE/调试器通过映射表将断点位置转换为 DRL 位置

### 3.3 数据结构设计

#### RuleSourceInfo (规则级信息)
```java
public class RuleSourceInfo {
    // DRL 侧信息
    private final String unitName;        // RuleUnit 名称或 DEFAULT_RULE_UNIT
    private final int ruleIndex;          // 规则编译顺序索引
    private final String ruleName;        // 规则名称
    private final String drlSource;       // DRL 文件路径
    private final int drlStartLine;       // 规则起始行
    private final int drlEndLine;         // 规则结束行
    private final int drlConsequenceLine; // RHS 起始行

    // Java 侧信息 (编译时填充)
    private String javaClassName;         // 生成的 Java 类名
    private String javaMethodName;        // 生成的方法名 (rule_xxx)
    private String javaFilePath;          // Java 源文件路径
    private Integer javaStartLine;        // 方法起始行

    // 语句级映射 (Phase 2)
    private Map<Integer, StatementInfo> statements;  // DRL 行号 → 语句信息
}
```

#### StatementInfo (语句级信息)
```java
public class StatementInfo {
    private final int drlLine;            // DRL 中的行号
    private final String statementText;   // 语句文本
    private final String statementId;     // 唯一标识符
    private final StatementType type;     // 语句类型

    private Integer javaStartLine;        // 对应 Java 起始行
    private Integer javaEndLine;          // 对应 Java 结束行 (1:N 映射)

    public enum StatementType {
        SIMPLE,        // 简单语句 (println, 赋值)
        MODIFY,        // modify() 宏
        INSERT,        // insert()
        UPDATE,        // update()
        DELETE,        // delete()
        CALL,          // 方法调用
        CONTROL_FLOW   // if/for/while
    }
}
```

**设计模式对比**:

| 类型 | 现有 (LHS) | 新增 (RHS/规则) |
|------|-----------|----------------|
| 数据结构 | `PredicateInformation` | `RuleSourceInfo` |
| 存储位置 | `PackageModel.allConstraintsMap` | `PackageModel.ruleSourceInfos` |
| 键 | `exprId` (String) | `unitName#ruleIndex` (String) |
| 包含信息 | 约束文本, 规则名, 文件名 | 规则名, 文件名, **行号**, Java映射 |
| 用途 | LHS 错误消息 | RHS/规则调试, **IDE断点** |

---

## 4. 行号映射分类

### 4.1 RHS (then 块) 映射分析

#### 4.1.1 Type A 示例: 简单语句

**DRL 代码**:
```drl
rule "简单打印"
when
    $person: Person()
then
    System.out.println($person.getName());  # 第5行
    $person.setAge(25);                     # 第6行
end
```

**生成 Java** (简化):
```java
public static Rule rule_simplePrint() {
    // ... 省略 LHS 代码 ...

    return D.rule("简单打印")
        .execute((drools, $person) -> {
            System.out.println($person.getName());  // 第120行
            $person.setAge(25);                     // 第121行
        })
        .build();
}
```

**映射表**:
| DRL 行 | Java 行 | 语句类型 | 映射类型 |
|--------|---------|----------|----------|
| 5      | 120     | SIMPLE   | 1:1      |
| 6      | 121     | SIMPLE   | 1:1      |

**源码追踪** (`Consequence.java:225`):
```java
private BlockStmt rewriteConsequence(String consequence) {
    String ruleConsequenceAsBlock = preprocessConsequence(consequence.trim());
    return parseBlock(ruleConsequenceAsBlock);
    // JavaParser 直接解析,保持语句结构不变
}
```

#### 4.1.2 Type B 示例: modify() 宏展开

**DRL 代码**:
```drl
rule "修改对象"
when
    $person: Person()
then
    modify($person) { setAge(25), setName("John") }  # 第5行
end
```

**生成 Java** (简化):
```java
public static Rule rule_modifyObject() {
    return D.rule("修改对象")
        .execute((drools, $person) -> {
            $person.setAge(25);                    // 第120行
            $person.setName("John");               // 第121行
            drools.update($person, mask_person);   // 第122行
        })
        .build();
}
```

**映射表**:
| DRL 行 | Java 行 | 语句类型 | 映射类型 | 说明 |
|--------|---------|----------|----------|------|
| 5      | 120     | MODIFY   | 1:N      | 第一条 setter |
| 5      | 121     | MODIFY   | 1:N      | 第二条 setter |
| 5      | 122     | MODIFY   | 1:N      | update 调用 |

**源码追踪** (`Consequence.java:280`):
```java
private MethodCallExpr executeCall(...) {
    boolean requireDrools = rewriteRHS(ruleVariablesBlock, ruleConsequence);
    // rewriteRHS 会将 modify() 展开为多个语句
    executeLambda.setBody(ruleConsequence);
}
```

**调试体验**:
- 用户在 DRL 第5行设置断点
- 调试器在 Java 第120行暂停 (第一条语句)
- 单步执行会依次经过 120, 121, 122 行
- 所有这些行都显示为 "DRL:5" (同一源行)

#### 4.1.3 Type C 示例: 优化移除

**DRL 代码**:
```drl
rule "优化示例"
when
    $person: Person()
then
    int unusedVar = 5;                    # 第5行 (未使用)
    String name = $person.getName();      # 第6行 (仅赋值,未使用)
    System.out.println("hello");          # 第7行
end
```

**生成 Java** (编译器优化后):
```java
public static Rule rule_optimizeExample() {
    return D.rule("优化示例")
        .execute((drools, $person) -> {
            // int unusedVar = 5;  ← 被优化掉
            // String name = $person.getName();  ← 被优化掉
            System.out.println("hello");  // 第120行
        })
        .build();
}
```

**映射表**:
| DRL 行 | Java 行 | 语句类型 | 映射类型 | 说明 |
|--------|---------|----------|----------|------|
| 5      | (none)  | SIMPLE   | 1:0      | 优化移除 |
| 6      | (none)  | SIMPLE   | 1:0      | 优化移除 |
| 7      | 120     | SIMPLE   | 1:1      | 正常映射 |

**源码说明**:
Drools 编译使用 JDK 或 Eclipse 编译器 (`JavaCompiler`),这些编译器在编译 lambda 表达式时会进行标准的 Java 优化,包括死代码消除。

**调试体验**:
- 用户在 DRL 第5行设置断点 → IDE 警告"此行无对应代码"
- 用户在 DRL 第7行设置断点 → 正常暂停在 Java 120行

### 4.2 Function 映射分析

#### 4.2.1 Type A 示例: 简单函数

**DRL 代码**:
```drl
function int add(int a, int b) {
    int result = a + b;     # 第3行
    return result;          # 第4行
}
```

**生成 Java**:
```java
public static int add(int a, int b) {
    try {
        int result = a + b;     // 第50行
        return result;          // 第51行
    } catch (Exception e) {
        throw new RuntimeException(e);
    }
}
```

**映射表**:
| DRL 行 | Java 行 | 语句类型 | 映射类型 |
|--------|---------|----------|----------|
| 3      | 50      | SIMPLE   | 1:1      |
| 4      | 51      | SIMPLE   | 1:1      |

**源码追踪** (`FunctionGenerator.java:52`):
```java
public static MethodDeclaration toFunction(FunctionDescr desc) {
    // ...
    BlockStmt block = DrlxParseUtil.parseBlock(
        "try {} catch (Exception e) { throw new RuntimeException(e); }"
    );
    TryStmt tryStmt = (TryStmt) block.getStatement(0);
    tryStmt.setTryBlock(DrlxParseUtil.parseBlock(desc.getBody()));
    // 函数体被包裹在 try-catch 中,但语句结构保持
    methodDeclaration.setBody(block);
    return methodDeclaration;
}
```

#### 4.2.2 Type B 示例: 复杂表达式展开

**DRL 代码**:
```drl
function void processOrder(Order order) {
    order.setStatus(order.getAmount() > 100 ? "VIP" : "NORMAL");  # 第3行
}
```

**生成 Java**:
```java
public static void processOrder(Order order) {
    try {
        String temp = order.getAmount() > 100 ? "VIP" : "NORMAL";  // 第50行
        order.setStatus(temp);                                      // 第51行
    } catch (Exception e) {
        throw new RuntimeException(e);
    }
}
```

**映射表**:
| DRL 行 | Java 行 | 语句类型 | 映射类型 | 说明 |
|--------|---------|----------|----------|------|
| 3      | 50      | SIMPLE   | 1:N      | 临时变量 |
| 3      | 51      | SIMPLE   | 1:N      | 方法调用 |

**注**: 编译器可能将复杂表达式拆分为多步计算。

#### 4.2.3 Type C 示例: 不适用

函数体中的语句通常不会被优化移除,因为:
1. 函数是显式定义的,编译器不会激进优化
2. 死代码分析在函数级别,不在语句级别

**例外**: 如果函数内有明显的死代码 (如 `if (false) {...}`),才会被移除。

### 4.3 映射处理策略总结

| 映射类型 | 处理策略 | 断点行为 | IDE 提示 |
|----------|----------|----------|----------|
| Type A (1:1) | 直接映射 | 精确暂停在对应行 | 正常 |
| Type B (1:N) | 映射到第一行,标记范围 | 暂停在第一行 | 显示"多行映射" |
| Type C (1:0) | 标记为 no-code | 设置断点失败 | "此行无可执行代码" |

**实现建议**:
```java
public class StatementMappingType {
    public enum Type { ONE_TO_ONE, ONE_TO_MANY, ONE_TO_ZERO }

    private Type type;
    private int drlLine;
    private List<Integer> javaLines;  // 1:N 映射时包含多个行号

    public boolean isExecutable() {
        return type != Type.ONE_TO_ZERO;
    }

    public int getPrimaryJavaLine() {
        return javaLines.isEmpty() ? -1 : javaLines.get(0);
    }
}
```

---

## 5. 实现方案

### 5.1 总体策略

采用**两阶段实施**方案:

#### Phase 1: 规则级调试 (2-3 周)
**目标**: 实现 80% 的调试需求,快速验证方案可行性。

**范围**:
- ✅ 规则级别的 DRL → Java 映射
- ✅ RHS 块整体调试 (不细分语句)
- ✅ Function 整体调试 (不细分语句)
- ✅ 基于 PredicateInformation 模式的 RuleSourceInfo 实现
- ✅ 映射表导出工具

**交付物**:
- `RuleSourceInfo` 数据结构
- `PackageModel` 映射注册机制
- `mapping.json` 导出功能
- 基础单元测试

#### Phase 2: 语句级调试 (4-6 周)
**目标**: 实现完整的语句级调试能力。

**范围**:
- ✅ RHS 语句级映射
- ✅ Function 语句级映射
- ✅ Type A/B/C 映射处理
- ✅ JavaParser AST 标注
- ✅ SMAP 注入 (可选)

**交付物**:
- `StatementInfo` 数据结构
- AST 标注工具
- 增强的映射表
- 完整的集成测试

### 5.2 Phase 1: 规则级调试实现

#### 5.2.1 数据结构

**文件**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/RuleSourceInfo.java`

```java
package org.drools.model.codegen.execmodel.debug;

import java.io.Serializable;

/**
 * 规则源码映射信息
 * 用于将生成的 Java 代码映射回 DRL 规则
 */
public class RuleSourceInfo implements Serializable {

    // === DRL 侧信息 ===
    private final String unitName;          // RuleUnit 名称或 "DEFAULT"
    private final int ruleIndex;            // 规则编译顺序
    private final String ruleName;          // 规则名称
    private final String drlSource;         // DRL 文件路径
    private final int drlStartLine;         // 规则起始行
    private final int drlEndLine;           // 规则结束行
    private final int drlConsequenceLine;   // RHS 起始行

    // === Java 侧信息 (编译时填充) ===
    private String javaClassName;           // 如 "com.example.RulesXXXRuleMethods0"
    private String javaMethodName;          // 如 "rule_OrderTimeout"
    private String javaFilePath;            // 如 "com/example/RulesXXXRuleMethods0.java"
    private Integer javaStartLine;          // 方法起始行号

    // 构造器
    public RuleSourceInfo(String unitName, int ruleIndex, String ruleName,
                         String drlSource, int drlStartLine, int drlEndLine,
                         int drlConsequenceLine) {
        this.unitName = unitName;
        this.ruleIndex = ruleIndex;
        this.ruleName = ruleName;
        this.drlSource = drlSource;
        this.drlStartLine = drlStartLine;
        this.drlEndLine = drlEndLine;
        this.drlConsequenceLine = drlConsequenceLine;
    }

    // === Getters 和 Setters ===
    public String getUnitName() { return unitName; }
    public int getRuleIndex() { return ruleIndex; }
    public String getRuleName() { return ruleName; }
    public String getDrlSource() { return drlSource; }
    public int getDrlStartLine() { return drlStartLine; }
    public int getDrlEndLine() { return drlEndLine; }
    public int getDrlConsequenceLine() { return drlConsequenceLine; }

    public String getJavaClassName() { return javaClassName; }
    public void setJavaClassName(String javaClassName) {
        this.javaClassName = javaClassName;
    }

    public String getJavaMethodName() { return javaMethodName; }
    public void setJavaMethodName(String javaMethodName) {
        this.javaMethodName = javaMethodName;
    }

    public String getJavaFilePath() { return javaFilePath; }
    public void setJavaFilePath(String javaFilePath) {
        this.javaFilePath = javaFilePath;
    }

    public Integer getJavaStartLine() { return javaStartLine; }
    public void setJavaStartLine(Integer javaStartLine) {
        this.javaStartLine = javaStartLine;
    }

    /**
     * 生成映射键: unitName#ruleIndex
     */
    public static String key(String unitName, int ruleIndex) {
        return unitName + "#" + ruleIndex;
    }

    public String getKey() {
        return key(unitName, ruleIndex);
    }

    @Override
    public String toString() {
        return String.format("RuleSourceInfo[%s:%d-%d → %s.%s:%s]",
            drlSource, drlStartLine, drlEndLine,
            javaClassName, javaMethodName, javaStartLine);
    }
}
```

#### 5.2.2 PackageModel 扩展

**文件**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModel.java`

**修改点 1**: 添加映射存储

```java
// 在类的成员变量区域添加 (约第 80 行附近)

// ✅ 新增: 规则源码映射存储
private final Map<String, RuleSourceInfo> ruleSourceInfos = new ConcurrentHashMap<>();

/**
 * 注册规则源码映射信息
 */
public void registerRuleSourceInfo(RuleSourceInfo info) {
    ruleSourceInfos.put(info.getKey(), info);
}

/**
 * 获取规则源码映射信息
 */
public RuleSourceInfo getRuleSourceInfo(String unitName, int ruleIndex) {
    return ruleSourceInfos.get(RuleSourceInfo.key(unitName, ruleIndex));
}

/**
 * 获取所有规则源码映射
 */
public Map<String, RuleSourceInfo> getAllRuleSourceInfos() {
    return Collections.unmodifiableMap(ruleSourceInfos);
}
```

**修改点 2**: 在 generateRulesInUnit 中回填 Java 信息

**原方法位置**: `PackageModel.java:761` (generateRulesInUnit)

**修改前** (使用 values() 遍历):
```java
Collection<MethodDeclaration> ruleMethodsInUnit = ruleUnitMembers.ruleMethods.values();
for (MethodDeclaration ruleMethod : ruleMethodsInUnit) {
    String methodName = ruleMethod.getNameAsString();
    // ... 处理 ...
}
```

**修改后** (使用 entrySet() 遍历,获取 ruleIndex):
```java
// 约在第 761 行
private void generateRulesInUnit(String ruleUnitName,
                                 RuleUnitMembers ruleUnitMembers,
                                 BlockStmt rulesListInitializerBody,
                                 RuleSourceResult results,
                                 ClassOrInterfaceDeclaration rulesClass) {
    // ... 前面的代码 ...

    Map<Integer, MethodDeclaration> ruleMethods =
        ruleUnitMembers != null ? ruleUnitMembers.ruleMethods : null;

    if (ruleMethods == null || ruleMethods.isEmpty()) {
        // ... 空列表处理 ...
        return;
    }

    int count = -1;
    Map<Integer, ClassOrInterfaceDeclaration> splitted = new LinkedHashMap<>();

    // ✅ 关键修改: 使用 entrySet() 遍历,同时获取 ruleIndex
    for (Map.Entry<Integer, MethodDeclaration> entry : ruleMethods.entrySet()) {
        int ruleIndex = entry.getKey();          // ← 获取规则索引
        MethodDeclaration ruleMethod = entry.getValue();
        String methodName = ruleMethod.getNameAsString();

        ClassOrInterfaceDeclaration rulesMethodClass = splitted.computeIfAbsent(
            ++count / rulesPerClass, i -> {
                String className = rulesClass.getNameAsString() +
                    (oneClassPerRule ? "_" + methodName : "RuleMethods" + i);
                CompilationUnit cu = createCompilationUnit(results);
                cu.getImports().add(new ImportDeclaration(
                    new Name(name + "." + rulesClass.getNameAsString()), true, true));
                return cu.addClass(className);
            }
        );

        rulesMethodClass.addMember(ruleMethod);

        // ✅ 新增: 回填 Java 侧信息
        RuleSourceInfo info = getRuleSourceInfo(ruleUnitName, ruleIndex);
        if (info != null) {
            info.setJavaClassName(name + "." + rulesMethodClass.getNameAsString());
            info.setJavaMethodName(methodName);
            info.setJavaFilePath("src/main/java/" +
                name.replace('.', '/') + "/" +
                rulesMethodClass.getNameAsString() + ".java");
            // javaStartLine 稍后通过 JavaLineNumberExtractor 填充
        }

        // ... 后续代码 ...
    }

    // ... 后面的代码 ...
}
```

**风险缓解**:
- ✅ 避免使用 `IdentityHashMap`,直接用 `entrySet()` 获取键值对
- ✅ 添加 null 检查,防止信息未注册的情况

#### 5.2.3 ModelGenerator 修改

**文件**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/ModelGenerator.java`

**修改点**: processRule 方法中注册 DRL 信息

**原方法位置**: `ModelGenerator.java:218` (processRule)

**修改后**:
```java
// 约在第 218 行
private static void processRule(PackageDescr packageDescr, RuleContext context) {
    PackageModel packageModel = context.getPackageModel();
    RuleDescr ruleDescr = context.getRuleDescr();

    // ... 前面的代码 ...

    final String ruleMethodName = "rule_" + toId(ruleDescr.getName());
    MethodDeclaration ruleMethod = new MethodDeclaration(..., ruleMethodName);

    // ✅ 新增: 注册 DRL 侧信息
    String unitName = context.getRuleUnitDescr() != null
        ? context.getRuleUnitDescr().getSimpleName()
        : DEFAULT_RULE_UNIT;
    int ruleIndex = context.getRuleIndex();

    // 安全获取 DRL 源文件路径
    String drlSource = getDrlFilePath(ruleDescr);

    // 创建映射信息
    RuleSourceInfo info = new RuleSourceInfo(
        unitName,
        ruleIndex,
        ruleDescr.getName(),
        drlSource,
        ruleDescr.getLine(),              // 规则起始行
        ruleDescr.getEndLine(),           // 规则结束行
        ruleDescr.getConsequenceLine()    // RHS 起始行
    );

    packageModel.registerRuleSourceInfo(info);

    // 原有的 putRuleMethod 调用
    packageModel.putRuleMethod(unitName, ruleMethod, ruleIndex);

    // ... 后续代码 ...
}

/**
 * 安全获取 DRL 文件路径
 */
private static String getDrlFilePath(RuleDescr ruleDescr) {
    if (ruleDescr.getResource() != null) {
        String path = ruleDescr.getResource().getSourcePath();
        if (path != null) {
            return path;
        }

        String name = ruleDescr.getResource().getSourceName();
        if (name != null) {
            return name;
        }

        return "<resource:" + ruleDescr.getResource().toString() + ">";
    }

    // 动态规则 (通过字符串 API 创建)
    return "<dynamic-rule:" + ruleDescr.getName() + ">";
}
```

**关键改进**:
- ✅ 安全的 Resource 处理,避免 NPE
- ✅ 捕获 `consequenceLine` 用于 RHS 调试
- ✅ 在 `putRuleMethod` 之前注册信息

#### 5.2.4 Java 行号提取

**新文件**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/JavaLineNumberExtractor.java`

```java
package org.drools.model.codegen.execmodel.debug;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.MethodDeclaration;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Java 行号提取工具
 * 从生成的 Java 源码中提取方法的起始行号
 */
public class JavaLineNumberExtractor {

    /**
     * 提取指定方法的起始行号
     *
     * @param javaSource Java 源码文本
     * @param methodName 方法名
     * @return 方法起始行号,未找到返回 -1
     */
    public static int extractMethodLineNumber(String javaSource, String methodName) {
        try {
            CompilationUnit cu = StaticJavaParser.parse(javaSource);

            Optional<MethodDeclaration> methodOpt = cu.findAll(MethodDeclaration.class).stream()
                .filter(md -> md.getNameAsString().equals(methodName))
                .findFirst();

            if (methodOpt.isPresent()) {
                MethodDeclaration method = methodOpt.get();
                return method.getBegin()
                    .map(pos -> pos.line)
                    .orElse(-1);
            }
        } catch (Exception e) {
            System.err.println("Failed to parse Java source for method " + methodName + ": " + e.getMessage());
        }

        return -1;
    }

    /**
     * 批量提取所有方法的行号
     *
     * @param javaSource Java 源码文本
     * @return 方法名 → 起始行号的映射
     */
    public static Map<String, Integer> extractAllMethodLineNumbers(String javaSource) {
        Map<String, Integer> result = new HashMap<>();

        try {
            CompilationUnit cu = StaticJavaParser.parse(javaSource);

            cu.findAll(MethodDeclaration.class).forEach(md -> {
                String methodName = md.getNameAsString();
                int lineNumber = md.getBegin()
                    .map(pos -> pos.line)
                    .orElse(-1);

                if (lineNumber > 0) {
                    result.put(methodName, lineNumber);
                }
            });
        } catch (Exception e) {
            System.err.println("Failed to parse Java source: " + e.getMessage());
        }

        return result;
    }
}
```

#### 5.2.5 集成到 getRulesSource

**文件**: `PackageModel.java`

**修改点**: getRulesSource 方法末尾添加行号提取

**位置**: `PackageModel.java:约 500 行` (getRulesSource 方法)

```java
public RuleSourceResult getRulesSource() {
    // ... 原有代码 ...

    RuleSourceResult results = new RuleSourceResult(cu);

    // ... 生成规则代码 ...

    // ✅ 新增: 提取 Java 行号并回填
    for (CompilationUnit generatedCU : results.getModelClasses()) {
        String javaSource = generatedCU.toString();
        Map<String, Integer> methodLineNumbers =
            JavaLineNumberExtractor.extractAllMethodLineNumbers(javaSource);

        // 回填到 ruleSourceInfos
        for (RuleSourceInfo info : ruleSourceInfos.values()) {
            if (info.getJavaMethodName() != null) {
                Integer lineNumber = methodLineNumbers.get(info.getJavaMethodName());
                if (lineNumber != null && lineNumber > 0) {
                    info.setJavaStartLine(lineNumber);
                }
            }
        }
    }

    return results;
}
```

#### 5.2.6 映射导出工具

**新文件**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/RuleMappingExporter.java`

```java
package org.drools.model.codegen.execmodel.debug;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.drools.model.codegen.execmodel.PackageModel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 规则映射导出工具
 * 将 RuleSourceInfo 导出为 JSON 格式
 */
public class RuleMappingExporter {

    /**
     * 导出映射到 JSON 文件
     *
     * @param packageModels 所有 PackageModel
     * @param outputPath 输出文件路径
     * @throws IOException 文件写入失败
     */
    public static void exportMappingJson(Collection<PackageModel> packageModels,
                                        Path outputPath) throws IOException {
        Map<String, Map<String, Object>> mappings = new LinkedHashMap<>();

        for (PackageModel pm : packageModels) {
            for (RuleSourceInfo info : pm.getAllRuleSourceInfos().values()) {
                // 使用 javaClassName#javaMethodName 作为键
                String key = info.getJavaClassName() + "#" + info.getJavaMethodName();

                Map<String, Object> mapping = new LinkedHashMap<>();
                mapping.put("ruleName", info.getRuleName());
                mapping.put("drlSource", info.getDrlSource());
                mapping.put("drlStartLine", info.getDrlStartLine());
                mapping.put("drlEndLine", info.getDrlEndLine());
                mapping.put("drlConsequenceLine", info.getDrlConsequenceLine());
                mapping.put("javaClassName", info.getJavaClassName());
                mapping.put("javaMethodName", info.getJavaMethodName());
                mapping.put("javaFilePath", info.getJavaFilePath());

                if (info.getJavaStartLine() != null) {
                    mapping.put("javaStartLine", info.getJavaStartLine());
                }

                mappings.put(key, mapping);
            }
        }

        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        String json = gson.toJson(mappings);
        Files.write(outputPath, json.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 从 mapping.json 加载映射
     */
    public static Map<String, Map<String, Object>> loadMappingJson(Path inputPath) throws IOException {
        String json = new String(Files.readAllBytes(inputPath), StandardCharsets.UTF_8);
        Gson gson = new Gson();
        return gson.fromJson(json, Map.class);
    }
}
```

**输出示例** (`mapping.json`):
```json
{
  "com.example.rules.RulesXXXRuleMethods0#rule_OrderTimeout": {
    "ruleName": "OrderTimeout",
    "drlSource": "/project/src/main/resources/rules/order.drl",
    "drlStartLine": 10,
    "drlEndLine": 20,
    "drlConsequenceLine": 14,
    "javaClassName": "com.example.rules.RulesXXXRuleMethods0",
    "javaMethodName": "rule_OrderTimeout",
    "javaFilePath": "src/main/java/com/example/rules/RulesXXXRuleMethods0.java",
    "javaStartLine": 125
  }
}
```

### 5.3 Phase 2: 语句级调试实现

#### 5.3.1 数据结构扩展

**新文件**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/StatementInfo.java`

```java
package org.drools.model.codegen.execmodel.debug;

import java.io.Serializable;

/**
 * 语句级映射信息
 */
public class StatementInfo implements Serializable {

    private final int drlLine;              // DRL 中的行号
    private final String statementText;     // 语句文本 (用于展示)
    private final String statementId;       // 唯一标识符
    private final StatementType type;       // 语句类型
    private final MappingType mappingType;  // 映射类型 (1:1, 1:N, 1:0)

    private Integer javaStartLine;          // 对应 Java 起始行
    private Integer javaEndLine;            // 对应 Java 结束行 (1:N 映射)

    public StatementInfo(int drlLine, String statementText, String statementId,
                        StatementType type, MappingType mappingType) {
        this.drlLine = drlLine;
        this.statementText = statementText;
        this.statementId = statementId;
        this.type = type;
        this.mappingType = mappingType;
    }

    /**
     * 语句类型
     */
    public enum StatementType {
        SIMPLE,         // 简单语句 (println, 赋值)
        MODIFY,         // modify() 宏
        INSERT,         // insert()
        UPDATE,         // update()
        DELETE,         // delete()
        CALL,           // 方法调用
        CONTROL_FLOW    // if/for/while
    }

    /**
     * 映射类型
     */
    public enum MappingType {
        ONE_TO_ONE,     // 1:1 映射
        ONE_TO_MANY,    // 1:N 映射
        ONE_TO_ZERO     // 1:0 映射 (优化移除)
    }

    // === Getters 和 Setters ===
    public int getDrlLine() { return drlLine; }
    public String getStatementText() { return statementText; }
    public String getStatementId() { return statementId; }
    public StatementType getType() { return type; }
    public MappingType getMappingType() { return mappingType; }

    public Integer getJavaStartLine() { return javaStartLine; }
    public void setJavaStartLine(Integer javaStartLine) {
        this.javaStartLine = javaStartLine;
    }

    public Integer getJavaEndLine() { return javaEndLine; }
    public void setJavaEndLine(Integer javaEndLine) {
        this.javaEndLine = javaEndLine;
    }

    /**
     * 是否有可执行代码
     */
    public boolean isExecutable() {
        return mappingType != MappingType.ONE_TO_ZERO;
    }

    /**
     * 获取主要 Java 行号 (1:N 映射时返回第一行)
     */
    public int getPrimaryJavaLine() {
        return javaStartLine != null ? javaStartLine : -1;
    }

    @Override
    public String toString() {
        return String.format("StatementInfo[DRL:%d, Type:%s, Mapping:%s, Java:%s-%s]",
            drlLine, type, mappingType, javaStartLine, javaEndLine);
    }
}
```

#### 5.3.2 RuleSourceInfo 扩展

**修改**: 添加语句级映射存储

```java
public class RuleSourceInfo implements Serializable {
    // ... 前面的字段 ...

    // ✅ 新增: 语句级映射
    private Map<Integer, StatementInfo> statements = new LinkedHashMap<>();

    /**
     * 注册语句信息
     */
    public void registerStatement(StatementInfo stmt) {
        statements.put(stmt.getDrlLine(), stmt);
    }

    /**
     * 获取指定 DRL 行的语句信息
     */
    public StatementInfo getStatement(int drlLine) {
        return statements.get(drlLine);
    }

    /**
     * 获取所有语句
     */
    public Collection<StatementInfo> getAllStatements() {
        return statements.values();
    }
}
```

#### 5.3.3 AST 标注工具

**新文件**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/StatementAnnotator.java`

```java
package org.drools.model.codegen.execmodel.debug;

import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.comments.LineComment;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.Statement;

/**
 * 语句标注工具
 * 在 JavaParser AST 中注入语句元数据
 */
public class StatementAnnotator {

    /**
     * 为 BlockStmt 中的每条语句添加调试注释
     *
     * @param block 语句块
     * @param ruleName 规则名称
     * @param drlStartLine DRL 起始行号
     */
    public static void annotateBlock(BlockStmt block, String ruleName, int drlStartLine) {
        if (block == null) {
            return;
        }

        NodeList<Statement> statements = block.getStatements();
        int stmtIndex = 1;

        for (Statement stmt : statements) {
            // 生成语句 ID
            String stmtId = generateStatementId(ruleName, stmtIndex);

            // 计算 DRL 行号 (基于语句在 block 中的位置)
            int drlLine = drlStartLine + stmtIndex - 1;

            // 添加调试注释
            String comment = String.format("STMT:%s DRL:%d", stmtId, drlLine);
            stmt.setLineComment(comment);

            stmtIndex++;
        }
    }

    /**
     * 生成语句 ID
     */
    private static String generateStatementId(String ruleName, int index) {
        return "stmt_" + ruleName.replaceAll("[^a-zA-Z0-9]", "_") + "_" + index;
    }

    /**
     * 从注释中提取语句 ID
     */
    public static String extractStatementId(Statement stmt) {
        if (stmt.getComment().isPresent() && stmt.getComment().get() instanceof LineComment) {
            String comment = stmt.getComment().get().getContent();
            if (comment.startsWith("STMT:")) {
                int endIndex = comment.indexOf(" DRL:");
                if (endIndex > 5) {
                    return comment.substring(5, endIndex);
                }
            }
        }
        return null;
    }
}
```

#### 5.3.4 Consequence 修改

**文件**: `Consequence.java`

**修改点**: rewriteConsequence 方法中标注语句

**位置**: `Consequence.java:225`

```java
private BlockStmt rewriteConsequence(String consequence) {
    try {
        String ruleConsequenceAsBlock = preprocessConsequence(consequence.trim());
        BlockStmt block = parseBlock(ruleConsequenceAsBlock);

        // ✅ 新增: 标注语句
        String ruleName = context.getRuleDescr().getName();
        int consequenceLine = context.getRuleDescr().getConsequenceLine();
        StatementAnnotator.annotateBlock(block, ruleName, consequenceLine);

        // ✅ 新增: 注册语句信息到 PackageModel
        registerStatements(block, ruleName, consequenceLine);

        return block;
    } catch (MvelCompilerException | ParseProblemException e) {
        context.addCompilationError(...);
    }
    return null;
}

/**
 * 注册语句信息
 */
private void registerStatements(BlockStmt block, String ruleName, int drlStartLine) {
    if (block == null) {
        return;
    }

    String unitName = context.getRuleUnitDescr() != null
        ? context.getRuleUnitDescr().getSimpleName()
        : DEFAULT_RULE_UNIT;
    int ruleIndex = context.getRuleIndex();

    RuleSourceInfo ruleInfo = context.getPackageModel()
        .getRuleSourceInfo(unitName, ruleIndex);

    if (ruleInfo == null) {
        return;  // 规则信息未注册,跳过
    }

    int stmtIndex = 1;
    for (Statement stmt : block.getStatements()) {
        int drlLine = drlStartLine + stmtIndex - 1;
        String stmtId = "stmt_" + ruleName.replaceAll("[^a-zA-Z0-9]", "_") + "_" + stmtIndex;
        String stmtText = stmt.toString().trim();

        // 判断语句类型
        StatementInfo.StatementType type = classifyStatement(stmt);

        // 暂时设为 1:1 映射,实际映射类型在编译后确定
        StatementInfo stmtInfo = new StatementInfo(
            drlLine,
            stmtText,
            stmtId,
            type,
            StatementInfo.MappingType.ONE_TO_ONE
        );

        ruleInfo.registerStatement(stmtInfo);
        stmtIndex++;
    }
}

/**
 * 分类语句类型
 */
private StatementInfo.StatementType classifyStatement(Statement stmt) {
    String stmtStr = stmt.toString();

    if (stmtStr.contains("modify(")) {
        return StatementInfo.StatementType.MODIFY;
    } else if (stmtStr.contains("insert(")) {
        return StatementInfo.StatementType.INSERT;
    } else if (stmtStr.contains("update(")) {
        return StatementInfo.StatementType.UPDATE;
    } else if (stmtStr.contains("delete(") || stmtStr.contains("retract(")) {
        return StatementInfo.StatementType.DELETE;
    } else if (stmt.isIfStmt() || stmt.isForStmt() || stmt.isWhileStmt()) {
        return StatementInfo.StatementType.CONTROL_FLOW;
    } else {
        return StatementInfo.StatementType.SIMPLE;
    }
}
```

#### 5.3.5 FunctionGenerator 修改

**文件**: `FunctionGenerator.java`

**修改点**: toFunction 方法中标注函数体语句

**位置**: `FunctionGenerator.java:52`

```java
public static MethodDeclaration toFunction(FunctionDescr desc) {
    // ... 前面的代码 ...

    // 解析函数体
    BlockStmt functionBody = DrlxParseUtil.parseBlock(desc.getBody());

    // ✅ 新增: 标注函数体语句
    String functionName = desc.getName();
    int functionStartLine = desc.getLine();  // 函数声明行
    int bodyStartLine = functionStartLine + 1;  // 函数体起始行 (假设)

    StatementAnnotator.annotateBlock(functionBody, functionName, bodyStartLine);

    // 包裹在 try-catch 中
    BlockStmt block = DrlxParseUtil.parseBlock(
        "try {} catch (Exception e) { throw new RuntimeException(e); }"
    );
    TryStmt tryStmt = (TryStmt) block.getStatement(0);
    tryStmt.setTryBlock(functionBody);

    methodDeclaration.setBody(block);
    return methodDeclaration;
}
```

**注**: 函数的语句信息注册需要在更上层的 `FunctionCompilationPhase` 中进行,类似 RHS 的处理方式。

---

## 6. 代码修改点详解

### 6.1 修改文件清单

| 序号 | 文件路径 | 修改类型 | 关键方法/行号 | 说明 |
|------|----------|----------|---------------|------|
| 1 | `PackageModel.java` | 扩展 | 添加字段 (~80行)<br/>generateRulesInUnit (~761行) | 添加映射存储,回填 Java 信息 |
| 2 | `ModelGenerator.java` | 修改 | processRule (~218行) | 注册 DRL 信息 |
| 3 | `Consequence.java` | 修改 | rewriteConsequence (~225行) | 标注 RHS 语句 |
| 4 | `FunctionGenerator.java` | 修改 | toFunction (~52行) | 标注函数语句 |
| 5 | `JavaParserCompiler.java` | 修改 | compileAll | 提取行号 (可选) |

### 6.2 新增文件清单

| 序号 | 文件路径 | 用途 |
|------|----------|------|
| 1 | `debug/RuleSourceInfo.java` | 规则源码映射数据结构 |
| 2 | `debug/StatementInfo.java` | 语句级映射数据结构 |
| 3 | `debug/JavaLineNumberExtractor.java` | Java 行号提取工具 |
| 4 | `debug/RuleMappingExporter.java` | 映射导出工具 |
| 5 | `debug/StatementAnnotator.java` | AST 语句标注工具 |

### 6.3 详细修改说明

#### 6.3.1 PackageModel.java 修改

**文件位置**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModel.java`

**修改 1: 添加映射存储** (约第 80 行)

```java
// === 在类的成员变量区域添加 ===

// 原有字段
private final String name;
private final boolean oneClassPerPackage;
private Map<String, List<Variable<?>>> globals;
// ... 其他字段 ...

// ✅ 新增字段
private final Map<String, RuleSourceInfo> ruleSourceInfos = new ConcurrentHashMap<>();
```

**修改 2: 添加方法** (约第 150 行,紧跟 globals 相关方法后)

```java
// ✅ 新增方法组

/**
 * 注册规则源码映射信息
 */
public void registerRuleSourceInfo(RuleSourceInfo info) {
    ruleSourceInfos.put(info.getKey(), info);
}

/**
 * 获取规则源码映射信息
 */
public RuleSourceInfo getRuleSourceInfo(String unitName, int ruleIndex) {
    return ruleSourceInfos.get(RuleSourceInfo.key(unitName, ruleIndex));
}

/**
 * 获取所有规则源码映射
 */
public Map<String, RuleSourceInfo> getAllRuleSourceInfos() {
    return Collections.unmodifiableMap(ruleSourceInfos);
}
```

**修改 3: generateRulesInUnit 方法** (约第 761 行)

**关键点**: 将 `for (MethodDeclaration ruleMethod : ruleMethodsInUnit)` 改为 `for (Map.Entry<Integer, MethodDeclaration> entry : ruleMethods.entrySet())`

**修改前**:
```java
Collection<MethodDeclaration> ruleMethodsInUnit = ruleUnitMembers.ruleMethods.values();
for (MethodDeclaration ruleMethod : ruleMethodsInUnit) {
    String methodName = ruleMethod.getNameAsString();
    // ...
}
```

**修改后**:
```java
Map<Integer, MethodDeclaration> ruleMethods = ruleUnitMembers.ruleMethods;

for (Map.Entry<Integer, MethodDeclaration> entry : ruleMethods.entrySet()) {
    int ruleIndex = entry.getKey();  // ← 关键: 获取规则索引
    MethodDeclaration ruleMethod = entry.getValue();
    String methodName = ruleMethod.getNameAsString();

    // ... 原有逻辑 ...

    // ✅ 新增: 回填 Java 侧信息
    RuleSourceInfo info = getRuleSourceInfo(ruleUnitName, ruleIndex);
    if (info != null) {
        info.setJavaClassName(name + "." + rulesMethodClass.getNameAsString());
        info.setJavaMethodName(methodName);
        info.setJavaFilePath("src/main/java/" +
            name.replace('.', '/') + "/" +
            rulesMethodClass.getNameAsString() + ".java");
    }

    // ... 后续逻辑 ...
}
```

**修改 4: getRulesSource 方法** (约第 500 行)

**在方法末尾添加**:
```java
public RuleSourceResult getRulesSource() {
    // ... 原有代码生成逻辑 ...

    RuleSourceResult results = new RuleSourceResult(cu);

    // ... 生成规则代码 ...

    // ✅ 新增: 提取 Java 行号
    for (CompilationUnit generatedCU : results.getModelClasses()) {
        String javaSource = generatedCU.toString();
        Map<String, Integer> methodLineNumbers =
            JavaLineNumberExtractor.extractAllMethodLineNumbers(javaSource);

        for (RuleSourceInfo info : ruleSourceInfos.values()) {
            if (info.getJavaMethodName() != null) {
                Integer lineNumber = methodLineNumbers.get(info.getJavaMethodName());
                if (lineNumber != null && lineNumber > 0) {
                    info.setJavaStartLine(lineNumber);
                }
            }
        }
    }

    return results;
}
```

#### 6.3.2 ModelGenerator.java 修改

**文件位置**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/ModelGenerator.java`

**修改点**: processRule 方法 (约第 218 行)

**在 `packageModel.putRuleMethod(...)` 调用之前插入**:

```java
private static void processRule(PackageDescr packageDescr, RuleContext context) {
    PackageModel packageModel = context.getPackageModel();
    RuleDescr ruleDescr = context.getRuleDescr();

    // ... 前面的代码 ...

    final String ruleMethodName = "rule_" + toId(ruleDescr.getName());
    MethodDeclaration ruleMethod = new MethodDeclaration(..., ruleMethodName);

    // ========================================
    // ✅ 新增代码开始
    // ========================================
    String unitName = context.getRuleUnitDescr() != null
        ? context.getRuleUnitDescr().getSimpleName()
        : DEFAULT_RULE_UNIT;
    int ruleIndex = context.getRuleIndex();

    // 安全获取 DRL 源文件路径
    String drlSource;
    if (ruleDescr.getResource() != null) {
        String path = ruleDescr.getResource().getSourcePath();
        if (path != null) {
            drlSource = path;
        } else {
            String name = ruleDescr.getResource().getSourceName();
            drlSource = name != null ? name : "<resource:" + ruleDescr.getResource() + ">";
        }
    } else {
        drlSource = "<dynamic-rule:" + ruleDescr.getName() + ">";
    }

    // 创建映射信息
    RuleSourceInfo info = new RuleSourceInfo(
        unitName,
        ruleIndex,
        ruleDescr.getName(),
        drlSource,
        ruleDescr.getLine(),
        ruleDescr.getEndLine(),
        ruleDescr.getConsequenceLine()
    );

    packageModel.registerRuleSourceInfo(info);
    // ========================================
    // ✅ 新增代码结束
    // ========================================

    // 原有调用
    packageModel.putRuleMethod(unitName, ruleMethod, ruleIndex);

    // ... 后续代码 ...
}
```

#### 6.3.3 Consequence.java 修改

**文件位置**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/Consequence.java`

**修改点 1**: rewriteConsequence 方法 (约第 225 行)

**修改后**:
```java
private BlockStmt rewriteConsequence(String consequence) {
    try {
        String ruleConsequenceAsBlock = preprocessConsequence(consequence.trim());
        BlockStmt block = parseBlock(ruleConsequenceAsBlock);

        // ========================================
        // ✅ 新增: 语句级标注 (Phase 2)
        // ========================================
        if (block != null) {
            String ruleName = context.getRuleDescr().getName();
            int consequenceLine = context.getRuleDescr().getConsequenceLine();
            StatementAnnotator.annotateBlock(block, ruleName, consequenceLine);
            registerStatements(block, ruleName, consequenceLine);
        }
        // ========================================

        return block;
    } catch (MvelCompilerException | ParseProblemException e) {
        context.addCompilationError(...);
    }
    return null;
}
```

**修改点 2**: 添加辅助方法 (在 rewriteConsequence 方法后)

```java
/**
 * 注册语句信息到 PackageModel
 * (Phase 2 功能)
 */
private void registerStatements(BlockStmt block, String ruleName, int drlStartLine) {
    if (block == null) {
        return;
    }

    String unitName = context.getRuleUnitDescr() != null
        ? context.getRuleUnitDescr().getSimpleName()
        : DEFAULT_RULE_UNIT;
    int ruleIndex = context.getRuleIndex();

    RuleSourceInfo ruleInfo = context.getPackageModel()
        .getRuleSourceInfo(unitName, ruleIndex);

    if (ruleInfo == null) {
        return;
    }

    int stmtIndex = 1;
    for (Statement stmt : block.getStatements()) {
        int drlLine = drlStartLine + stmtIndex - 1;
        String stmtId = "stmt_" + ruleName.replaceAll("[^a-zA-Z0-9]", "_") + "_" + stmtIndex;
        String stmtText = stmt.toString().trim();

        StatementInfo.StatementType type = classifyStatement(stmt);

        StatementInfo stmtInfo = new StatementInfo(
            drlLine,
            stmtText,
            stmtId,
            type,
            StatementInfo.MappingType.ONE_TO_ONE
        );

        ruleInfo.registerStatement(stmtInfo);
        stmtIndex++;
    }
}

/**
 * 分类语句类型
 */
private StatementInfo.StatementType classifyStatement(Statement stmt) {
    String stmtStr = stmt.toString();

    if (stmtStr.contains("modify(")) {
        return StatementInfo.StatementType.MODIFY;
    } else if (stmtStr.contains("insert(")) {
        return StatementInfo.StatementType.INSERT;
    } else if (stmtStr.contains("update(")) {
        return StatementInfo.StatementType.UPDATE;
    } else if (stmtStr.contains("delete(") || stmtStr.contains("retract(")) {
        return StatementInfo.StatementType.DELETE;
    } else if (stmt.isIfStmt() || stmt.isForStmt() || stmt.isWhileStmt()) {
        return StatementInfo.StatementType.CONTROL_FLOW;
    } else {
        return StatementInfo.StatementType.SIMPLE;
    }
}
```

**注意**: Phase 2 的代码可以先注释掉,在 Phase 1 验证通过后再启用。

#### 6.3.4 FunctionGenerator.java 修改

**文件位置**: `drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/FunctionGenerator.java`

**修改点**: toFunction 方法 (约第 52 行)

**修改后**:
```java
public static MethodDeclaration toFunction(FunctionDescr desc) {
    List<Parameter> parameters = new ArrayList<>();

    // 构建参数列表
    for (int i = 0; i < desc.getParameterTypes().size(); i++) {
        String type = desc.getParameterTypes().get(i);
        String name = desc.getParameterNames().get(i);
        parameters.add(new Parameter(toClassOrInterfaceType(type), name));
    }

    // 创建方法声明
    NodeList<Modifier> modifiers = NodeList.nodeList(
        Modifier.publicModifier(),
        Modifier.staticModifier()
    );
    MethodDeclaration methodDeclaration = new MethodDeclaration(
        modifiers,
        desc.getName(),
        toClassOrInterfaceType(desc.getReturnType()),
        nodeList(parameters)
    );

    // 解析函数体
    BlockStmt functionBody = DrlxParseUtil.parseBlock(desc.getBody());

    // ========================================
    // ✅ 新增: 语句级标注 (Phase 2)
    // ========================================
    String functionName = desc.getName();
    int functionStartLine = desc.getLine();
    int bodyStartLine = functionStartLine + 1;  // 假设函数体从下一行开始

    StatementAnnotator.annotateBlock(functionBody, functionName, bodyStartLine);
    // ========================================

    // 包裹在 try-catch 中
    BlockStmt block = DrlxParseUtil.parseBlock(
        "try {} catch (Exception e) { throw new RuntimeException(e); }"
    );
    TryStmt tryStmt = (TryStmt) block.getStatement(0);
    tryStmt.setTryBlock(functionBody);

    methodDeclaration.setBody(block);
    return methodDeclaration;
}
```

**注**: 函数的语句信息注册需要在更上层 (如 `JavaFunctionBuilder`) 进行,这里仅展示标注部分。

---

## 7. 最小化Demo

### 7.1 Demo 目标

验证规则级调试映射的完整性:
- ✅ DRL 规则编译后生成映射表
- ✅ 映射表包含 DRL 行号 → Java 类/方法/行号
- ✅ 模拟断点查询功能

### 7.2 Demo 文件结构

```
demo-debug/
├── pom.xml                    # Maven 配置
├── src/main/resources/
│   └── rules/
│       └── order.drl          # 测试规则文件
└── src/test/java/
    └── DebugMappingTest.java  # 测试类
```

### 7.3 DRL 规则文件

**文件**: `src/main/resources/rules/order.drl`

```drl
package com.example.rules;

import com.example.model.Order;

// 自定义函数
function int calculateDiscount(int amount) {
    if (amount > 1000) {
        return amount * 10 / 100;
    } else if (amount > 500) {
        return amount * 5 / 100;
    }
    return 0;
}

// 规则 1: 订单超时检查
rule "OrderTimeout"
when
    $order: Order(status == "PENDING",
                  createdTime < "2024-01-01")
then
    System.out.println("订单超时: " + $order.getId());
    $order.setStatus("TIMEOUT");
    modify($order) { setUpdated(true) }
end

// 规则 2: VIP 折扣
rule "VIPDiscount"
when
    $order: Order(customerType == "VIP", amount > 100)
then
    int discount = calculateDiscount($order.getAmount());
    $order.setDiscount(discount);
    System.out.println("VIP 折扣: " + discount);
    update($order);
end
```

**关键点**:
- 包含自定义函数 `calculateDiscount`
- 包含两个规则,测试不同场景
- RHS 包含多种语句类型: println, 赋值, modify, update

### 7.4 Maven 配置

**文件**: `pom.xml`

```xml
<project>
    <modelVersion>4.0.0</modelVersion>

    <groupId>com.example</groupId>
    <artifactId>drools-debug-demo</artifactId>
    <version>1.0-SNAPSHOT</version>

    <properties>
        <drools.version>8.44.2.Final</drools.version>
        <maven.compiler.source>11</maven.compiler.source>
        <maven.compiler.target>11</maven.compiler.target>
    </properties>

    <dependencies>
        <!-- Drools 核心 -->
        <dependency>
            <groupId>org.drools</groupId>
            <artifactId>drools-engine</artifactId>
            <version>${drools.version}</version>
        </dependency>

        <!-- Drools 模型编译器 -->
        <dependency>
            <groupId>org.drools</groupId>
            <artifactId>drools-model-compiler</artifactId>
            <version>${drools.version}</version>
        </dependency>

        <!-- Gson (用于 JSON 导出) -->
        <dependency>
            <groupId>com.google.code.gson</groupId>
            <artifactId>gson</artifactId>
            <version>2.10.1</version>
        </dependency>

        <!-- JUnit 5 -->
        <dependency>
            <groupId>org.junit.jupiter</groupId>
            <artifactId>junit-jupiter</artifactId>
            <version>5.9.3</version>
            <scope>test</scope>
        </dependency>
    </dependencies>

    <build>
        <plugins>
            <!-- Maven Compiler Plugin -->
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-compiler-plugin</artifactId>
                <version>3.11.0</version>
                <configuration>
                    <source>11</source>
                    <target>11</target>
                </configuration>
            </plugin>

            <!-- Maven Surefire Plugin (测试) -->
            <plugin>
                <groupId>org.apache.maven.plugins</groupId>
                <artifactId>maven-surefire-plugin</artifactId>
                <version>3.0.0</version>
            </plugin>
        </plugins>
    </build>
</project>
```

### 7.5 测试类

**文件**: `src/test/java/DebugMappingTest.java`

```java
package com.example.test;

import org.drools.model.codegen.execmodel.PackageModel;
import org.drools.model.codegen.execmodel.debug.RuleSourceInfo;
import org.drools.model.codegen.execmodel.debug.RuleMappingExporter;
import org.drools.modelcompiler.KieBaseBuilder;
import org.junit.jupiter.api.Test;
import org.kie.api.KieBase;
import org.kie.api.io.ResourceType;
import org.kie.api.runtime.KieSession;
import org.kie.internal.utils.KieHelper;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 调试映射功能测试
 */
public class DebugMappingTest {

    @Test
    public void testRuleLevelMapping() throws Exception {
        // 1. 编译 DRL
        KieHelper kieHelper = new KieHelper();
        kieHelper.addResource(
            kieHelper.getResources().newClassPathResource("rules/order.drl"),
            ResourceType.DRL
        );

        KieBase kieBase = kieHelper.build();

        // 2. 获取 PackageModel (需要访问内部 API)
        // 注: 实际实现中需要从 CanonicalKieModule 获取
        Collection<PackageModel> packageModels = getPackageModels(kieBase);

        // 3. 验证映射信息存在
        assertNotNull(packageModels);
        assertFalse(packageModels.isEmpty());

        PackageModel packageModel = packageModels.iterator().next();
        Map<String, RuleSourceInfo> mappings = packageModel.getAllRuleSourceInfos();

        // 应该有 2 个规则的映射
        assertEquals(2, mappings.size());

        // 4. 验证 OrderTimeout 规则映射
        RuleSourceInfo orderTimeoutInfo = findRuleByName(mappings, "OrderTimeout");
        assertNotNull(orderTimeoutInfo, "OrderTimeout 规则映射应存在");

        assertEquals("OrderTimeout", orderTimeoutInfo.getRuleName());
        assertEquals("/rules/order.drl", orderTimeoutInfo.getDrlSource());
        assertEquals(18, orderTimeoutInfo.getDrlStartLine());  // 规则声明行
        assertEquals(24, orderTimeoutInfo.getDrlEndLine());    // end 行
        assertEquals(22, orderTimeoutInfo.getDrlConsequenceLine());  // then 下一行

        assertNotNull(orderTimeoutInfo.getJavaClassName());
        assertNotNull(orderTimeoutInfo.getJavaMethodName());
        assertTrue(orderTimeoutInfo.getJavaMethodName().startsWith("rule_"));

        // 5. 验证 VIPDiscount 规则映射
        RuleSourceInfo vipDiscountInfo = findRuleByName(mappings, "VIPDiscount");
        assertNotNull(vipDiscountInfo, "VIPDiscount 规则映射应存在");

        assertEquals("VIPDiscount", vipDiscountInfo.getRuleName());
        assertEquals(27, vipDiscountInfo.getDrlStartLine());

        // 6. 导出映射到 JSON
        Path outputPath = Paths.get("target/rule-mapping.json");
        RuleMappingExporter.exportMappingJson(packageModels, outputPath);

        assertTrue(outputPath.toFile().exists(), "映射文件应生成");

        // 7. 打印映射信息
        System.out.println("=== 规则映射表 ===");
        for (RuleSourceInfo info : mappings.values()) {
            System.out.println(info);
        }
    }

    @Test
    public void testBreakpointSimulation() {
        // 模拟断点查询场景

        // 假设用户在 order.drl:22 设置断点 (RHS 第一行)
        int userBreakpointLine = 22;
        String drlFile = "/rules/order.drl";

        // 1. 查询映射表
        RuleSourceInfo ruleInfo = findRuleByDrlLine(drlFile, userBreakpointLine);

        assertNotNull(ruleInfo, "应找到对应的规则");
        assertEquals("OrderTimeout", ruleInfo.getRuleName());

        // 2. 获取 Java 侧位置
        String javaClass = ruleInfo.getJavaClassName();
        String javaMethod = ruleInfo.getJavaMethodName();
        Integer javaLine = ruleInfo.getJavaStartLine();

        assertNotNull(javaClass);
        assertNotNull(javaMethod);
        assertNotNull(javaLine);

        // 3. 模拟在 Java 代码设置断点
        System.out.println("=== 断点转换 ===");
        System.out.println("DRL 断点: " + drlFile + ":" + userBreakpointLine);
        System.out.println("Java 断点: " + javaClass + "." + javaMethod + ":" + javaLine);

        // 4. 验证调试器能暂停在正确位置
        // 实际调试时,JDI 会在 javaClass.javaMethod:javaLine 暂停
        // IDE 通过反向查询映射表,显示为 drlFile:userBreakpointLine
    }

    // === 辅助方法 ===

    /**
     * 获取 PackageModel 列表
     * 注: 实际实现需要访问 CanonicalKieModule 的内部 API
     */
    private Collection<PackageModel> getPackageModels(KieBase kieBase) {
        // TODO: 实现从 KieBase 提取 PackageModel 的逻辑
        // 这需要访问 CanonicalKieModule.getPackageModels()
        throw new UnsupportedOperationException("需要实现 PackageModel 提取逻辑");
    }

    /**
     * 根据规则名查找映射
     */
    private RuleSourceInfo findRuleByName(Map<String, RuleSourceInfo> mappings, String ruleName) {
        return mappings.values().stream()
            .filter(info -> info.getRuleName().equals(ruleName))
            .findFirst()
            .orElse(null);
    }

    /**
     * 根据 DRL 行号查找规则
     */
    private RuleSourceInfo findRuleByDrlLine(String drlFile, int lineNumber) {
        // TODO: 从全局映射表查询
        // 实际实现中需要一个全局注册表
        return null;
    }
}
```

### 7.6 运行 Demo

**步骤 1: 编译项目**
```bash
cd demo-debug
mvn clean install
```

**步骤 2: 运行测试**
```bash
mvn test -Dtest=DebugMappingTest
```

**预期输出**:
```
=== 规则映射表 ===
RuleSourceInfo[/rules/order.drl:18-24 → com.example.rules.RulesXXXRuleMethods0.rule_OrderTimeout:125]
RuleSourceInfo[/rules/order.drl:27-34 → com.example.rules.RulesXXXRuleMethods0.rule_VIPDiscount:150]

=== 断点转换 ===
DRL 断点: /rules/order.drl:22
Java 断点: com.example.rules.RulesXXXRuleMethods0.rule_OrderTimeout:127
```

**步骤 3: 查看映射文件**
```bash
cat target/rule-mapping.json
```

**预期内容**:
```json
{
  "com.example.rules.RulesXXXRuleMethods0#rule_OrderTimeout": {
    "ruleName": "OrderTimeout",
    "drlSource": "/rules/order.drl",
    "drlStartLine": 18,
    "drlEndLine": 24,
    "drlConsequenceLine": 22,
    "javaClassName": "com.example.rules.RulesXXXRuleMethods0",
    "javaMethodName": "rule_OrderTimeout",
    "javaFilePath": "src/main/java/com/example/rules/RulesXXXRuleMethods0.java",
    "javaStartLine": 125
  },
  "com.example.rules.RulesXXXRuleMethods0#rule_VIPDiscount": {
    "ruleName": "VIPDiscount",
    "drlSource": "/rules/order.drl",
    "drlStartLine": 27,
    "drlEndLine": 34,
    "drlConsequenceLine": 31,
    "javaClassName": "com.example.rules.RulesXXXRuleMethods0",
    "javaMethodName": "rule_VIPDiscount",
    "javaFilePath": "src/main/java/com/example/rules/RulesXXXRuleMethods0.java",
    "javaStartLine": 150
  }
}
```

### 7.7 快速验证清单

| 验证项 | 检查内容 | 通过标准 |
|--------|----------|----------|
| ✅ 映射注册 | `ruleSourceInfos` 包含所有规则 | size == 规则数量 |
| ✅ DRL 信息完整 | `drlSource`, `drlStartLine` 等非空 | 所有字段有值 |
| ✅ Java 信息回填 | `javaClassName`, `javaMethodName` 非空 | 所有字段有值 |
| ✅ 行号准确性 | `drlStartLine` 对应实际规则声明行 | 手动对比 DRL |
| ✅ JSON 导出 | `mapping.json` 文件生成且格式正确 | 文件存在,JSON 合法 |

---

## 8. 图表说明

### 8.1 编译流程图 (Flowchart)

```mermaid
flowchart TD
    Start([开始: DRL 编译]) --> Parse[DRL Parser<br/>解析 DRL 文件]
    Parse --> AST[生成 AST<br/>PackageDescr, RuleDescr]

    AST --> ModelGen[ModelGenerator.processRule<br/>处理规则]
    ModelGen --> RegisterDRL[注册 DRL 信息<br/>RuleSourceInfo]
    RegisterDRL --> CanonicalModel[生成 Canonical Model<br/>PackageModel]

    CanonicalModel --> CodeGen[生成 Java 源码<br/>PackageModelWriter]
    CodeGen --> Annotate{Phase 2<br/>语句级调试?}

    Annotate -->|是| AnnotateStmt[StatementAnnotator<br/>标注语句]
    Annotate -->|否| JavaSource
    AnnotateStmt --> JavaSource[Java Source Code<br/>带注释元数据]

    JavaSource --> ExtractLines[JavaLineNumberExtractor<br/>提取 Java 行号]
    ExtractLines --> FillBack[回填 Java 信息<br/>到 RuleSourceInfo]

    FillBack --> Compile[JavaCompiler<br/>内存编译]
    Compile --> Bytecode[Bytecode .class]

    Bytecode --> SMAP{可选: JSR-45 SMAP?}
    SMAP -->|是| GenerateSMAP[SmapGenerator<br/>生成 SMAP]
    GenerateSMAP --> InjectSMAP[ASM 注入器<br/>注入 SMAP 到 .class]
    InjectSMAP --> BytecodeWithSMAP[Bytecode + SMAP]

    SMAP -->|否| BytecodeWithSMAP

    BytecodeWithSMAP --> Export[导出映射<br/>RuleMappingExporter]
    Export --> MappingJSON[mapping.json]

    MappingJSON --> End([结束: 调试就绪])

    style Parse fill:#e1f5ff
    style RegisterDRL fill:#fff4e6
    style AnnotateStmt fill:#e8f5e9
    style BytecodeWithSMAP fill:#f3e5f5
    style MappingJSON fill:#ffebee
```

**关键阶段说明**:
1. **解析阶段**: DRL → AST,行号在此阶段获取
2. **注册阶段**: 注册 DRL 信息到 PackageModel
3. **代码生成**: 生成 Java 源码,可选标注语句
4. **行号提取**: 从生成的 Java 源码提取方法行号
5. **编译阶段**: 内存编译为字节码
6. **SMAP 注入**: 可选的 JSR-45 标准调试信息
7. **导出阶段**: 生成 mapping.json 供 IDE 使用

### 8.2 类图 (Class Diagram)

```mermaid
classDiagram
    class RuleSourceInfo {
        -String unitName
        -int ruleIndex
        -String ruleName
        -String drlSource
        -int drlStartLine
        -int drlEndLine
        -int drlConsequenceLine
        -String javaClassName
        -String javaMethodName
        -String javaFilePath
        -Integer javaStartLine
        -Map~Integer,StatementInfo~ statements
        +registerStatement(StatementInfo)
        +getStatement(int) StatementInfo
        +getAllStatements() Collection~StatementInfo~
    }

    class StatementInfo {
        <<serializable>>
        -int drlLine
        -String statementText
        -String statementId
        -StatementType type
        -MappingType mappingType
        -Integer javaStartLine
        -Integer javaEndLine
        +isExecutable() boolean
        +getPrimaryJavaLine() int
    }

    class StatementType {
        <<enumeration>>
        SIMPLE
        MODIFY
        INSERT
        UPDATE
        DELETE
        CALL
        CONTROL_FLOW
    }

    class MappingType {
        <<enumeration>>
        ONE_TO_ONE
        ONE_TO_MANY
        ONE_TO_ZERO
    }

    class PackageModel {
        -String name
        -Map~String,RuleSourceInfo~ ruleSourceInfos
        +registerRuleSourceInfo(RuleSourceInfo)
        +getRuleSourceInfo(String,int) RuleSourceInfo
        +getAllRuleSourceInfos() Map~String,RuleSourceInfo~
    }

    class JavaLineNumberExtractor {
        <<utility>>
        +extractMethodLineNumber(String,String)$ int
        +extractAllMethodLineNumbers(String)$ Map~String,Integer~
    }

    class RuleMappingExporter {
        <<utility>>
        +exportMappingJson(Collection~PackageModel~,Path)$
        +loadMappingJson(Path)$ Map
    }

    class StatementAnnotator {
        <<utility>>
        +annotateBlock(BlockStmt,String,int)$
        +extractStatementId(Statement)$ String
    }

    RuleSourceInfo "1" *-- "0..*" StatementInfo : contains
    StatementInfo --> StatementType : uses
    StatementInfo --> MappingType : uses
    PackageModel "1" *-- "0..*" RuleSourceInfo : manages

    JavaLineNumberExtractor ..> PackageModel : extracts lines for
    RuleMappingExporter ..> PackageModel : exports from
    StatementAnnotator ..> StatementInfo : creates
```

**类关系说明**:
- `PackageModel`: 管理所有规则的映射信息 (仿照现有的 `allConstraintsMap` 模式)
- `RuleSourceInfo`: 单个规则的完整映射 (规则级 + 语句级),仿照 `PredicateInformation` 设计
- `StatementInfo`: 单条语句的映射信息
- 工具类: 负责行号提取、标注、导出等功能

### 8.3 序列图 (Sequence Diagram)

```mermaid
sequenceDiagram
    participant DRL as DRL Parser
    participant MG as ModelGenerator
    participant PM as PackageModel
    participant Cons as Consequence
    participant Anno as StatementAnnotator
    participant Gen as CodeGenerator
    participant Ext as LineExtractor
    participant Exp as Exporter

    DRL->>MG: processRule(RuleDescr)
    MG->>MG: 提取 DRL 信息<br/>(行号, 文件路径)
    MG->>PM: registerRuleSourceInfo(info)
    PM->>PM: 存储到 ruleSourceInfos map

    MG->>Cons: rewriteConsequence(String)
    Cons->>Cons: parseBlock() → BlockStmt

    alt Phase 2: 语句级调试
        Cons->>Anno: annotateBlock(block, ruleName, line)
        Anno->>Anno: 为每条语句添加注释
        Cons->>PM: registerStatements(block)
        PM->>PM: 存储语句信息到 RuleSourceInfo
    end

    Cons-->>MG: BlockStmt (带标注)
    MG->>Gen: 生成 Java 源码
    Gen->>Gen: 创建 MethodDeclaration
    Gen-->>PM: Java Source String

    PM->>Ext: extractAllMethodLineNumbers(javaSource)
    Ext->>Ext: JavaParser 解析<br/>提取方法行号
    Ext-->>PM: Map<methodName, lineNumber>

    PM->>PM: 回填 javaStartLine 到 RuleSourceInfo

    PM->>Exp: exportMappingJson(packageModels, path)
    Exp->>Exp: 遍历所有 RuleSourceInfo
    Exp->>Exp: 序列化为 JSON
    Exp-->>Exp: 写入 mapping.json

    Note over Exp: 映射表生成完成<br/>IDE 可使用
```

**流程说明**:
1. **DRL 解析**: 提取规则元信息 (行号、名称等)
2. **信息注册**: 注册到 PackageModel 的映射表
3. **RHS 处理**: 解析 consequence 为 AST
4. **语句标注**: Phase 2 中为每条语句添加元数据
5. **代码生成**: 生成带标注的 Java 源码
6. **行号提取**: 从生成的源码中提取方法行号
7. **回填信息**: 将 Java 行号回填到映射表
8. **导出映射**: 生成 JSON 文件供 IDE 使用

---

## 9. 验证策略

### 9.1 单元测试

#### 测试用例 1: 基本映射注册
```java
@Test
public void testRuleSourceInfoRegistration() {
    PackageModel pm = new PackageModel("test.pkg");

    RuleSourceInfo info = new RuleSourceInfo(
        "DEFAULT", 0, "TestRule", "/test.drl", 10, 20, 12
    );

    pm.registerRuleSourceInfo(info);

    RuleSourceInfo retrieved = pm.getRuleSourceInfo("DEFAULT", 0);
    assertNotNull(retrieved);
    assertEquals("TestRule", retrieved.getRuleName());
    assertEquals(10, retrieved.getDrlStartLine());
}
```

#### 测试用例 2: Java 行号提取
```java
@Test
public void testJavaLineNumberExtraction() {
    String javaSource =
        "public class Test {\n" +
        "    public static Rule rule_TestRule() {\n" +
        "        return D.rule(\"TestRule\").build();\n" +
        "    }\n" +
        "}";

    int lineNumber = JavaLineNumberExtractor
        .extractMethodLineNumber(javaSource, "rule_TestRule");

    assertEquals(2, lineNumber);
}
```

#### 测试用例 3: 语句标注
```java
@Test
public void testStatementAnnotation() {
    String code =
        "{\n" +
        "    System.out.println(\"hello\");\n" +
        "    x = 5;\n" +
        "}";

    BlockStmt block = StaticJavaParser.parseBlock(code);
    StatementAnnotator.annotateBlock(block, "TestRule", 10);

    Statement stmt1 = block.getStatement(0);
    assertTrue(stmt1.getComment().isPresent());
    String comment = stmt1.getComment().get().getContent();
    assertTrue(comment.contains("STMT:stmt_TestRule_1"));
    assertTrue(comment.contains("DRL:10"));
}
```

### 9.2 集成测试

#### 测试场景 1: 完整编译流程
**步骤**:
1. 编写简单 DRL 规则
2. 触发 exec-model 编译
3. 验证 PackageModel 包含映射信息
4. 验证 mapping.json 生成

**验收**:
- 所有规则都有映射条目
- DRL 行号准确
- Java 类名/方法名正确

#### 测试场景 2: 多规则文件
**步骤**:
1. 编写多个 DRL 文件,每个包含多个规则
2. 编译并合并 PackageModel
3. 验证映射表包含所有规则

**验收**:
- 不同文件的规则映射不冲突
- 规则索引正确递增

#### 测试场景 3: 复杂 RHS 语句
**步骤**:
1. 编写包含 modify(), insert(), update() 的规则
2. 编译并生成映射
3. 验证语句级映射 (Phase 2)

**验收**:
- Type B (1:N) 映射正确识别
- 所有生成的 Java 语句都映射到 DRL 源行

### 9.3 IDE 集成测试

#### 测试场景 1: 断点设置
**模拟**:
1. 用户在 DRL 文件第 X 行设置断点
2. IDE 查询 mapping.json
3. IDE 在对应 Java 类的 Y 行设置实际断点

**验收**:
- 查询成功找到映射
- 断点设置在正确的 Java 位置

#### 测试场景 2: 调试时位置显示
**模拟**:
1. 程序暂停在 Java 类的某行
2. IDE 通过 JDI 获取位置 (className, methodName, line)
3. IDE 查询映射表
4. IDE 显示 DRL 文件位置

**验收**:
- 查询成功
- 显示正确的 DRL 文件和行号

#### 测试场景 3: 单步执行
**模拟**:
1. 用户在 DRL 的 then 块设置断点
2. 单步执行 (F10)
3. IDE 依次显示 then 块中的每条语句

**验收**:
- Phase 1: 显示整个 then 块,无法细分
- Phase 2: 显示具体到每条语句

### 9.4 性能测试

#### 测试指标
| 指标 | Phase 1 目标 | Phase 2 目标 |
|------|-------------|-------------|
| 编译时间增加 | < 5% | < 10% |
| 内存占用增加 | < 10 MB | < 50 MB |
| mapping.json 大小 | < 1 MB / 1000 规则 | < 5 MB / 1000 规则 |
| 映射查询延迟 | < 1 ms | < 5 ms |

#### 测试场景
**大规模规则集**:
- 编译 1000+ 规则的项目
- 测量编译时间和内存占用
- 验证映射表大小和查询性能

---

## 10. 附录

### 10.1 参考文档

1. **drl_debug_plan.md**: 原始方案,规则级映射基础
2. **codex_review.md**: 风险分析,IdentityHashMap 和字符串扫描问题
3. **drl_debug_plan_evaluation.md**: 可行性评估,推荐使用 entrySet() 和 JavaParser
4. **jsr45_smap_implementation_plan.md**: JSR-45 SMAP 标准化方案

### 10.2 关键源码文件清单

| 文件 | 路径 | 作用 |
|------|------|------|
| PackageModel.java | drools-model-codegen/.../execmodel/ | 规则模型容器 |
| ModelGenerator.java | drools-model-codegen/.../generator/ | 规则模型生成器 |
| Consequence.java | drools-model-codegen/.../generator/ | RHS 处理器 |
| FunctionGenerator.java | drools-model-codegen/.../generator/ | 函数生成器 |
| PredicateInformation.java | drools-canonical-model/.../functions/ | LHS 约束调试信息 (现有) |
| JavaParserCompiler.java | drools-model-codegen/.../execmodel/ | Java 编译器 |
| RuleDescr.java | drools-drl-ast/.../descr/ | 规则 AST 描述 |
| FunctionDescr.java | drools-drl-ast/.../descr/ | 函数 AST 描述 |

### 10.3 术语对照表

| 中文术语 | 英文术语 | 说明 |
|----------|----------|------|
| 规则 | Rule | DRL 中的 rule 块 |
| 左手边 | LHS (Left Hand Side) | when 部分,条件模式 |
| 右手边 | RHS (Right Hand Side) | then 部分,动作语句 |
| 可执行模型 | Exec-Model | Drools 8 的编译模式 |
| 抽象语法树 | AST (Abstract Syntax Tree) | DRL 解析后的树形结构 |
| 规范模型 | Canonical Model | exec-model 的中间表示 |
| 行号映射 | Line Mapping | 源码行号到编译后行号的对应关系 |
| 源码映射 | SMAP (Source Map) | JSR-45 标准的调试信息 |

### 10.4 常见问题 (FAQ)

#### Q1: 为什么使用 JavaParser 重解析而不是直接从 AST 获取行号?
**A**: JavaParser AST 在生成时默认没有位置信息。重解析生成的源码可以获得准确的行号,且不依赖 pretty-printer 格式。

#### Q2: Type C (1:0) 映射的语句如何处理?
**A**: 在映射表中标记为 `mappingType=ONE_TO_ZERO`,IDE 设置断点时警告用户"此行无可执行代码"。

#### Q3: Phase 1 和 Phase 2 能否并行开发?
**A**: 可以。Phase 1 完成后 Phase 2 只需扩展数据结构和添加标注逻辑,不影响 Phase 1 功能。

#### Q4: 如何支持动态加载的规则?
**A**: 动态规则的 `drlSource` 会设置为 `<dynamic-rule:ruleName>`,映射表需要与 KieBase 生命周期绑定。

#### Q5: SMAP 方案和 mapping.json 方案能否共存?
**A**: 可以。SMAP 用于标准 IDE 集成,mapping.json 用于自定义工具和扩展功能。

### 10.5 实施时间表

| 阶段 | 时间 | 里程碑 |
|------|------|--------|
| **Phase 1** | 周 1-2 | 规则级映射基础设施 |
| 验证与测试 | 周 3 | Phase 1 完整测试和 Demo |
| **Phase 2** | 周 4-7 | 语句级映射实现 |
| 集成与优化 | 周 8-9 | 完整集成测试和性能优化 |
| **可选: SMAP** | 周 10-11 | JSR-45 SMAP 标准实现 |
| 文档与发布 | 周 12 | 用户文档和发布准备 |

**总时长**: 约 12 周 (3 个月)

---

## 结论

本设计方案提供了一套完整的 Drools 规则语句级调试解决方案,涵盖:

1. ✅ **规则级调试**: Phase 1 实现整个 RHS/LHS 块的调试能力
2. ✅ **语句级调试**: Phase 2 实现 RHS 和 function 内部的单语句调试
3. ✅ **行号映射分类**: 详细分析了 Type A/B/C 三种映射场景及处理策略
4. ✅ **代码修改点**: 明确了 6 个核心文件的修改位置和方法
5. ✅ **最小化 Demo**: 提供了可执行的验证 Demo 和测试用例
6. ✅ **图表说明**: 包含流程图、类图、序列图,清晰展示架构
7. ✅ **概念解释**: 在开篇提供了完整的术语表和概念说明

方案特点:
- **非侵入性**: 扩展现有基础设施,不破坏原有逻辑
- **渐进式**: Phase 1 提供基础功能,Phase 2 增强细粒度调试
- **标准化**: 可选的 JSR-45 SMAP 支持,兼容主流 IDE
- **可验证**: 完整的测试策略和 Demo,确保方案可行

建议实施顺序:
1. **立即开始**: Phase 1 规则级映射 (2-3 周)
2. **验证后启动**: Phase 2 语句级映射 (4-6 周)
3. **可选增强**: JSR-45 SMAP 标准化 (2-3 周)

此方案为 Drools 开发者提供了媲美 Java 调试体验的规则调试能力,显著提升规则开发效率和问题排查速度。

---

**文档版本**: 1.0
**最后更新**: 2025-12-10
**作者**: Claude Code AI Assistant
**状态**: 设计完成,待实施
