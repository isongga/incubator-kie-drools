# aidocs 目录结构学习总结

**文档日期**: 2025-12-11
**目的**: 总结 aidocs 目录的组织结构和关键知识点

---

## 目录结构

```
aidocs/
├── design/          - 设计文档
│   └── drools_statement_debug_design.md
└── research/        - 研究文档
    ├── comparison/  - 对比研究
    ├── draft/       - 草稿
    ├── jsr45/       - JSR-45规范研究
    ├── senario/     - 场景分析
    └── sourcecode/  - 源码分析
```

---

## 关键知识点总结

### 1. 项目目标

**实现 Drools 规则的语句级调试**，让开发者能够在 DRL 源码中：
- 设置断点并单步执行
- 查看变量值
- 在原始 DRL 文件中调试，而不是生成的 Java 代码

### 2. 技术路线：JSR-45 SMAP

**JSR-45** (Debugging Support for Other Languages) 是 Java 平台的官方规范，用于支持其他语言的源码级调试。

**核心概念**：
- **SMAP** (Source Map): 文本格式的映射数据，描述"原始源码行号"到"生成代码行号"的对应关系
- **SourceDebugExtension**: Class 文件的可选属性，存储 SMAP 数据
- **调试器支持**: IntelliJ IDEA, Eclipse 完全支持 JSR-45

### 3. 映射分类（核心）

DRL 到 Java 的行号映射分为 **5 类**：

| 类型 | 名称 | 说明 | 优先级 |
|------|------|------|--------|
| **M1** | Direct Mapping (1:1) | 简单语句直接映射 | 🔴 P0 |
| **M2** | Expansion Mapping (1:N) | modify、insert 等展开映射 | 🔴 P0 |
| **M3** | Framework Injection (0:N) | 框架代码，必须标记 synthetic | 🔴 P0 |
| **M4** | Synthetic Generation (0:N) | 编译器生成的辅助代码 | 🟡 P1 |
| **M5** | Non-Code Lines (1:0) | 注释/空行，自动跳过 | 🟢 P2 |

**最关键的是 M3**：框架代码（如 `drools.getFactHandle()`, `drools.update()`）必须标记为 synthetic，否则调试时会在这些行停住，用户会困惑。

### 4. 实现架构

```
DRL 源码
    ↓
[解析] PackageDescr + 行号信息
    ↓
[模型生成] Canonical Model
    ↓
[代码生成] Java 源码 + SMAP 生成
    ↓
[编译] Java → 字节码
    ↓
[嵌入 SMAP] 使用 ASM 修改字节码
    ↓
.class 文件（包含 SMAP）
```

**关键集成点**：
1. **代码生成时**：生成 Java 代码的同时，注册 SMAP 映射
2. **编译时**：使用 ASM 将 SMAP 嵌入到字节码的 `SourceDebugExtension` 属性

### 5. modify 语句的特殊处理

**场景**：modify 语句在 DRL 中可能跨多行

```drl
modify($c) {          // Line 5
    setAge(18),       // Line 6
    setStatus("MINOR"), // Line 7
    setDiscount(0.1)  // Line 8
}                     // Line 9
```

**映射策略**：每个 setter 独立映射到自己的行

```smap
6:13  # setAge 映射到 DRL:6
7:14  # setStatus 映射到 DRL:7
8:15  # setDiscount 映射到 DRL:8
```

**生成的 Java 代码**：
```java
// Framework code (synthetic - 不映射)
InternalFactHandle __fh = drools.getFactHandle($c);
BitMask __mask = AllSetButLastBitMask.get();

// User code (映射)
$c.setAge(18);            // DRL:6
$c.setStatus("MINOR");    // DRL:7
$c.setDiscount(0.1);      // DRL:8

// Framework code (synthetic - 不映射)
drools.update(__fh, __mask, Customer.class);
```

### 6. SMAP 格式

**基本结构**：
```smap
SMAP
order.drl           # 源文件名
DRL                 # 语言标识
*S DRL              # Stratum 节
*F                  # File 节
+ 0 order.drl
order.drl
*L                  # Line 节（核心）
5:15                # DRL:5 → Java:15
7:18                # DRL:7 → Java:18
8:19                # DRL:8 → Java:19
*E                  # 结束标记
```

**行映射格式**：
- **1:1**: `10:50` - DRL 第 10 行 → Java 第 50 行
- **1:N**: `20,3:100` - DRL 第 20 行 → Java 第 100-102 行
- **多文件**: `1#5:50` - 文件 1 的第 5 行 → Java 第 50 行

### 7. 实现优先级

**Phase 1: 基础设施** (2-3 周) 🔴 P0
- 扩展 `PredicateInformation` 和 `PackageModel`
- 在 `ModelGenerator` 中传递行号
- 创建 `DroolsSmapGenerator`

**Phase 2: 规则级 SMAP** (2-3 周) 🔴 P0
- `PackageModelWriter` 集成
- `JavaParserCompiler` 嵌入 SMAP
- 基础验证测试

**Phase 3: 语句级 SMAP** (3-4 周) 🟡 P1
- `RHSStatementParser` 实现
- `modify`, `insert` 特殊处理
- Framework 代码标记 synthetic

**Phase 4: Lambda 外化 SMAP** (3-4 周) 🟡 P1
- `CreatedClass` 扩展
- `ExecModelLambdaPostProcessor` 集成
- 独立 SMAP 生成

**总计**: 14-18 周

### 8. 关键技术点

#### 使用 ASM 嵌入 SMAP

