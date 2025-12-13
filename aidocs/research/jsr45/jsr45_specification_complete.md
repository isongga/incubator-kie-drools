# JSR-045: Debugging Support for Other Languages - 完整规范

**文档日期**: 2025-12-12
**来源**: [JSR-045 Official Specification](http://jcp.org/aboutJava/communityprocess/review/jsr045/index.html)
**整理来源**: https://www.iteye.com/blog/dollyn-1401547#SourceDebugExtension
**目的**: 为编译到 JVM 的非 Java 语言提供调试支持

---

## 目录

- [1. 简介](#1-简介)
- [2. 术语表](#2-术语表)
- [3. 实现方法](#3-实现方法)
- [4. 规范范围](#4-规范范围)
- [5. Source Map 格式 (SMAP)](#5-source-map-格式-smap)
- [6. SMAP 语法](#6-smap-语法)
- [7. SMAP 解析算法](#7-smap-解析算法)
- [7.5 JVM 与调试器职责划分](#75-jvm-与调试器职责划分关键理解)
- [8. JPDA 支持](#8-jpda-支持)
- [9. SourceDebugExtension 属性](#9-sourcedebugextension-属性)
- [10. 实现要求总结](#10-实现要求总结)
- [11. Drools 实现要点](#11-drools-实现要点)
- [12. 总结](#12-总结)

---

## 1. 简介

### 1.1 目标

**JSR-045 的核心目标**：使在 JVM 上运行但用非 Java 语言编写的程序能够被调试，并能引用原始源代码（文件名和行号）。

### 1.2 设计约束

为了最小化对现有 Java 生态的影响，JSR-045 遵循以下约束：

| 约束项 | 说明 |
|--------|------|
| **Java 语言** | ❌ 不改变 Java 编程语言 |
| **Java 编译器** | ⚠️ 可选改变（允许编译器直接支持 SMAP 嵌入） |
| **JPDA 客户端** | ⚠️ 基本功能无需改变，但需支持 SMAP 解析 |
| **Java 虚拟机** | ✅ 最小改变（仅添加 SourceDebugExtension 属性支持） |
| **类库** | ❌ 不改变 Java 平台类库 |

**关于 JPDA 客户端的说明**:
- **核心协议不变**: JPDA/JDWP 协议本身不需要修改
- **调试器需增强**: 调试器需要实现 SMAP 解析能力
  - 读取 `SourceDebugExtension` 属性（通过 JDWP 接口）
  - 解析 SMAP 格式数据
  - 执行 DRL 行号 ↔ Java 行号的双向映射
  - 提供原始源码文件（DRL）的调试视图
- **向后兼容**: 不支持 SMAP 的调试器仍可正常调试 Java 代码（使用 LineNumberTable）

### 1.3 适用场景

JSR-045 适用于所有编译到 JVM 字节码的语言：

- **JSP** (JavaServer Pages) → Servlet Java 代码
- **Groovy** → JVM 字节码
- **Scala** → JVM 字节码
- **Kotlin** → JVM 字节码
- **DRL** (Drools Rule Language) → Java 代码
- **其他 JVM 语言**

---

## 2. 术语表

### 2.1 核心概念

| 术语 | 英文 | 定义 |
|------|------|------|
| **最终源码** | final-source | 将被编译成 class 文件的最终形式的源代码，通常是 Java 源码 |
| **转换源码** | translated-source | 将被语言处理器转换为另一种语言或形式的源代码 |
| **语言处理器** | language-processor | 将 translated-source 转换为 final-source 或不同的 translated-source 的工具 |
| **类文件** | class file | 符合 Java 虚拟机类文件格式的字节集合 |
| **编译器** | compiler | 将 final-source 转换为 class 文件的工具（如 javac） |
| **后处理器** | post-processor | 接收 class 文件和 Source Map 文件，生成带有 SourceDebugExtension 属性的 class 文件 |
| **源码映射** | Source Map (SMAP) | 指定输入源码和输出源码之间映射关系的数据结构 |
| **SMAP 文件** | SMAP-file | 存储在文件中的 Source Map，由语言处理器创建 |
| **层级** | stratum | 从特定编程语言级别查看类的一个视图 |

### 2.2 调试相关术语

| 术语 | 英文 | 定义 |
|------|------|------|
| **JPDA** | Java Platform Debugger Architecture | Java 平台调试器架构 |
| **JDI** | Java Debug Interface | JPDA 的高级接口 |
| **SourceDebugExtension** | SourceDebugExtension attribute | JVM 类文件属性，以 SMAP 格式存储源映射信息 |

### 2.3 关键术语解释

#### final-source（最终源码）

```
示例：Java 源文件
public class HelloServlet extends HttpServlet {
    public void doGet(HttpServletRequest req, HttpServletResponse resp) {
        out.println("<html>Hello</html>");
    }
}
```

#### translated-source（转换源码）

```
示例：JSP 文件
<html>
    <body>
        <% String name = "World"; %>
        <h1>Hello <%= name %></h1>
    </body>
</html>
```

#### stratum（层级）

不同语言视图的概念：

- **JSP stratum**: 显示原始 JSP 代码
- **Java stratum**: 显示生成的 Servlet Java 代码
- **DRL stratum**: 显示 Drools 规则代码

调试器可以在不同 stratum 之间切换，查看不同层级的源码。

---

## 3. 实现方法

### 3.1 单次转换工作流

```
┌─────────────────────────────────────────────────────────────┐
│  1. Language Processor                                      │
│     Input:  translated-source (e.g., JSP, DRL)             │
│     Output: final-source (e.g., Java) + SMAP-file          │
└─────────────────────────────────────────────────────────────┘
                            ↓
┌─────────────────────────────────────────────────────────────┐
│  2. Compiler (e.g., javac)                                  │
│     Input:  final-source (Java)                            │
│     Output: class file                                      │
└─────────────────────────────────────────────────────────────┘
                            ↓
┌─────────────────────────────────────────────────────────────┐
│  3. Post-Processor                                          │
│     Input:  class file + SMAP-file                         │
│     Output: class file (with SourceDebugExtension)         │
└─────────────────────────────────────────────────────────────┘
                            ↓
┌─────────────────────────────────────────────────────────────┐
│  4. JVM + JPDA/JDI + Debugger                               │
│                                                              │
│  JVM 职责:                                                   │
│     - Store SourceDebugExtension in class file             │
│     - Provide SourceDebugExtension to debugger via JDWP    │
│     - Use LineNumberTable ONLY (Java line → bytecode)      │
│                                                              │
│  Debugger 职责:                                              │
│     - Parse SourceDebugExtension (SMAP)                    │
│     - Map DRL line ↔ Java line                             │
│     - Display original source view to user                 │
└─────────────────────────────────────────────────────────────┘
```

**步骤说明**:

1. **语言处理器**将转换源码（JSP/DRL）转换为最终源码（Java），同时生成 SMAP 文件描述映射关系
2. **编译器**将 Java 源码编译为 class 文件
3. **后处理器**读取 class 文件和 SMAP 文件，将 SMAP 嵌入为 `SourceDebugExtension` 属性
4. **JVM 与调试器协作**：
   - **JVM**: 存储 SourceDebugExtension，通过 JDWP 提供给调试器，使用 LineNumberTable 确定断点位置
   - **调试器**: 解析 SMAP，执行 DRL ↔ Java 行号映射，实现源码级调试

**可选优化**: 编译器可以直接接受 SMAP 文件，在编译时同时完成 SourceDebugExtension 的安装，跳过后处理步骤。

### 3.2 多次转换工作流

对于经过多级转换的语言（如预处理 → 中间语言 → Java），支持嵌套 SMAP：

```
TS₀ₐ, TS₀ᵦ (translated-source level 0, e.g., advanced DRL with macros)
    ↓ language-processor₀
TS₁ₐ + SMAP₁ₐ, TS₁ᵦ + SMAP₁ᵦ (translated-source level 1, e.g., standard DRL)
    ↓ language-processor₁
FS + SMAP₂ (final-source, e.g., Java)
    ↓ compiler
class file + SMAP₂
    ↓ post-processor
class file (with resolved SourceDebugExtension)
    ↓ JVM + JPDA
    ↓ debugger
```

**关键机制**:

- 语言处理器检查输入源码旁边是否存在 SMAP 文件（如 `name.extension.smap`）
- 如果存在，将输入 SMAP 嵌入到生成的 SMAP 中
- 后处理器必须**解析（resolve）** 嵌入的 SMAP，生成最终的扁平化映射

**注意**: 最终源码不一定是 Java 源码，编译器可以直接从其他语言生成 class 文件（如 Groovy、Scala）。

### 3.3 数据流示例（Drools 场景）

```
order.drl (DRL 规则)
    ↓ Drools Compiler (language-processor)
RulesXXX.java (Java 代码) + order.drl.smap
    ↓ javac (compiler)
RulesXXX.class
    ↓ SmapEmbedder (post-processor)
RulesXXX.class (with SourceDebugExtension)
    ↓ JVM
    ↓ IntelliJ IDEA Debugger (JPDA client)
[调试器显示 order.drl 源码和行号]
```

---

## 4. 规范范围

### 4.1 变量映射（超出当前范围）

**当前 JSR-045 范围**: 仅关注**源文件**和**行号**的映射

**未涵盖**: 跨语言的变量映射和数据视图映射（延迟到后续 JSR 处理）

**示例**:
- DRL 中的 `$order` 如何映射到 Java 中的 `Order $order` 参数？
- Groovy 的闭包变量如何映射到生成的内部类字段？

这些问题不在 JSR-045 范围内，调试器需要额外机制处理。

### 4.2 多级源码视图（Strata）

**问题**: 用户可能想查看不同抽象级别的源码

**解决方案**: **Stratum（层级）** 机制

每个 class 文件可以包含多个 stratum，代表不同语言视图：

| Stratum 名称 | 代表的源码层级 | 使用场景 |
|-------------|--------------|---------|
| `JSP` | 原始 JSP 文件 | Web 开发者调试页面逻辑 |
| `Java` | 生成的 Servlet Java 代码 | 框架开发者调试生成代码 |
| `DRL` | Drools 规则 | 业务分析师调试规则 |
| `Java` | 生成的 Java 代码 | Drools 引擎开发者调试 |

**调试器 API**: JDI 提供 API 允许选择要调试的 stratum。

### 4.3 源文件查找

#### 当前机制（final-source）

调试器查找源文件的方式：

```
Source File Path = Source Path + Package (as directory) + Source File Name
```

示例:
```
Source Path: /project/src/main/java
Package: com.example.rules
Source File: RulesXXX.java (from SourceFile attribute)
→ Full Path: /project/src/main/java/com/example/rules/RulesXXX.java
```

#### 对 translated-source 的扩展

**挑战**: DRL 文件可能不遵循 Java 包目录结构

**解决方案**:

1. **Source Path 包含** translated-source 目录
   ```
   Source Path: /project/src/main/java:/project/src/main/resources
   ```

2. **按包名组织** translated-source
   ```
   /project/src/main/resources/com/example/rules/order.drl
   ```

3. **新 JDI API**: 返回 translated-source 的源路径，支持灵活的目录结构

### 4.4 多源文件映射

**问题**: 使用 include/import 机制时，一个 class 文件可能包含多个源文件的代码

**传统限制**: `SourceFile` 属性只能关联**一个**源文件

**JSR-045 解决**: SMAP 允许每个 stratum 关联**几乎无限**个源文件

**示例**（Drools）:
```java
// RulesXXX.class 包含多个 DRL 文件的代码
// - order.drl (定义订单规则)
// - utils.drl (定义工具函数)

SMAP
RulesXXX.java
DRL
*S DRL
*F
+ 0 order.drl
order.drl
+ 1 utils.drl
utils.drl
*L
10:50    ← order.drl 第 10 行 → Java 第 50 行
25#1:60  ← utils.drl (FileID=1) 第 25 行 → Java 第 60 行
*E
```

---

### 4.4.1 FileID 编号规则

⚠️ **重要**: JSR-45 规范对 Input 和 Output 文件使用不同的 FileID 起始值

| 文件类型 | FileID 起始值 | 说明 | 示例 |
|---------|-------------|------|------|
| **Input Files** | 0 | 输入文件（translated-source）从 0 开始 | `+ 0 order.drl` |
| **Output Files** | 1 | 输出文件（final-source）从 1 开始 | `+ 1 RulesXXX.java` |

**完整示例**:

```smap
*F
+ 0 order.drl          ← Input FileID = 0 (第一个输入文件，默认文件)
order.drl
+ 1 utils.drl          ← Input FileID = 1 (第二个输入文件)
utils.drl
+ 2 promotion.drl      ← Input FileID = 2 (第三个输入文件)
promotion.drl
+ 1 RulesXXX.java      ← Output FileID = 1 (第一个输出文件)
```

**在 *L 节中的使用**:

```smap
*L
10:50                  ← 默认文件 (FileID=0, order.drl)，无需写 #0
15,3:55                ← 默认文件 (FileID=0, order.drl)
25#1:80                ← 显式指定 FileID=1 (utils.drl)
30#1,2:85              ← 显式指定 FileID=1 (utils.drl)
12#2:100               ← 显式指定 FileID=2 (promotion.drl)
```

**关键规则**:

1. **Input FileID**:
   - 从 **0** 开始编号
   - FileID=0 是**默认文件**（SMAP header 第2行的文件）
   - 在 *L 节中不写 FileID 时，默认为 FileID=0

2. **Output FileID**:
   - 从 **1** 开始编号
   - 通常只有一个输出文件（生成的 Java 类）
   - 可以有多个输出文件（如分离的类文件）

3. **为什么不同？**:
   - Input FileID=0 表示"默认文件"，简化 *L 节的语法
   - Output FileID=1 避免与 FileID=0 混淆
   - 这个约定来自 JSR-45 规范，不是 Drools 自定义

**Drools 应用**:

在 Drools 中，同一个 package 的多个 DRL 文件会合并到一个生成类：

```smap
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 0 order.drl          ← 默认 DRL 文件
src/main/resources/com/example/rules/order.drl
+ 1 utils.drl          ← 第二个 DRL 文件
src/main/resources/com/example/rules/utils.drl
+ 1 RulesXXXRuleMethods0.java  ← 唯一的输出 Java 文件
*L
10:50                  ← order.drl (默认)
25#1:80                ← utils.drl (显式 FileID=1)
*E
```

---

## 5. Source Map 格式 (SMAP)

### 5.1 设计原则

| 设计原则 | 说明 |
|---------|------|
| **编码** | Unicode 文本，UTF-8 具体表示 |
| **行终止符** | LF, CR, 或 CR+LF 均可 |
| **大小优化** | 紧凑格式，因为 SMAP 嵌入在 class 文件中 |
| **结构** | Header + 一个或多个 Section |

### 5.2 总体结构

```
SMAP
<GeneratedFileName>
<DefaultStratumName>
<StratumSection>*
*E
```

**必需节（Section）**:
- `SMAP` Header
- `*S` Stratum 节
- `*F` File 节
- `*L` Line 节
- `*E` End 标记

**可选节**:
- `*V` Vendor 节（厂商扩展）
- 多个 `*S` 节（多 stratum）

### 5.3 Header 节

```
SMAP
<GeneratedFileName>
<DefaultStratumName>
```

**字段说明**:

| 行 | 字段 | 说明 | 示例 |
|----|------|------|------|
| 1 | 固定标识 | 必须是 `SMAP` | `SMAP` |
| 2 | 生成的文件名 | 不含路径信息的文件名 | `HelloServlet.java` |
| 3 | 默认 stratum 名称 | 调试器未指定时使用的 stratum | `JSP` 或 `DRL` |

**默认 stratum 规则**:

- **未解析 SMAP**: 可以为空
- **已解析 SMAP**: 必须指定（stratum 名称或 `Java`）

**示例**:

```smap
SMAP
index_jsp.java
JSP
```

### ⚠️ 重要说明: Generated File Name 的语义

**容易误解**: `generated file` ≠ "生成的 Java 源文件"

**正确理解**:

| 概念 | 说明 | 示例 |
|------|------|------|
| **逻辑文件名** | `generated file` 是给调试器用的"源文件视图"名称 | `RulesXXX.java` |
| **不是物理文件** | 不一定对应磁盘上的实际文件 | 可能是内存中生成的 |
| **框架级抽象** | 语言无关的抽象概念，不暗示编译步骤 | - |

**实际应用**:

- **DRL → Java**: 填写生成的 Java 文件名 (e.g., `RulesXXX.java`)
- **JSP → Servlet**: 填写 Servlet 文件名 (e.g., `index_jsp.java`)
- **Groovy**: 可以填写 Groovy 脚本文件名或生成的类名

**规范原文**:
> The name of the generated file. This name is without path information
> (and thus if the generated file is final-source, the name should match
> the SourceFile class file attribute).

**关键点**:

1. **给调试器用**: 这个名字是为调试器的源文件定位服务，不是给 JVM 用的
2. **JVM 只关心**: `SourceFile` 属性（class 文件级别）
3. **SMAP 的 generated file name**: 为 stratum 层级的源文件视图服务
4. **不含路径**: 只是文件名，不包含目录路径

**示例对比**:

```smap
SMAP
RulesXXX.java          ← 逻辑文件名，给调试器用
DRL                    ← Stratum 名称

*S DRL
*F
+ 0 order.drl          ← 实际的输入源文件
order.drl
```

在这个例子中：
- Header 的 `RulesXXX.java` 是调试器显示的"视图名"
- *F 节的 `order.drl` 才是真正的输入源文件
- 调试器会使用这两个信息来正确定位源文件

### 5.4 Stratum 节 (*S)

**作用**: 将 translated-source 映射到 output source

**格式**: `*S <stratum-name>`

**规则**:

- 每个 translated-source 语言有唯一的 stratum 节
- Final-source 的 stratum 名为 `Java`（自动创建）
- 一个 SMAP 可包含多个 strata

**示例**:

```smap
SMAP
HelloServlet.java
JSP
*S JSP
*F
...
*L
...
*S Java
*F
...
*L
...
*E
```

### 5.5 File 节 (*F)

**作用**: 声明 stratum 中引用的所有源文件

**格式**:

```
*F
<FileInfo>*
```

**FileInfo 格式**:

```
+ <FileID> <FileName>
<AbsoluteFileName>?
```

**字段说明**:

| 字段 | 类型 | 说明 |
|------|------|------|
| `+` | 固定前缀 | 标识这是文件声明行 |
| `<FileID>` | 整数 | 文件的唯一 ID（从 0 开始） |
| `<FileName>` | 字符串 | 文件名（可含路径） |
| `<AbsoluteFileName>` | 字符串（可选） | 绝对路径（如果与 FileName 不同） |

**示例 1: 单文件**

```smap
*F
+ 0 index.jsp
index.jsp
```

**示例 2: 多文件（Drools）**

```smap
*F
+ 0 order.drl
order.drl
+ 1 utils.drl
src/main/resources/utils.drl
```

**FileID 作用**: 在 *L 节中引用文件，格式 `LineInfo#FileID`

### 5.6 Line 节 (*L)

**作用**: 定义源文件行号到输出文件行号的映射（SMAP 的核心）

**格式**:

```
*L
<LineInfo>*
```

**LineInfo 格式（完整）**:

```
[<FileID>#]<InputStartLine>[,<RepeatCount>]:<OutputStartLine>[,<OutputLineIncrement>]
```

**字段说明**:

| 字段 | 必需 | 说明 | 默认值 |
|------|------|------|--------|
| `FileID#` | 否 | 引用 *F 节中的文件 | 0（默认文件） |
| `InputStartLine` | 是 | 输入源文件起始行号 | - |
| `RepeatCount` | 否 | 连续映射的行数 | 1 |
| `OutputStartLine` | 是 | 输出文件起始行号 | - |
| `OutputLineIncrement` | 否 | 输出行号增量 | 1 |

**LineInfo 格式变体**:

#### 格式 1: 简单 1:1 映射

```
<InputLine>:<OutputLine>
```

示例: `10:50` → 输入第 10 行 → 输出第 50 行

#### 格式 2: 批量 1:1 映射 (Batch One-to-One Mapping)

```
<InputLine>,<RepeatCount>:<OutputLine>
```

示例: `10,5:50`

**语义**:
- Input 行 10 → Output 行 50
- Input 行 11 → Output 行 51
- Input 行 12 → Output 行 52
- Input 行 13 → Output 行 53
- Input 行 14 → Output 行 54

**关键理解**:
- RepeatCount 同时作用于 Input 和 Output
- 这**不是** 1:N 映射，而是批量产生 5 个 1:1 映射
- Input/Output 永远是成对映射

⚠️ **常见误解**: 认为这是"一行 DRL 映射到多行 Java"
✅ **正确理解**: 这是"多行 DRL 批量映射到多行 Java"（数量相同）

#### 格式 3: 1:1 映射（非默认文件）

```
<InputLine>#<FileID>:<OutputLine>
```

示例: `25#1:60` → 文件 1 的第 25 行 → 输出第 60 行

#### 格式 4: 批量 1:1 映射（非默认文件）

```
<InputLine>#<FileID>,<RepeatCount>:<OutputLine>
```

示例: `30#1,3:70`

**语义**:
- FileID=1, Input 行 30 → Output 行 70
- FileID=1, Input 行 31 → Output 行 71
- FileID=1, Input 行 32 → Output 行 72

**说明**: 与格式 2 相同，只是显式指定了输入文件 FileID

#### 格式 5: 批量映射（非连续输出）

```
<InputLine>,<RepeatCount>:<OutputLine>,<OutputLineIncrement>
```

示例: `10,5:50,2`

**语义**:
- Input 行 10 → Output 行 50
- Input 行 11 → Output 行 52
- Input 行 12 → Output 行 54
- Input 行 13 → Output 行 56
- Input 行 14 → Output 行 58

**应用场景**:
- 生成的 Java 代码中间插入了框架代码
- 需要跳过某些行号（例如空行、注释行）
- 代码块之间有固定间隔

⚠️ **仍然是 1:1 映射**:
- 5 个 Input 行对应 5 个 Output 行
- 只是 Output 行号不连续
- RepeatCount 仍然同时作用于 Input 和 Output

**重要约束**:

- **输出行号必须递增**: 同一 stratum 内，后续 LineInfo 的 OutputStartLine 必须 > 前一个的最后输出行
- **输入行号可乱序**: 允许输入行号无序（例如，先映射 100 行，再映射 10 行）

**完整示例**:

```smap
*F
+ 0 index.jsp
index.jsp
+ 1 header.jsp
/includes/header.jsp
*L
1:10
5,3:15
20#1:30
25#1,2:35
*E
```

解读:
- `1:10` → index.jsp:1 → 输出:10
- `5,3:15` → index.jsp:5-7 → 输出:15-17
- `20#1:30` → header.jsp:20 → 输出:30
- `25#1,2:35` → header.jsp:25-26 → 输出:35-36

### 5.7 Vendor 节 (*V)

**作用**: 厂商特定扩展信息（可选）

**格式**:

```
*V
<VendorInfo>*
```

**VendorInfo 内容**: 由实现方定义，调试器可以忽略不识别的内容

**示例**（Drools 可能用途）:

```smap
*V
drools-version=8.44.2.Final
lambda-id=order.drl:15:45
rule-id=Apply_VIP_Discount
*E
```

### 5.8 End 节 (*E)

**作用**: 标记 SMAP 结束

**格式**: `*E`

**规则**: 每个 SMAP 必须以 `*E` 结束

### 5.9 完整 SMAP 示例（JSP）

```smap
SMAP
index_jsp.java
JSP
*S JSP
*F
+ 0 index.jsp
index.jsp
*L
1:20
5:25
10,5:30
*E
```

### 5.10 完整 SMAP 示例（Drools）

```smap
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 0 order.drl
order.drl
+ 1 utils.drl
src/main/resources/utils.drl
*L
5:50
10,3:55
25#1:70
30#1,2:75
*E
```

解读:
- 默认 stratum: `DRL`
- 输入文件: order.drl (FileID=0), utils.drl (FileID=1)
- 映射:
  - order.drl:5 → Java:50
  - order.drl:10-12 → Java:55-57
  - utils.drl:25 → Java:70
  - utils.drl:30-31 → Java:75-76

---

## 6. SMAP 语法

### 6.1 形式化语法（BNF）

```bnf
SMAP            ::= "SMAP" LineTerminator
                    OutputFileName LineTerminator
                    DefaultStratumId LineTerminator
                    StratumSection+
                    EndSection

StratumSection  ::= "*S" StratumId LineTerminator
                    [FileSection]
                    [LineSection]
                    [VendorSection]

FileSection     ::= "*F" LineTerminator
                    FileInfo+

FileInfo        ::= "+" FileId FileName LineTerminator
                    [AbsoluteFileName LineTerminator]

LineSection     ::= "*L" LineTerminator
                    LineInfo+

LineInfo        ::= [FileId "#"] InputStartLine ["," RepeatCount]
                    ":" OutputStartLine ["," OutputLineIncrement]
                    LineTerminator

VendorSection   ::= "*V" LineTerminator
                    VendorInfo+

VendorInfo      ::= <implementation-defined>

EndSection      ::= "*E" LineTerminator

LineTerminator  ::= CR | LF | CR LF
```

### 6.2 词法规则

| 符号 | 类型 | 说明 |
|------|------|------|
| `OutputFileName` | 字符串 | 生成的文件名（不含路径） |
| `DefaultStratumId` | 字符串 | 默认 stratum 名称 |
| `StratumId` | 字符串 | Stratum 名称 |
| `FileId` | 整数 | 文件 ID（≥ 0） |
| `FileName` | 字符串 | 文件名（可含相对路径） |
| `AbsoluteFileName` | 字符串 | 绝对文件路径 |
| `InputStartLine` | 整数 | 输入起始行号（≥ 1） |
| `RepeatCount` | 整数 | 重复行数（≥ 1） |
| `OutputStartLine` | 整数 | 输出起始行号（≥ 1） |
| `OutputLineIncrement` | 整数 | 输出行增量（≥ 1） |

### 6.3 语法约束

1. **必需节顺序**: Header → *S → (*F) → (*L) → (*V)? → *E
2. **至少一个 Stratum**: 必须有至少一个 `*S` 节
3. **FileID 唯一性**: 同一 stratum 内 FileID 必须唯一
4. **输出行递增**: 同一 stratum 的 *L 节中，输出行号必须严格递增
5. **FileID 引用有效性**: *L 节中的 FileID 必须在 *F 节中声明
6. **默认 FileID**: 未指定 FileID 时默认为 0

---

## 7. SMAP 解析算法

### 7.1 嵌入 SMAP（Embedded SMAP）

**场景**: 多级转换（如 Advanced DRL → Standard DRL → Java）

**机制**: 语言处理器检查输入源文件旁是否存在 `.smap` 文件

**示例**:

```
输入文件: advanced.drl
检查是否存在: advanced.drl.smap
如果存在: 读取并嵌入到生成的 SMAP 中
```

**嵌入格式**: 使用特殊占位符

```smap
*F
+ 0 advanced.drl
<<embedded SMAP for advanced.drl>>
```

### 7.2 SMAP 解析（Resolution）

**目的**: 将嵌入的多级 SMAP 展开为扁平化的单级 SMAP

**职责**: 由 **post-processor** 完成

**算法概述**:

1. **识别嵌入**: 扫描 *F 节，查找 `<<embedded SMAP>>` 标记
2. **递归解析**: 对每个嵌入的 SMAP 递归执行解析
3. **组合 LineInfo**: 根据传递性组合行号映射
4. **生成扁平 SMAP**: 输出只包含单级映射的 SMAP

### 7.3 LineInfo 组合算法

**传递性原则**: 如果 A → B 且 B → C，则 A → C

**算法**:

```
Input:
  SMAP₁: advanced.drl → standard.drl
  SMAP₂: standard.drl → Java

Output:
  SMAP₃: advanced.drl → Java

For each LineInfo in SMAP₁:
  InputLine_A → OutputLine_B (in SMAP₁)

  Find corresponding LineInfo in SMAP₂:
    InputLine_B → OutputLine_C (in SMAP₂)

  If OutputLine_B == InputLine_B:
    Create new LineInfo: InputLine_A → OutputLine_C (in SMAP₃)
```

**示例**:

```
SMAP₁ (advanced.drl → standard.drl):
  10:20  ← advanced.drl:10 → standard.drl:20

SMAP₂ (standard.drl → Java):
  20:150 ← standard.drl:20 → Java:150

组合后 SMAP₃ (advanced.drl → Java):
  10:150 ← advanced.drl:10 → Java:150
```

### 7.4 解析示例

**未解析 SMAP**:

```smap
SMAP
standard.drl
DRL
*S DRL
*F
+ 0 advanced.drl
<<SMAP
advanced_macro.drl
DRL
*S DRL
*F
+ 0 source.drl
source.drl
*L
1:5
2:10
*E
>>
*L
5:20
10:30
*E
```

**解析后 SMAP**:

```smap
SMAP
standard.drl
DRL
*S DRL
*F
+ 0 source.drl
source.drl
*L
1:20   ← source.drl:1 → advanced.drl:5 → standard.drl:20
2:30   ← source.drl:2 → advanced.drl:10 → standard.drl:30
*E
```

---

## 7.5 JVM 与调试器职责划分（关键理解）

🔥 **这是理解 JSR-45 最关键的概念**：JVM 和调试器各自负责调试流程的不同部分。

### 7.5.1 JVM 职责

| 职责 | 说明 | 相关组件 |
|------|------|---------|
| **存储 SMAP** | 在 class 文件中保存 SourceDebugExtension 属性 | ClassFile Attribute |
| **提供 SMAP** | 通过 JDWP 协议将 SMAP 提供给调试器 | JPDA/JDWP |
| **执行字节码** | 根据 LineNumberTable 确定断点位置 (Java line → bytecode offset) | JVM Execution Engine |

**JVM 不负责**:
- ❌ **不解析 SMAP** - JVM 将 SMAP 视为不透明字符串
- ❌ **不执行 DRL 行号映射** - JVM 只理解 Java 行号
- ❌ **不关心 Stratum** - JVM 不区分 DRL/JSP/Java 层级
- ❌ **不处理 DRL 断点** - JVM 只在 Java 行号/字节码 offset 设置断点

### 7.5.2 调试器职责

| 职责 | 说明 | 相关 API |
|------|------|---------|
| **解析 SMAP** | 读取并解析 SourceDebugExtension 内容 | `ReferenceType.sourceDebugExtension()` |
| **行号映射** | DRL line ↔ Java line 双向转换 | SMAP *L 节解析 |
| **Stratum 管理** | 选择要调试的语言层级（DRL/Java） | `ReferenceType.availableStrata()` |
| **断点转换** | 将 DRL 断点转换为 Java 断点 | SMAP + LineNumberTable |
| **源文件显示** | 根据 Stratum 显示正确的源文件 | `ReferenceType.sourceName(stratum)` |
| **调用栈映射** | 将 Java 调用栈映射回 DRL 调用栈 | SMAP 逆向查找 |

### 7.5.3 完整调试流程

```
┌─────────────────────────────────────────────────────────────┐
│  用户操作: 在 DRL 文件第 15 行打断点                         │
└────────────────────┬────────────────────────────────────────┘
                     ↓
┌─────────────────────────────────────────────────────────────┐
│  调试器: 解析 SMAP (不是 JVM!)                              │
│    - 读取 SourceDebugExtension                              │
│    - 解析 *L 节: DRL:15 → Java:120                          │
└────────────────────┬────────────────────────────────────────┘
                     ↓
┌─────────────────────────────────────────────────────────────┐
│  调试器: 在 Java 行号 120 设置断点                          │
│    - 通过 JDWP 告诉 JVM: "在 Java line 120 设置断点"        │
└────────────────────┬────────────────────────────────────────┘
                     ↓
┌─────────────────────────────────────────────────────────────┐
│  JVM: 根据 LineNumberTable 在字节码 offset 设置断点         │
│    - LineNumberTable: Java line 120 → bytecode offset 42   │
│    - 在 offset 42 设置断点                                  │
└────────────────────┬────────────────────────────────────────┘
                     ↓
┌─────────────────────────────────────────────────────────────┐
│  JVM: 执行到 bytecode offset 42，触发断点                   │
│    - 通过 JDWP 通知调试器: "断点命中，Java line 120"        │
└────────────────────┬────────────────────────────────────────┘
                     ↓
┌─────────────────────────────────────────────────────────────┐
│  调试器: 再次解析 SMAP，反向映射                            │
│    - Java:120 → DRL:15                                      │
│    - 显示 DRL 源文件，高亮第 15 行                          │
└─────────────────────────────────────────────────────────────┘
                     ↓
┌─────────────────────────────────────────────────────────────┐
│  用户看到: rules.drl:15 (但内部实际停在 Java line 120)     │
└─────────────────────────────────────────────────────────────┘
```

### 7.5.4 关键要点

🔥 **核心理解**:
- **JVM 只处理**: Java 行号 ↔ bytecode offset（通过 LineNumberTable）
- **调试器处理**: DRL 行号 ↔ Java 行号（通过 SMAP）
- **SMAP 是**: 调试器的数据，不是 JVM 的数据

📌 **记忆口诀**:
```
JVM 不管 SMAP，只管 Java 行号；
调试器不管字节码，只用 Java 行号作为中间层，通过 SMAP 映射回 DRL。
```

### 7.5.5 常见误解

| 误解 | 事实 |
|------|------|
| ❌ JVM 会解析 SMAP | ✅ JVM 只存储 SMAP，调试器负责解析 |
| ❌ JVM 支持 DRL 断点 | ✅ JVM 只支持 Java 行号断点，调试器负责转换 |
| ❌ LineNumberTable 包含 DRL 信息 | ✅ LineNumberTable 只包含 Java line → bytecode offset |
| ❌ SMAP 影响 JVM 执行 | ✅ SMAP 不影响 JVM 执行，只影响调试视图 |
| ❌ 可以在 DRL 行号设置条件断点 | ✅ 实际是在对应的 Java 行号设置，调试器做映射 |

### 7.5.6 实际示例

**场景**: 用户在 `order.drl:15` 打断点

**调试器操作**:
```java
// 1. 读取 SMAP
String smap = refType.sourceDebugExtension();

// 2. 解析 SMAP，找到映射
// *L
// 15:120  ← DRL:15 → Java:120

// 3. 在 Java line 120 设置断点
Location location = refType.locationsOfLine(120).get(0);
BreakpointRequest bp = vm.eventRequestManager().createBreakpointRequest(location);
bp.enable();
```

**JVM 操作**:
```
// 4. JVM 查找 LineNumberTable
LineNumberTable: {
    ...
    120 → bytecode offset 42
    ...
}

// 5. 在 offset 42 设置断点
// 6. 执行到 offset 42 时，通过 JDWP 通知调试器：
//    "breakpoint hit at line 120"
```

**调试器反向映射**:
```java
// 7. 调试器收到 "line 120"
// 8. 再次查 SMAP: Java:120 → DRL:15
// 9. 打开 order.drl，高亮第 15 行
// 10. 用户看到停在 order.drl:15
```

---

## 8. JPDA 支持

### 8.1 JPDA 架构概述

**JPDA 三层架构**:

```
┌──────────────────────────────────┐
│  调试器 UI (IDE)                 │
│  (Eclipse, IntelliJ IDEA)        │
└────────────┬─────────────────────┘
             │ JDI (Java Debug Interface)
┌────────────▼─────────────────────┐
│  JPDA 中间层                     │
│  (JDI Implementation)            │
└────────────┬─────────────────────┘
             │ JDWP (Wire Protocol)
┌────────────▼─────────────────────┐
│  JVM (调试目标)                  │
│  + SourceDebugExtension 支持     │
└──────────────────────────────────┘
```

### 8.2 SourceDebugExtension 访问

**JDI API 扩展**:

```java
// ReferenceType 接口新增方法
public interface ReferenceType {
    /**
     * 获取类的 SourceDebugExtension 属性内容（SMAP 字符串）
     *
     * @return SMAP 字符串，如果不存在则返回 null
     * @throws AbsentInformationException 如果类没有调试信息
     */
    String sourceDebugExtension() throws AbsentInformationException;

    /**
     * 获取可用的 stratum 列表
     *
     * @return Stratum 名称列表
     */
    List<String> availableStrata() throws AbsentInformationException;

    /**
     * 获取指定 stratum 的源文件名（默认 stratum）
     *
     * @return 源文件名
     */
    String sourceName() throws AbsentInformationException;

    /**
     * 获取指定 stratum 的源文件名
     *
     * @param stratum Stratum 名称（如 "JSP", "DRL"）
     * @return 源文件名
     */
    String sourceName(String stratum) throws AbsentInformationException;

    /**
     * 获取指定 stratum 的所有源文件路径
     *
     * @param stratum Stratum 名称
     * @return 源文件路径列表
     */
    List<String> sourcePaths(String stratum) throws AbsentInformationException;
}
```

### 8.3 Stratum 选择

**调试器工作流**:

1. **获取可用 strata**:
   ```java
   ReferenceType refType = ...; // 获取类的引用
   List<String> strata = refType.availableStrata();
   // 返回: ["DRL", "Java"]
   ```

2. **选择 stratum**:
   ```java
   // 用户在 IDE 中选择要调试的语言层级
   String selectedStratum = "DRL";  // 或 "Java"
   ```

3. **获取源文件名**:
   ```java
   String sourceName = refType.sourceName(selectedStratum);
   // 对于 "DRL" stratum: 返回 "order.drl"
   // 对于 "Java" stratum: 返回 "RulesXXXRuleMethods0.java"
   ```

4. **行号转换**:
   ```java
   // JDI 内部自动根据 SMAP 转换行号
   Location location = ...; // 断点位置
   int javaLine = location.lineNumber();  // Java 行号

   // SMAP 映射: 假设 order.drl:15 → Java:105
   // 调试器显示: order.drl, line 15
   ```

### 8.4 调试器内部处理 (Debugger Internal Logic)

⚠️ **重要**: 以下是调试器的逻辑，不是 JVM 的行为。JVM 只负责在字节码 offset 设置断点，所有的 SMAP 解析和行号映射都由调试器完成。

**调试器内部处理流程**:

```
用户操作: 在 order.drl 第 15 行设置断点

调试器逻辑:
  1. 选择 stratum = "DRL"
  2. 读取 SourceDebugExtension
  3. 解析 SMAP，查找映射: 15 → ?
  4. 找到: *L 节中 15:105
  5. 在 Java 第 105 行设置实际断点

断点命中:
  1. JVM 在 Java:105 停止
  2. 调试器读取当前行号 105
  3. 查找 SMAP 反向映射: 105 → 15
  4. 显示: order.drl, line 15
```

---

## 9. SourceDebugExtension 属性

### 9.1 类文件属性规范

**SourceDebugExtension** 是 JVM class 文件的可选属性。

**ClassFile 结构**:

```
ClassFile {
    u4 magic;
    u2 minor_version;
    u2 major_version;
    u2 constant_pool_count;
    cp_info constant_pool[constant_pool_count-1];
    u2 access_flags;
    u2 this_class;
    u2 super_class;
    u2 interfaces_count;
    u2 interfaces[interfaces_count];
    u2 fields_count;
    field_info fields[fields_count];
    u2 methods_count;
    method_info methods[methods_count];
    u2 attributes_count;
    attribute_info attributes[attributes_count];  ← SourceDebugExtension 在这里
}
```

### 9.2 SourceDebugExtension 属性结构

```
SourceDebugExtension_attribute {
    u2 attribute_name_index;      // 指向常量池 "SourceDebugExtension"
    u4 attribute_length;           // SMAP 字符串的字节长度
    u1 debug_extension[attribute_length];  // SMAP UTF-8 编码
}
```

**字段说明**:

| 字段 | 类型 | 说明 |
|------|------|------|
| `attribute_name_index` | u2 | 常量池索引，指向 UTF8 常量 `"SourceDebugExtension"` |
| `attribute_length` | u4 | SMAP 内容的字节长度（UTF-8 编码） |
| `debug_extension` | u1[] | SMAP 字符串的 UTF-8 字节数组 |

**重要约束**:

- `attribute_length` 最大值: **65535** 字节（Java class 文件属性长度限制）
- 超过限制时需要**降级策略**（如规则级映射代替语句级映射）

### 9.3 使用 ASM 嵌入 SourceDebugExtension

**代码示例**:

```java
import org.objectweb.asm.*;

public class SmapEmbedder {

    public static byte[] embedSMAP(byte[] originalBytecode, String smap) {
        ClassReader cr = new ClassReader(originalBytecode);
        ClassWriter cw = new ClassWriter(cr, 0);

        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public void visitSource(String source, String debug) {
                // 将 SMAP 设置为 SourceDebugExtension
                super.visitSource(source, smap);
            }
        };

        cr.accept(cv, 0);
        return cw.toByteArray();
    }
}
```

**说明**:
- `visitSource(sourceFile, debugExtension)` 第二个参数即为 SMAP 字符串
- ASM 自动将其编码为 `SourceDebugExtension` 属性

### 9.4 使用 javap 验证

**命令**:

```bash
javap -v RulesXXXRuleMethods0.class | grep -A 50 SourceDebugExtension
```

**输出示例**:

```
SourceDebugExtension:
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 0 order.drl
order.drl
*L
5:50
10,3:55
*E
```

---

## 10. 实现要求总结

### 10.1 Language Processor 职责

| 职责 | 说明 |
|------|------|
| **源码转换** | 将 translated-source 转换为 final-source 或更高级的 translated-source |
| **生成 SMAP** | 创建 SMAP 文件，描述输入输出行号映射 |
| **检查输入 SMAP** | 查找输入源旁的 `.smap` 文件并嵌入 |
| **设置 Stratum** | 为生成的 SMAP 指定 stratum 名称 |
| **文件组织** | 将 SMAP 文件与输出源文件放在一起 |

**输出**:
- Final-source 或 translated-source 文件
- 对应的 `.smap` 文件

### 10.2 Compiler 职责

| 职责 | 说明 |
|------|------|
| **编译源码** | 将 final-source 编译为 class 文件 |
| **可选：嵌入 SMAP** | 高级编译器可直接读取 SMAP 并嵌入到 class 文件 |
| **保留调试信息** | 保留 LineNumberTable（用于 Java stratum） |

**输出**:
- Class 文件
- 可选：已嵌入 SourceDebugExtension 的 class 文件

### 10.3 Post-Processor 职责

| 职责 | 说明 |
|------|------|
| **读取 class 和 SMAP** | 加载编译后的 class 文件和对应 SMAP 文件 |
| **解析嵌入 SMAP** | 递归解析 embedded SMAP，生成扁平化 SMAP |
| **嵌入属性** | 使用 ASM 等工具将 SMAP 嵌入为 SourceDebugExtension 属性 |
| **验证** | 检查 SMAP 格式正确性，输出行号递增等 |

**输出**:
- 包含 SourceDebugExtension 的 class 文件

### 10.4 JPDA/JDI 职责

| 职责 | 说明 |
|------|------|
| **读取属性** | 从 class 文件读取 SourceDebugExtension 属性 |
| **解析 SMAP** | 解析 SMAP 格式，构建行号映射表 |
| **Stratum 管理** | 提供 API 列出可用 strata，允许选择 |
| **行号转换** | 双向转换：Java line ↔ Translated-source line |
| **源文件定位** | 根据 stratum 返回正确的源文件名和路径 |

**对外 API**:
- `ReferenceType.sourceDebugExtension()`
- `ReferenceType.availableStrata()`
- `ReferenceType.sourceName(stratum)`
- `ReferenceType.sourcePaths(stratum)`

### 10.5 Debugger (IDE) 职责

| 职责 | 说明 |
|------|------|
| **Stratum 选择 UI** | 提供界面让用户选择调试的语言层级 |
| **源文件显示** | 根据选定 stratum 显示对应源文件 |
| **断点设置** | 在 translated-source 中设置断点，映射到 Java 行 |
| **行号高亮** | 命中断点时高亮正确的源文件和行号 |
| **变量显示** | （超出 JSR-045 范围，需额外机制） |

---

## 11. Drools 实现要点

### 11.1 核心实现清单

基于 JSR-045 规范，Drools 实现语句级调试需要：

| 组件 | 实现要点 |
|------|---------|
| **DroolsSmapGenerator** | 生成符合 JSR-045 的 SMAP 字符串 |
| **SmapEmbedder** | 使用 ASM 将 SMAP 嵌入 class 文件 |
| **RHSLineInfo** | 存储 DRL RHS 块的行号信息 |
| **PackageModel 扩展** | 注册 DRL 文件和行号映射信息 |
| **代码生成器集成** | 在生成 Java 代码时同步生成 SMAP 映射 |

### 11.2 SMAP 格式建议

**Stratum 名称**: `DRL` 或 `Drools`

**示例 SMAP** (单 DRL 文件):

```smap
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 0 order.drl
order.drl
*L
10:50
15,3:60
20:70
*E
```

**示例 SMAP** (多 DRL 文件):

```smap
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 0 order.drl
src/main/resources/order.drl
+ 1 utils.drl
src/main/resources/utils.drl
*L
10:50
15,3:60
25#1:80
30#1,2:90
*E
```

### 11.3 关键映射类型

| 映射类型 | DRL 示例 | 映射策略 |
|---------|---------|---------|
| **M1: Direct** | `$order.setStatus("OK");` | 简单 1:1 映射 |
| **M2: Expansion** | `modify($obj) { setAge(18), setStatus("ADULT") }` | 选择性批量 1:1 映射（跳过框架代码） |
| **M3: Framework** | `drools.update(...)` | 不映射（synthetic，框架生成） |
| **M4: Synthetic** | Lambda 外化类 | 独立 class 文件，独立 SMAP |
| **M5: Non-Code** | 注释、空行 | 不映射（无执行意义） |

**M2 详细说明**:

`modify` 语句展开成多行 Java 代码，但只映射用户代码行，框架代码行不映射：

```drl
DRL 第 10 行: modify($order) {
DRL 第 11 行:     setAge(18),
DRL 第 12 行:     setStatus("ADULT")
DRL 第 13 行: }
```

生成的 Java 代码：
```java
// Java line 50
$order.setAge(18);           ← 映射到 DRL:11
// Java line 51
drools.update(__fh, ...);    ← 不映射（框架代码）
// Java line 52
$order.setStatus("ADULT");   ← 映射到 DRL:12
// Java line 53
drools.update(__fh, ...);    ← 不映射（框架代码）
```

对应的 SMAP：
```smap
*L
11:50    ← DRL:11 → Java:50
12:52    ← DRL:12 → Java:52
```

**关键理解**:
- 不是 1:N 映射（一个 DRL 行映射到多个 Java 行）
- 而是多个 1:1 映射（DRL:11→Java:50, DRL:12→Java:52）
- 跳过了框架代码行（Java:51, Java:53）
- 调试时，用户只会停在 setAge() 和 setStatus() 调用，不会停在 drools.update()

### 11.4 与现有设计的对应

**已设计组件与 JSR-045 规范对应**:

| Drools 组件 | JSR-045 角色 |
|-------------|-------------|
| `PackageModelWriter` | Language Processor（生成 Java + SMAP） |
| `DroolsSmapGenerator` | SMAP 生成器（创建 SMAP 字符串） |
| `SmapEmbedder` | Post-Processor（嵌入 SourceDebugExtension） |
| `JavaParserCompiler` | Compiler（编译 Java → class） |
| IntelliJ IDEA Debugger | JPDA Client（读取 SMAP，映射行号） |
| JVM | 提供 SourceDebugExtension 支持 |

### 11.5 实施步骤建议

1. **Phase 1**: 实现 `DroolsSmapGenerator`（生成 SMAP 字符串）
2. **Phase 2**: 实现 `SmapEmbedder`（嵌入到 class 文件）
3. **Phase 3**: 集成到代码生成流程（PackageModelWriter）
4. **Phase 4**: 测试（使用 JPDA API 验证）
5. **Phase 5**: IDE 集成（IntelliJ IDEA, Eclipse）

### 11.6 关键设计决策

根据 JSR-045 规范，确认以下设计决策：

| 决策 | 依据 |
|------|------|
| **SMAP 第2行** = DRL 文件名 | ✅ 符合 JSP/Groovy 标准实践 |
| ***F 节** 列出输入 DRL 文件 | ✅ 符合规范（FileInfo 描述源文件） |
| **FileID 从 0 开始** | ✅ 规范要求 |
| **输出行号必须递增** | ✅ 规范约束 |
| **支持多 DRL 文件** | ✅ *F 节支持多个 FileInfo |
| **Lambda 独立 SMAP** | ✅ 每个 class 有独立 SourceDebugExtension |
| **Stratum 名称** = "DRL" | ✅ 自定义 stratum，区别于 "Java" |

### 11.7 性能考虑

**SMAP 大小限制**: 65535 字节（class 属性限制）

**降级策略**（当 SMAP 过大时）:

1. **规则级映射**: 只映射规则入口点，不映射每个语句
2. **文件分割**: 将大规则包拆分为多个 package
3. **压缩**: 使用简洁的 LineInfo 格式，避免冗余

**示例**（规则级 vs 语句级）:

```smap
# 规则级（紧凑）
*L
10:50   # 规则 "OrderRule" 入口点
100:200 # 规则 "CustomerRule" 入口点

# 语句级（详细但占用空间大）
*L
10:50
11:51
12:52
13:53
14:54
...
```

### 11.8 测试验证

**验证 SMAP 嵌入**:

```bash
javap -v RulesXXXRuleMethods0.class | grep -A 50 SourceDebugExtension
```

**验证调试器集成**:

```java
// 使用 JDI API
ReferenceType refType = vm.classesByName("RulesXXXRuleMethods0").get(0);

// 1. 检查 SourceDebugExtension 存在
String smap = refType.sourceDebugExtension();
assertNotNull(smap);
assertTrue(smap.startsWith("SMAP"));

// 2. 检查可用 strata
List<String> strata = refType.availableStrata();
assertTrue(strata.contains("DRL"));

// 3. 检查源文件名
String sourceName = refType.sourceName("DRL");
assertEquals("order.drl", sourceName);

// 4. 设置断点测试
Location location = refType.locationsOfLine("DRL", 15).get(0);
BreakpointRequest bp = vm.eventRequestManager().createBreakpointRequest(location);
bp.enable();

// 5. 触发断点，验证停在正确位置
// ...
```

---

## 12. 总结

### 12.1 JSR-045 核心价值

**为编译到 JVM 的非 Java 语言提供源码级调试支持**，通过以下机制实现：

1. **SMAP (Source Map)**: 标准化的行号映射格式
2. **SourceDebugExtension**: JVM class 文件属性，嵌入 SMAP
3. **Stratum**: 多语言视图，允许在不同抽象层次调试
4. **JPDA/JDI 扩展**: API 支持读取和使用 SMAP 信息

### 12.2 关键技术要点

| 要点 | 说明 |
|------|------|
| **最小侵入性** | 不改变 Java 语言、JVM 核心、调试器基础功能 |
| **可扩展性** | 支持任意语言、多级转换、多文件映射 |
| **标准化** | 明确的 SMAP 格式规范和语法 |
| **向后兼容** | 不影响不使用 SourceDebugExtension 的现有 class 文件 |

### 12.3 Drools 实现路径

1. ✅ **设计阶段**: 已完成（v2.0 设计文档）
2. 🚧 **实现阶段**: 基于 JSR-045 规范实现组件
3. ⏳ **测试阶段**: SMAP 格式验证、调试器集成测试
4. ⏳ **发布阶段**: IDE 插件、文档完善

### 12.4 参考资源

- **官方规范**: http://jcp.org/aboutJava/communityprocess/review/jsr045/index.html
- **JPDA 文档**: https://docs.oracle.com/javase/8/docs/technotes/guides/jpda/
- **ASM 文档**: https://asm.ow2.io/
- **Drools 设计文档**: `drools_statement_debug_design_v2.md`

---

**文档版本**: 1.0
**最后更新**: 2025-12-12
**维护者**: Drools 开发团队