```java
public static byte[] embedSMAP(byte[] bytecode, String smap, String sourceFileName) {
    ClassReader cr = new ClassReader(bytecode);
    ClassWriter cw = new ClassWriter(cr, 0);

    ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
        @Override
        public void visitSource(String source, String debug) {
            super.visitSource(sourceFileName, smap);  // ✅ 关键
        }
    };

    cr.accept(cv, 0);
    return cw.toByteArray();
}
```

#### 从 AST 提取行号

```java
// JavaParser 提供 Range API
Optional<Range> range = stmt.getRange();
if (range.isPresent()) {
    int line = range.get().begin.line;  // 获取行号
}
```

#### 标记框架代码为 Synthetic

```java
// ❌ 错误：框架代码也映射了
smapGen.addMapping(drlLine, javaLine, 1);
out.println("drools.getFactHandle($obj);");

// ✅ 正确：框架代码标记为 synthetic
smapGen.markSynthetic();
out.println("drools.getFactHandle($obj);");
```

---

## 文档组织策略

### Design 文档（`aidocs/design/`）

**目的**: 完整的设计方案和架构规划

**特点**:
- 全面性：覆盖需求、架构、实现、验证
- 正式性：经过评审的正式设计文档
- 稳定性：设计确定后较少修改

**示例**: `drools_statement_debug_design.md` - 完整的语句级调试设计

### Research 文档（`aidocs/research/`）

**目的**: 研究过程、分析报告、技术探索

#### JSR-45 研究（`jsr45/`）

**核心文档**:
1. `jsr45_smap_specification_guide.md` - JSR-45 规范完全指南
   - 规范详解
   - 语法说明
   - 实现指南
   - 常见问题

2. `jsp_groovy_drl_jsr45_comparison.md` - JSP/Groovy 的 SMAP 实现对比
   - JSP 如何处理 SMAP
   - Groovy 闭包外化
   - 对 Drools 的启示

3. `jsr45_smap_implementation_plan.md` - Drools SMAP 实施路线图

#### 场景分析（`senario/`）

**核心文档**:
1. `drl_line_mapping_complete_classification.md` - 映射类型完整分类
   - M1-M5 分类体系
   - 实施方案
   - 测试验证

2. `drl_line_mapping_implementation_details.md` - 实现细节深入解析
   - modify 语句完整流程
   - Lambda 外化机制
   - 框架代码识别算法
   - SMAP 格式深入
   - 调试器映射机制
   - 性能优化策略
   - 边缘情况处理

3. `modify_multiline_mapping_examples.md` - modify 多行映射详细示例
   - 5 个场景的详细示例
   - 实现代码
   - 调试体验说明

#### 对比研究（`comparison/`）

**目的**: 与其他系统/引擎的对比分析

**示例**: `rule_engines_debugging_comparison.md`

#### 源码分析（`sourcecode/`）

**目的**: 源码流程分析、编译管道文档

**示例**: `RULE_COMPILATION_FLOW.md` - DRL 编译流程详解

#### 草稿（`draft/`）

**目的**: 工作进行中的文档、初步计划、评估报告

**特点**:
- 动态性：随时更新
- 探索性：记录思考过程
- 临时性：可能被重写或归档

---

## 文档写作规范

### 命名规范

- **小写+下划线**: `feature_name_description.md`
- **描述性**: 文件名应清晰反映内容
- **分类前缀**:
  - `jsr45_` - JSR-45 相关
  - `drl_` - DRL 语言相关
  - `drools_` - Drools 系统相关

### 文档结构

1. **头部信息**:
   ```markdown
   # 文档标题

   **文档日期**: 2025-12-11
   **版本**: 1.0（可选）
   **状态**: 设计阶段/研究中/已完成
   **目的**: 简短说明文档目的
   ```

2. **目录**: 超过 100 行的文档应包含目录

3. **执行摘要**: 重要设计文档应有执行摘要

4. **主体内容**:
   - 清晰的章节层次
   - 代码示例带语法高亮
   - Markdown 格式的图表
   - 引用相关文档

5. **附录/参考**: 外部链接和相关文档

### Markdown 最佳实践

- **代码块**: 始终指定语言
  ```java
  // Java code
  ```
  ```drl
  // DRL code
  ```

- **表格**: 对比信息使用表格

- **引用**: 使用 `>` 标记重要提示

- **符号**: 使用表情符号增强可读性
  - ✅ 正确做法
  - ❌ 错误做法
  - ⚠️ 警告
  - 🔴 高优先级
  - 🟡 中优先级
  - 🟢 低优先级

---

## 关键术语表

| 术语 | 说明 |
|------|------|
| **DRL** | Drools Rule Language，Drools 规则语言 |
| **Exec-Model** | 可执行模型，Drools 8 的编译方式 |
| **AST** | Abstract Syntax Tree，抽象语法树 |
| **JSR-45** | Java 平台规范，支持其他语言调试 |
| **SMAP** | Source Map，源码映射 |
| **SourceDebugExtension** | Class 文件属性，存储 SMAP |
| **RHS** | Right Hand Side，规则的 then 部分 |
| **LHS** | Left Hand Side，规则的 when 部分 |
| **Synthetic** | 合成代码，不应该映射到源码 |
| **Lambda 外化** | 将 Lambda 表达式转为独立类 |

---

## 下一步行动

1. ✅ **已完成**:
   - aidocs 目录结构整理
   - 核心文档创建
   - CLAUDE.md 更新

2. **待实施**:
   - Phase 1: 基础设施扩展
   - Phase 2: 规则级 SMAP
   - Phase 3: 语句级 SMAP
   - Phase 4: Lambda 外化 SMAP

3. **持续维护**:
   - 根据实施进展更新文档
   - 记录遇到的问题和解决方案
   - 补充测试验证结果

---

**文档结束**
