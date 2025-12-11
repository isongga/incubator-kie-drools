# JSR-45 SMAP完全指南

**文档日期**: 2025-12-11
**规范版本**: JSR-45 Final Release (2004)
**目的**: 全面介绍JSR-45规范的语法、使用、实现和最佳实践

---

## 目录

- [1. JSR-45概述](#1-jsr-45概述)
- [2. SMAP语法详解](#2-smap语法详解)
- [3. SMAP实例解析](#3-smap实例解析)
- [4. 嵌入SMAP到字节码](#4-嵌入smap到字节码)
- [5. 调试器使用SMAP](#5-调试器使用smap)
- [6. 高级特性](#6-高级特性)
- [7. 实现指南](#7-实现指南)
- [8. 常见问题](#8-常见问题)

---

## 1. JSR-45概述

### 1.1 什么是JSR-45？

**JSR-45** (Java Specification Request 45) 是Java平台的正式规范，全称为：
**"Debugging Support for Other Languages"**（其他语言的调试支持）

**官方文档**: https://jcp.org/en/jsr/detail?id=45

### 1.2 为什么需要JSR-45？

**问题背景**：

在JSR-45之前，Java调试器只能调试Java源代码：

```
Java Source (.java) → Java Bytecode (.class) → JVM Execution
                          ↑
                      Debugger只能映射到.java文件
```

**挑战**：许多语言编译到Java字节码，但不是从`.java`源文件生成的：

- **JSP** (JavaServer Pages) - `.jsp` → `.java` → `.class`
- **Groovy** - `.groovy` → `.class` (可能没有中间.java)
- **Scala** - `.scala` → `.class`
- **Kotlin** - `.kt` → `.class`
- **DRL** (Drools规则) - `.drl` → `.class`

**JSR-45解决方案**：

```
Original Source (e.g., .jsp, .drl) → Generated Java → Bytecode
         ↑                                                ↓
         └──────────── SMAP Mapping ────────────────────┘
```

通过在字节码中嵌入**SMAP** (Source Map)，调试器可以：
- 在原始源文件（.jsp/.drl等）中设置断点
- 单步调试时显示原始源码，而不是生成的Java代码
- 查看变量时使用原始语言的上下文

### 1.3 核心概念

#### **SMAP (Source Map)**
- 文本格式的映射数据
- 描述"输出文件行号"到"输入文件行号"的对应关系
- 嵌入到`.class`文件的`SourceDebugExtension`属性中

#### **Stratum (层级)**
- 一个SMAP可以包含多个stratum（层级）
- 每个stratum代表一种源语言或编译阶段
- 例如：JSP可能有`JSP`和`Java`两个stratum

#### **SourceDebugExtension**
- Java class文件的可选属性（ClassFile属性）
- 存储SMAP的UTF-8编码文本
- JVM在执行时忽略，调试器读取并使用

### 1.4 规范状态

| 属性 | 值 |
|------|-----|
| **发布日期** | 2004年 |
| **最终版本** | JSR-45 Final Release |
| **JDK支持** | JDK 1.4+ (所有现代JDK) |
| **IDE支持** | IntelliJ IDEA, Eclipse, NetBeans, VS Code (部分) |
| **规范维护** | JCP (Java Community Process) |

---

## 2. SMAP语法详解

### 2.1 SMAP总体结构

SMAP是**纯文本格式**，由多个节（section）组成，每个节以`*`开头。

**完整结构**：

```
SMAP
<GeneratedFileName>
<DefaultStratumId>
*S <StratumSection>
*F <FileSection>
*L <LineSection>
*E
```

**必需节**：
- `SMAP` header
- `*S` Stratum节
- `*F` File节
- `*L` Line节
- `*E` End标记

**可选节**：
- `*V` Vendor节（扩展信息）
- 多个`*S`节（多stratum）

### 2.2 Header（头部）

```
SMAP
<GeneratedFileName>
<DefaultStratumId>
```

#### **第1行：固定标识**
```
SMAP
```
- 必须是第一行
- 固定字符串，用于识别这是一个SMAP

#### **第2行：原始源文件名**
```
<OutputFileName>
```
- **必须使用原始源文件名**，不是生成的 Java 类名
- IDE 调试器根据此名称在项目中查找源文件
- 可以是任意字符串，但应该反映用户看到的文件名
- **推荐做法**：
  - ✅ 使用原始源文件名：`order.drl`（推荐）
  - ✅ 使用描述性名称：`Order Processing Rule`
  - ❌ 不要使用生成的类名：`LambdaConsequenceXXX.java`（错误！）

**示例**：
```
SMAP
order.drl
DRL
```

**JSR-45 规范说明**：此字段在规范中称为 "OutputFileName"，但实际应该填写**原始输入文件名**，供调试器定位源文件使用。

#### **第3行：默认Stratum ID**
```
<DefaultStratumId>
```
- 指定默认的stratum（层级）
- 调试器在没有明确指定时使用此stratum
- 可以是任意字符串，但通常是语言名：
  - `JSP` - JavaServer Pages
  - `Java` - Java源码
  - `DRL` - Drools规则
  - `Groovy` - Groovy脚本

### 2.3 Stratum Section（层级节）

```
*S <StratumID>
```

#### **语法**
```
*S <StratumID>
```
- `*S` - 节标识符（固定）
- `<StratumID>` - 此层级的唯一标识符

#### **用途**
- 一个SMAP可以包含多个stratum
- 每个stratum有独立的文件列表和行映射
- 用于多阶段编译或多语言嵌套

#### **单层级示例**
```smap
SMAP
order.drl
DRL
*S DRL
*F
...
*L
...
*E
```

#### **多层级示例**（JSP编译）
```smap
SMAP
hello.jsp
JSP
*S JSP
*F
+ 0 hello.jsp
hello.jsp
*L
1:10
2:15
*E

*S Java
*F
+ 0 hello_jsp.java
hello_jsp.java
*L
10:100
15:150
*E
```

**用途**：
- `JSP` stratum: hello.jsp → 生成的Java代码
- `Java` stratum: 生成的Java代码 → 字节码

调试器可以选择显示哪个层级：
- 显示JSP源码（用户编写的）
- 或显示生成的Java代码（调试JVM行为）

### 2.4 File Section（文件节）- **输出文件列表**

#### **关键理解**：*F 节列出的是**输出文件**（生成的 Java 类），不是输入文件！

```
*F
<FileID> <OutputFileName>
```

#### **语法**
```
*F
<FileID> <OutputJavaClassName>
```

- `*F` - 文件节标识符（固定）
- `<FileID>` - 输出文件的唯一整数ID（从1开始，注意不是0！）
- `<OutputJavaClassName>` - 生成的 Java 类文件名（如 `RulesXXX.java`）

#### **FileID规则**
- **从 `1` 开始**的连续整数（与其他语言的 JSR-45 实现不同）
- 在 Line 节中通过 `InputLine#FileID:OutputLine` 引用此 ID
- 每个生成的 Java 类有独立的 FileID

#### **示例：单个输出文件**
```smap
SMAP
order.drl         ← 输入文件（DRL 源码）
DRL
*S DRL
*F
1 RulesXXXRuleMethods0.java    ← 输出文件（生成的 Java 类）
*L
10#1:50           ← DRL:10 → FileID=1 的第 50 行
15#1:75
*E
```

#### **示例：多个输出文件（规则类 + Lambda 类）**
```smap
SMAP
order.drl         ← 输入文件
DRL
*S DRL
*F
1 RulesXXXRuleMethods0.java     ← 主规则类
2 LambdaConsequenceXXXX.java    ← Lambda 外化类
3 LambdaConsequenceYYYY.java    ← 另一个 Lambda 类
*L
10#1:50           ← DRL:10 → 规则类:50
12#2:5            ← DRL:12 → Lambda类XXXX:5
15#3:10           ← DRL:15 → Lambda类YYYY:10
*E
```

#### **与其他语言的对比**

**JSP** (Apache Jasper):
```smap
*F
+ 0 index.jsp     ← 这里是输入文件（JSP）
index.jsp
```
JSP 的实现有所不同，可能是因为历史原因或特定需求。

**Groovy**:
```smap
*F
+ 1 MyScript.groovy
MyScript.groovy
```
Groovy 也列出输入文件，但 FileID 从 1 开始。

**DRL（推荐方式）**:
```smap
*F
1 RulesXXXRuleMethods0.java    ← 直接列出输出 Java 类
2 LambdaConsequenceXXXX.java
```
更直接、更清晰的方式：*F 节明确列出所有生成的类文件。

#### **为什么 *F 节应该列出输出文件？**

1. **语义清晰**: *L 节的格式是 `InputLine#OutputFileID:OutputLine`，OutputFileID 引用的应该是输出文件
2. **调试需求**: 调试器需要知道"哪个生成的类文件包含哪些代码"
3. **多类场景**: 一个 DRL 文件可能生成多个 Java 类（规则类、Lambda 类），需要明确区分
4. **行号定位**: 每个输出文件有独立的行号空间，必须通过 FileID 区分

### 2.5 Line Section（行映射节）

这是SMAP的**核心部分**，定义源文件行号到输出文件行号的映射。

#### **基本语法**
```
*L
<LineInfo>
<LineInfo>
...
```

每个`<LineInfo>`的格式：
```
[FileID#]InputStartLine[,RepeatCount][:OutputStartLine][,OutputLineIncrement]
```

#### **完整格式说明**

**必需部分**：
- `InputStartLine` - 源文件起始行号
- `OutputStartLine` - 输出文件起始行号

**可选部分**：
- `FileID#` - 源文件ID（如果不是默认文件0）
- `,RepeatCount` - 连续映射的行数（1:N或N:N映射）
- `,OutputLineIncrement` - 输出行号增量（用于跳跃映射）

#### **格式1：简单1:1映射**
```
InputLine:OutputLine
```

**示例**：
```smap
10:50
```
- 源文件第10行 → 输出文件第50行

#### **格式2：1:N映射（一对多）**
```
InputLine,LineCount:OutputStartLine
```

**示例**：
```smap
20,3:100
```
- 源文件第20行 → 输出文件第100-102行（连续3行）

**含义**：
- 源文件第20行的一条语句，在输出文件中展开为3行
- 输出文件第100行映射到源文件第20行
- 输出文件第101行映射到源文件第20行
- 输出文件第102行映射到源文件第20行

#### **格式3：N:N映射（多对多）**
```
InputLine,RepeatCount:OutputLine,RepeatCount
```

**示例**：
```smap
10,5:50,5
```
- 源文件第10-14行 → 输出文件第50-54行（一一对应）

**含义**：
- 源文件第10行 → 输出文件第50行
- 源文件第11行 → 输出文件第51行
- 源文件第12行 → 输出文件第52行
- 源文件第13行 → 输出文件第53行
- 源文件第14行 → 输出文件第54行

#### **格式4：跳跃映射（OutputLineIncrement）**
```
InputLine:OutputStartLine,OutputLineIncrement
```

**示例**：
```smap
10:50,2
```
- 源文件第10行 → 输出文件第50, 52, 54, 56...（每隔2行）

**用途**：输出文件中交错的代码，例如：
- 第50行：用户代码
- 第51行：框架代码
- 第52行：用户代码
- 第53行：框架代码
- ...

**注意**：这种格式很少使用，通常用明确的多个映射更清晰。

#### **格式5：多文件映射**
```
FileID#InputLine:OutputLine
```

**示例**：
```smap
*F
+ 0 order.drl
order.drl
+ 1 functions.drl
functions.drl
*L
0#10:50        # order.drl第10行 → 输出第50行
0#20:51        # order.drl第20行 → 输出第51行
1#5:52         # functions.drl第5行 → 输出第52行
1#10:53        # functions.drl第10行 → 输出第53行
```

**含义**：
- `0#` 表示文件ID为0（order.drl）
- `1#` 表示文件ID为1（functions.drl）

#### **省略规则**

1. **FileID省略**：如果不写`FileID#`，默认使用文件ID `0`
   ```smap
   10:50  # 等价于 0#10:50
   ```

2. **RepeatCount省略**：默认为1
   ```smap
   10:50  # 等价于 10,1:50
   ```

3. **OutputStartLine省略**：使用上一个映射的下一行
   ```smap
   10:50
   11     # 等价于 11:51（自动递增）
   12     # 等价于 12:52
   ```

#### **映射顺序要求**

**规则**：输出行号（OutputStartLine）必须**严格递增**

**正确示例**：
```smap
*L
10:50
20:51
30:52
```

**错误示例**：
```smap
*L
10:50
30:52
20:51  # ❌ 错误：51 < 52，违反递增规则
```

**原因**：调试器使用二分搜索查找映射，要求输出行号有序。

### 2.6 End Marker（结束标记）

```
*E
```

- 固定字符串，标记SMAP结束
- 必须是最后一行
- 每个stratum必须以`*E`结束

### 2.7 完整SMAP示例

```smap
SMAP
order.drl
DRL
*S DRL
*F
+ 0 src/main/resources/rules/order.drl
order.drl
*L
1:10
5:15
10:20
15,3:25
20:30
*E
```

**解读**：
- 生成文件名：`order.drl`
- 默认stratum：`DRL`
- 只有一个stratum（`DRL`）
- 只有一个源文件（`order.drl`，ID=0）
- 行映射：
  - DRL第1行 → Java第10行
  - DRL第5行 → Java第15行
  - DRL第10行 → Java第20行
  - DRL第15行 → Java第25-27行（1:3映射）
  - DRL第20行 → Java第30行

---

## 3. SMAP实例解析

### 3.1 简单JSP示例

#### **JSP源文件**（hello.jsp）
```jsp
<%@ page contentType="text/html" %>
<html>
<body>
    <h1>Hello, <%= request.getParameter("name") %></h1>
    <p>Current time: <%= new java.util.Date() %></p>
</body>
</html>
```

#### **生成的Java代码**（简化）
```java
public class hello_jsp extends HttpJspBase {
    public void _jspService(HttpServletRequest request, HttpServletResponse response) {
        // Line 1-5: 初始化代码（框架生成）
        JspWriter out = response.getWriter();

        // Line 6: 对应JSP第1行
        out.write("<html>\n");

        // Line 7: 对应JSP第2行
        out.write("<body>\n");

        // Line 8: 对应JSP第3行
        out.write("    <h1>Hello, ");

        // Line 9: 对应JSP第3行（表达式）
        out.print(request.getParameter("name"));

        // Line 10: 对应JSP第3行
        out.write("</h1>\n");

        // Line 11: 对应JSP第4行
        out.write("    <p>Current time: ");

        // Line 12: 对应JSP第4行（表达式）
        out.print(new java.util.Date());

        // Line 13: 对应JSP第4行
        out.write("</p>\n");

        // Line 14-15: 清理代码（框架生成）
    }
}
```

#### **SMAP映射**
```smap
SMAP
hello.jsp
JSP
*S JSP
*F
+ 0 hello.jsp
hello.jsp
*L
1:6
2:7
3:8,3      # JSP第3行 → Java第8-10行（HTML + 表达式 + HTML）
4:11,3     # JSP第4行 → Java第11-13行（HTML + 表达式 + HTML）
*E
```

#### **调试体验**
1. 用户在`hello.jsp`第3行设置断点
2. 调试器在Java第8行停住，显示`hello.jsp:3`
3. 单步执行：
   - 第8行 → `hello.jsp:3`（out.write）
   - 第9行 → `hello.jsp:3`（表达式求值）
   - 第10行 → `hello.jsp:3`（out.write）
4. 用户看到的始终是JSP第3行

### 3.2 Groovy闭包示例

#### **Groovy源文件**
```groovy
// File: calculator.groovy (Lines 1-10)
class Calculator {
    def calculate(a, b, operation) {
        operation(a, b)  // Line 4
    }
}

def calc = new Calculator()
def result = calc.calculate(10, 20) { x, y ->  // Line 8
    x + y  // Line 9
}
println "Result: $result"  // Line 10
```

#### **生成的Java类**（简化）
```java
// ========== Calculator.class ==========
public class Calculator implements GroovyObject {
    // Line 10: Constructor (synthetic)

    // Line 20: calculate方法 (Groovy:4)
    public Object calculate(Object a, Object b, Closure operation) {
        return operation.call(a, b);
    }
}

// ========== calculator$_run_closure1.class（闭包外化）==========
public class calculator$_run_closure1 extends Closure {
    // Line 10: Constructor (synthetic)

    // Line 20: doCall方法 (Groovy:9)
    public Object doCall(Object x, Object y) {
        return x + y;
    }
}

// ========== calculator.class（主脚本）==========
public class calculator extends Script {
    // Line 10: run方法
    public Object run() {
        // Line 15: Groovy:7
        Calculator calc = new Calculator();

        // Line 16: Groovy:8
        Closure closure = new calculator$_run_closure1(this, this);

        // Line 17: Groovy:8
        Object result = calc.calculate(10, 20, closure);

        // Line 18: Groovy:10
        System.out.println("Result: " + result);

        return null;
    }
}
```

#### **SMAP映射（Calculator.class）**
```smap
SMAP
calculator.groovy
Groovy
*S Groovy
*F
+ 0 calculator.groovy
calculator.groovy
*L
4:20
*E
```

#### **SMAP映射（闭包类）**
```smap
SMAP
calculator.groovy
Groovy
*S Groovy
*F
+ 0 calculator.groovy
calculator.groovy
*L
9:20
*E
```

#### **SMAP映射（主脚本）**
```smap
SMAP
calculator.groovy
Groovy
*S Groovy
*F
+ 0 calculator.groovy
calculator.groovy
*L
7:15
8:16,2     # Groovy第8行（创建闭包+调用）→ Java第16-17行
10:18
*E
```

### 3.3 Drools规则示例

#### **DRL源文件**（order.drl）
```drl
rule "ProcessOrder"             // Line 1
when                            // Line 2
    $order: Order(total > 1000) // Line 3
then                            // Line 4
    System.out.println("High value order");  // Line 5
    modify($order) {                         // Line 6
        setStatus("VERIFIED"),               // Line 7
        setPriority(1)                       // Line 8
    }                                        // Line 9
    update($order);                          // Line 10
end                             // Line 11
```

#### **生成的Lambda类**
```java
public class LambdaConsequenceProcessOrder implements Block2<KnowledgeHelper, Order> {
    // Line 5: Synthetic
    private static final long serialVersionUID = 1L;

    // Line 10: Execute方法声明
    @Override
    public void execute(KnowledgeHelper drools, Order $order) {
        // Line 15: User code (DRL:5)
        System.out.println("High value order");

        // Line 16: Framework code (synthetic)
        InternalFactHandle __fh = drools.getFactHandle($order);

        // Line 17: Framework code (synthetic)
        BitMask __mask = AllSetButLastBitMask.get();

        // Line 18: User code (DRL:7)
        $order.setStatus("VERIFIED");

        // Line 19: User code (DRL:8)
        $order.setPriority(1);

        // Line 20: Framework code (synthetic)
        drools.update(__fh, __mask, Order.class);

        // Line 21: User code (DRL:10)
        drools.update($order);
    }

    // Line 25-30: Synthetic (predicateInformation方法)
}
```

#### **SMAP映射**
```smap
SMAP
order.drl
DRL
*S DRL
*F
+ 0 src/main/resources/rules/order.drl
order.drl
*L
5:15       # System.out.println
7:18       # setStatus (modify的第一个setter)
8:19       # setPriority (modify的第二个setter)
10:21      # update调用
*E
```

**关键**：
- Line 16-17（框架代码）没有出现在SMAP中 → synthetic
- Line 5（serialVersionUID）没有映射 → synthetic
- Line 25-30（predicateInformation）没有映射 → synthetic

---

## 4. 嵌入SMAP到字节码

### 4.1 SourceDebugExtension属性

SMAP通过`SourceDebugExtension`属性嵌入到class文件。

#### **ClassFile结构**（简化）
```
ClassFile {
    magic: 0xCAFEBABE
    version: ...
    constant_pool: ...
    access_flags: ...
    this_class: ...
    super_class: ...
    interfaces: ...
    fields: ...
    methods: ...
    attributes: [
        SourceFile,           # 源文件名
        SourceDebugExtension, # ✅ SMAP存储在这里
        LineNumberTable,      # Java行号表
        ...
    ]
}
```

#### **SourceDebugExtension格式**

```
SourceDebugExtension_attribute {
    u2 attribute_name_index;    // 常量池索引："SourceDebugExtension"
    u4 attribute_length;        // 属性长度（字节）
    u1 debug_extension[attribute_length];  // SMAP的UTF-8编码
}
```

**关键点**：
- `debug_extension`是SMAP文本的**UTF-8编码**
- 包含完整的SMAP内容（包括换行符）
- JVM在执行时**忽略**此属性
- 调试器通过JVMTI读取此属性

### 4.2 使用ASM嵌入SMAP

**ASM** (Java Bytecode Manipulation Framework) 是操作字节码的强大工具。

#### **Maven依赖**
```xml
<dependency>
    <groupId>org.ow2.asm</groupId>
    <artifactId>asm</artifactId>
    <version>9.6</version>
</dependency>
```

#### **嵌入SMAP的代码**

```java
import org.objectweb.asm.*;

public class SmapEmbedder {

    /**
     * 将SMAP嵌入到字节码中
     *
     * @param originalBytecode 原始字节码
     * @param smap SMAP字符串
     * @param sourceFileName 源文件名（用于SourceFile属性）
     * @return 嵌入SMAP后的字节码
     */
    public static byte[] embedSMAP(byte[] originalBytecode, String smap, String sourceFileName) {
        ClassReader cr = new ClassReader(originalBytecode);
        ClassWriter cw = new ClassWriter(cr, 0);

        // 创建ClassVisitor，修改visitSource方法
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public void visitSource(String source, String debug) {
                // ✅ 关键：设置SourceFile和SourceDebugExtension
                // source: 源文件名（如"order.drl"）
                // debug: SMAP字符串
                super.visitSource(sourceFileName, smap);
            }
        };

        // 遍历字节码，应用修改
        cr.accept(cv, 0);

        return cw.toByteArray();
    }

    /**
     * 示例：嵌入SMAP到class文件
     */
    public static void main(String[] args) throws Exception {
        // 1. 读取原始字节码
        byte[] originalBytes = Files.readAllBytes(Paths.get("LambdaConsequenceXXX.class"));

        // 2. 准备SMAP
        String smap = """
            SMAP
            order.drl
            DRL
            *S DRL
            *F
            + 0 order.drl
            order.drl
            *L
            5:15
            7:18
            8:19
            *E
            """;

        // 3. 嵌入SMAP
        byte[] smapBytes = embedSMAP(originalBytes, smap, "order.drl");

        // 4. 写回文件
        Files.write(Paths.get("LambdaConsequenceXXX.class"), smapBytes);

        System.out.println("SMAP embedded successfully!");
    }
}
```

#### **验证SMAP是否嵌入**

使用`javap`命令查看class文件：

```bash
javap -v LambdaConsequenceXXX.class | grep -A 20 SourceDebugExtension
```

**输出示例**：
```
SourceDebugExtension:
  SMAP
  order.drl
  DRL
  *S DRL
  *F
  + 0 order.drl
  order.drl
  *L
  5:15
  7:18
  8:19
  *E
```

### 4.3 使用javac的-g选项

**注意**：`javac -g`只生成标准的LineNumberTable，**不会生成SMAP**。

**LineNumberTable vs SMAP**：

| 属性 | LineNumberTable | SourceDebugExtension (SMAP) |
|------|-----------------|----------------------------|
| **生成方式** | javac自动生成 | 需要手动嵌入 |
| **映射** | Java行号 → 字节码偏移 | 原始源码行号 → Java行号 |
| **用途** | Java源码调试 | 其他语言源码调试 |
| **调试器支持** | 所有调试器 | 支持JSR-45的调试器 |

**示例**：

**Java源码**（Hello.java）:
```java
public class Hello {
    public static void main(String[] args) {  // Line 2
        System.out.println("Hello, World!");   // Line 3
    }                                           // Line 4
}
```

**编译**：
```bash
javac -g Hello.java  # -g选项生成调试信息
```

**LineNumberTable**（通过javap -v查看）:
```
LineNumberTable:
  line 2: 0      # Java第2行对应字节码偏移0
  line 3: 9      # Java第3行对应字节码偏移9
  line 4: 17     # Java第4行对应字节码偏移17
```

**如果源码不是Java**（如DRL），LineNumberTable无效，必须使用SMAP。

---

## 5. 调试器使用SMAP

### 5.1 调试器架构

```
┌─────────────────────────────────────────┐
│          IDE / Debugger Frontend        │
│  (IntelliJ IDEA, Eclipse, VS Code)      │
└────────────────┬────────────────────────┘
                 │
                 ↓
         ┌───────────────┐
         │   JDWP/JVMTI  │  ← Java调试协议
         └───────┬───────┘
                 │
                 ↓
         ┌───────────────┐
         │      JVM      │
         └───────────────┘
                 ↓
         ┌───────────────┐
         │  .class files │
         │  (with SMAP)  │
         └───────────────┘
```

### 5.2 SMAP读取过程

#### **步骤1：加载class文件**

调试器通过JVMTI（JVM Tool Interface）加载class：

```java
// 伪代码
ReferenceType refType = virtualMachine.classesByName("LambdaConsequenceXXX").get(0);
```

#### **步骤2：读取SourceDebugExtension**

```java
// JVMTI提供的API
String smap = refType.sourceDebugExtension();

// 返回SMAP字符串
// 如果class文件没有SourceDebugExtension，返回null或抛出异常
```

#### **步骤3：解析SMAP**

调试器解析SMAP，建立映射表：

```java
public class SmapParser {
    private Map<Integer, SourceLocation> javaToDrl = new HashMap<>();
    private Map<SourceLocation, List<Integer>> drlToJava = new HashMap<>();

    public void parse(String smap) {
        String[] lines = smap.split("\n");
        // ... 解析*F节，*L节 ...

        // 建立双向映射
        for (LineEntry entry : lineEntries) {
            int javaLine = entry.outputLine;
            int drlLine = entry.inputLine;
            String drlFile = files.get(entry.fileId);

            SourceLocation loc = new SourceLocation(drlFile, drlLine);

            // Java → DRL映射
            javaToDrl.put(javaLine, loc);

            // DRL → Java映射
            drlToJava.computeIfAbsent(loc, k -> new ArrayList<>()).add(javaLine);
        }
    }

    // 查询方法
    public SourceLocation getDrlLocation(int javaLine) {
        return javaToDrl.get(javaLine);
    }

    public List<Integer> getJavaLines(String drlFile, int drlLine) {
        return drlToJava.getOrDefault(new SourceLocation(drlFile, drlLine), Collections.emptyList());
    }
}
```

### 5.3 设置断点

**用户操作**：在`order.drl`第5行设置断点

**调试器处理**：

```java
public void setBreakpoint(String drlFile, int drlLine) {
    // 1. 查找对应的Java行号
    List<Integer> javaLines = smapParser.getJavaLines(drlFile, drlLine);

    if (javaLines.isEmpty()) {
        showWarning("No executable code at line " + drlLine);
        return;
    }

    // 2. 在每个对应的Java行设置JVM断点
    for (int javaLine : javaLines) {
        // 获取Location对象（ReferenceType + 行号）
        List<Location> locations = refType.locationsOfLine(javaLine);

        for (Location location : locations) {
            // 创建断点请求
            BreakpointRequest bp = eventRequestManager.createBreakpointRequest(location);
            bp.setSuspendPolicy(EventRequest.SUSPEND_ALL);
            bp.enable();
        }
    }

    // 3. 在IDE中显示断点标记
    showBreakpointMarker(drlFile, drlLine);
}
```

### 5.4 断点命中

**JVM事件**：断点命中，当前Java行号为15

**调试器处理**：

```java
public void onBreakpointHit(BreakpointEvent event) {
    // 1. 获取当前位置
    Location location = event.location();
    int javaLine = location.lineNumber();
    String javaClass = location.declaringType().name();

    // 2. 尝试使用SMAP映射
    SourceLocation drlLocation = smapParser.getDrlLocation(javaLine);

    if (drlLocation != null) {
        // ✅ 有SMAP映射，显示DRL源码
        openFile(drlLocation.file);
        highlightLine(drlLocation.line);
        updateStatusBar("Stopped at " + drlLocation.file + ":" + drlLocation.line);
    } else {
        // ❌ 没有SMAP映射，降级显示Java源码
        openFile(javaClass + ".java");
        highlightLine(javaLine);
        updateStatusBar("Stopped at " + javaClass + ".java:" + javaLine);
    }

    // 3. 更新调用栈
    updateCallStack();
}
```

### 5.5 单步调试

**用户操作**：单步执行（Step Over）

**调试器处理**：

```java
public void stepOver() {
    int currentJavaLine = getCurrentJavaLine();

    // 查找下一个有SMAP映射的Java行（跳过synthetic代码）
    int nextMappedLine = findNextMappedLine(currentJavaLine);

    if (nextMappedLine > 0) {
        // 设置临时断点在下一个映射行
        setTemporaryBreakpoint(nextMappedLine);
        resume();
    } else {
        // 标准单步（没有SMAP信息）
        executeStandardStepOver();
    }
}

private int findNextMappedLine(int currentJavaLine) {
    // 遍历后续行，找到第一个有SMAP映射的
    for (int line = currentJavaLine + 1; line < currentJavaLine + 100; line++) {
        if (smapParser.getDrlLocation(line) != null) {
            return line;
        }
    }
    return -1;
}
```

**效果**：
- 自动跳过synthetic代码（框架代码）
- 用户只在用户代码处停止
- 调试体验更流畅

### 5.6 调用栈显示

**标准Java调用栈**：
```
LambdaConsequenceXXX.execute():15
RulesXXX.rule_ProcessOrder():120
...
```

**带SMAP的调用栈**：
```
order.drl:5 (ProcessOrder rule)
LambdaConsequenceXXX.execute():15
RulesXXX.rule_ProcessOrder():120
...
```

**实现**：
```java
public void updateCallStack() {
    List<StackFrame> frames = thread.frames();

    for (StackFrame frame : frames) {
        Location location = frame.location();
        int javaLine = location.lineNumber();
        ReferenceType refType = location.declaringType();

        // 尝试获取SMAP
        String smap = refType.sourceDebugExtension();
        if (smap != null) {
            SmapParser parser = new SmapParser();
            parser.parse(smap);

            SourceLocation drlLoc = parser.getDrlLocation(javaLine);
            if (drlLoc != null) {
                // 显示DRL位置
                displayStackFrame(drlLoc.file + ":" + drlLoc.line);
                continue;
            }
        }

        // 降级：显示Java位置
        displayStackFrame(refType.name() + ":" + javaLine);
    }
}
```

---

## 6. 高级特性

### 6.1 多Stratum支持

**场景**：JSP编译涉及多个阶段

```
hello.jsp → hello_jsp.java → hello_jsp.class
```

**多Stratum SMAP**：

```smap
SMAP
hello.jsp
JSP
*S JSP
*F
+ 0 hello.jsp
hello.jsp
*L
1:10
2:15
3:20,3
*E

*S Java
*F
+ 0 hello_jsp.java
hello_jsp.java
*L
10:100
15:150
20:200
21:210
22:220
*E
```

**调试器选择Stratum**：

```java
// JVMTI API
String defaultStratum = refType.defaultStratum();  // "JSP"

// 获取可用stratum列表
List<String> strata = refType.availableStrata();  // ["JSP", "Java"]

// 设置活动stratum
debugger.setStratum("JSP");  // 显示JSP源码
// 或
debugger.setStratum("Java"); // 显示生成的Java代码
```

**用途**：
- 用户模式：显示JSP源码（`JSP` stratum）
- 调试模式：显示生成的Java代码（`Java` stratum）

### 6.2 文件路径解析

**问题**：SMAP中的文件路径可能是相对的或不完整的

**SMAP**：
```smap
*F
+ 0 order.drl
order.drl
```

**调试器需要找到实际文件**：

```java
public File resolveSourceFile(String smapPath, String classFilePath) {
    // 策略1: 相对于class文件的目录
    File classDir = new File(classFilePath).getParentFile();
    File candidate = new File(classDir, smapPath);
    if (candidate.exists()) return candidate;

    // 策略2: 相对于项目源码根目录
    File srcRoot = findSourceRoot(classFilePath);  // e.g., src/main/resources
    candidate = new File(srcRoot, smapPath);
    if (candidate.exists()) return candidate;

    // 策略3: 在classpath中搜索
    candidate = searchInClasspath(smapPath);
    if (candidate != null) return candidate;

    // 策略4: 要求用户指定
    return askUserForFile(smapPath);
}
```

**最佳实践**：
- 使用项目相对路径：`src/main/resources/rules/order.drl`
- 或使用包路径：`com/example/rules/order.drl`
- 避免绝对路径（不可移植）

### 6.3 OutputLineIncrement的用途

**场景**：输出代码中用户代码和框架代码交错

**DRL**：
```drl
then
    statement1();  // Line 5
    statement2();  // Line 6
    statement3();  // Line 7
end
```

**生成的Java**（交错模式）：
```java
statement1();                  // Line 100 - User
logStatement("statement1");    // Line 101 - Framework
statement2();                  // Line 102 - User
logStatement("statement2");    // Line 103 - Framework
statement3();                  // Line 104 - User
logStatement("statement3");    // Line 105 - Framework
```

**SMAP（使用OutputLineIncrement）**：
```smap
5,3:100,2  # DRL第5-7行 → Java第100,102,104（每隔2行）
```

**等价的明确映射**：
```smap
5:100
6:102
7:104
```

**建议**：使用明确映射更清晰，OutputLineIncrement容易混淆。

### 6.4 Vendor扩展节

JSR-45允许自定义扩展节（以`*V`开头）。

**示例**：
```smap
SMAP
order.drl
DRL
*S DRL
*F
+ 0 order.drl
order.drl
*L
5:15
*V Drools
version=8.44.0
ruleId=abc123
exprId=expr_001
*E
```

**用途**：
- 存储编译器特定信息
- 调试器可以选择使用或忽略

**注意**：标准调试器会**忽略**`*V`节，不影响调试功能。

---

## 7. 实现指南

### 7.1 SMAP生成器实现

#### **完整实现**

```java
public class DroolsSmapGenerator {
    private final String generatedFileName;
    private final String defaultStratumId;

    // 文件映射
    private final Map<String, Integer> fileMap = new LinkedHashMap<>();
    private int nextFileId = 0;

    // 行映射
    private final List<LineMapping> lineMappings = new ArrayList<>();

    public DroolsSmapGenerator(String drlFileName) {
        this.generatedFileName = drlFileName;
        this.defaultStratumId = "DRL";
        registerFile(drlFileName);
    }

    // 注册文件
    public int registerFile(String filePath) {
        return fileMap.computeIfAbsent(filePath, f -> nextFileId++);
    }

    // 添加映射
    public void addMapping(int drlLine, int javaLine, int lineCount) {
        addMapping(drlLine, javaLine, lineCount, 0);
    }

    public void addMapping(int drlLine, int javaLine, int lineCount, int fileId) {
        lineMappings.add(new LineMapping(drlLine, javaLine, lineCount, fileId));
    }

    // 生成SMAP
    public String generateSMAP() {
        StringBuilder sb = new StringBuilder();

        // Header
        sb.append("SMAP\n");
        sb.append(generatedFileName).append("\n");
        sb.append(defaultStratumId).append("\n");

        // Stratum
        sb.append("*S ").append(defaultStratumId).append("\n");

        // File section
        sb.append("*F\n");
        for (Map.Entry<String, Integer> entry : fileMap.entrySet()) {
            String filePath = entry.getKey();
            int fileId = entry.getValue();
            String fileName = extractFileName(filePath);

            sb.append("+ ").append(fileId).append(" ").append(filePath).append("\n");
            sb.append(fileName).append("\n");
        }

        // Line section
        sb.append("*L\n");

        // 排序映射（按输出行号递增）
        lineMappings.sort(Comparator.comparingInt(m -> m.outputLine));

        for (LineMapping mapping : lineMappings) {
            // FileID#InputLine,LineCount:OutputLine

            if (mapping.fileId != 0) {
                sb.append(mapping.fileId).append("#");
            }

            sb.append(mapping.inputLine);

            if (mapping.lineCount > 1) {
                sb.append(",").append(mapping.lineCount);
            }

            sb.append(":").append(mapping.outputLine);
            sb.append("\n");
        }

        // End marker
        sb.append("*E\n");

        return sb.toString();
    }

    private String extractFileName(String filePath) {
        int lastSlash = Math.max(filePath.lastIndexOf('/'), filePath.lastIndexOf('\\'));
        return lastSlash >= 0 ? filePath.substring(lastSlash + 1) : filePath;
    }

    private static class LineMapping {
        final int inputLine;
        final int outputLine;
        final int lineCount;
        final int fileId;

        LineMapping(int inputLine, int outputLine, int lineCount, int fileId) {
            this.inputLine = inputLine;
            this.outputLine = outputLine;
            this.lineCount = lineCount;
            this.fileId = fileId;
        }
    }
}
```

#### **使用示例**

```java
public class SmapGeneratorTest {
    public static void main(String[] args) {
        // 1. 创建生成器
        DroolsSmapGenerator smap = new DroolsSmapGenerator("order.drl");

        // 2. 添加映射
        smap.addMapping(5, 15, 1);    // DRL:5 → Java:15
        smap.addMapping(7, 18, 1);    // DRL:7 → Java:18
        smap.addMapping(8, 19, 1);    // DRL:8 → Java:19
        smap.addMapping(10, 21, 1);   // DRL:10 → Java:21

        // 3. 生成SMAP字符串
        String smapString = smap.generateSMAP();

        System.out.println(smapString);
    }
}
```

**输出**：
```smap
SMAP
order.drl
DRL
*S DRL
*F
+ 0 order.drl
order.drl
*L
5:15
7:18
8:19
10:21
*E
```

### 7.2 集成到编译流程

#### **编译流程**

```
DRL源码
    ↓
[解析] PackageDescr + 行号信息
    ↓
[模型生成] Canonical Model
    ↓
[代码生成] Java源码 + SMAP生成
    ↓
[编译] Java → 字节码
    ↓
[嵌入SMAP] 使用ASM修改字节码
    ↓
.class文件（包含SMAP）
```

#### **关键集成点**

**Point 1: 代码生成时生成SMAP**

```java
public class LambdaClassWriter {
    public CreatedClass createLambdaClass(RuleContext context) {
        String drlFile = context.getRuleDescr().getResource().getSourcePath();
        DroolsSmapGenerator smapGen = new DroolsSmapGenerator(drlFile);

        // 生成Java代码 + 注册SMAP映射
        StringBuilder javaCode = new StringBuilder();
        // ... 生成代码 ...

        // 每次写入用户代码时：
        smapGen.addMapping(drlLine, javaLine, 1);
        javaCode.append("...");

        // 创建CreatedClass
        CreatedClass lambdaClass = new CreatedClass(...);
        lambdaClass.setSourceCode(javaCode.toString());
        lambdaClass.setSmapData(smapGen.generateSMAP());  // ✅ 附加SMAP

        return lambdaClass;
    }
}
```

**Point 2: 编译时嵌入SMAP**

```java
public class JavaParserCompiler {
    public static Map<String, Class<?>> compileAll(List<GeneratedClassWithPackage> classes) {
        // 1. 编译Java → 字节码
        Map<String, byte[]> bytecodes = compileToJavac(classes);

        // 2. 嵌入SMAP
        for (GeneratedClassWithPackage gcwp : classes) {
            String smap = gcwp.getSmapData();
            if (smap != null && !smap.isEmpty()) {
                String className = gcwp.getPackageName() + "." + gcwp.getClassName();
                byte[] originalBytes = bytecodes.get(className);

                // ✅ 使用ASM嵌入SMAP
                byte[] smapBytes = SmapEmbedder.embedSMAP(
                    originalBytes,
                    smap,
                    gcwp.getSourceFileName()
                );

                bytecodes.put(className, smapBytes);
            }
        }

        // 3. 加载类
        return loadClasses(bytecodes, classLoader);
    }
}
```

### 7.3 测试验证

#### **单元测试**

```java
@Test
public void testSmapGeneration() {
    DroolsSmapGenerator smap = new DroolsSmapGenerator("test.drl");

    smap.addMapping(10, 50, 1);
    smap.addMapping(20, 100, 3);  // 1:3映射

    String result = smap.generateSMAP();

    // 验证格式
    assertTrue(result.startsWith("SMAP\n"));
    assertTrue(result.contains("test.drl\n"));
    assertTrue(result.endsWith("*E\n"));

    // 验证映射
    assertTrue(result.contains("10:50\n"));
    assertTrue(result.contains("20,3:100\n"));
}

@Test
public void testSmapEmbedding() throws Exception {
    // 1. 编译Java类
    byte[] bytecode = compileJavaClass("TestClass.java");

    // 2. 嵌入SMAP
    String smap = "SMAP\ntest.drl\nDRL\n*S DRL\n*F\n+ 0 test.drl\ntest.drl\n*L\n10:50\n*E\n";
    byte[] smapBytecode = SmapEmbedder.embedSMAP(bytecode, smap, "test.drl");

    // 3. 加载类
    Class<?> clazz = loadClass("TestClass", smapBytecode);

    // 4. 验证SMAP
    String extractedSmap = extractSmapFromClass(clazz);
    assertNotNull(extractedSmap);
    assertTrue(extractedSmap.contains("test.drl"));
    assertTrue(extractedSmap.contains("10:50"));
}
```

#### **集成测试（需要真实调试器）**

```java
@Test
public void testDebuggingWithSmap() throws Exception {
    String drl = """
        rule "TestRule"
        when
            $p: Person(age > 18)
        then
            System.out.println("Adult");  // DRL Line 5
        end
        """;

    // 编译规则
    KieBuilder builder = buildDRL(drl);
    Class<?> lambdaClass = extractLambdaClass(builder);

    // 验证SMAP存在
    String smap = extractSmapFromClass(lambdaClass);
    assertNotNull(smap);
    assertTrue(smap.contains("5:"));  // DRL第5行有映射

    // ✅ 理想情况：启动调试器并验证
    // 但这需要真实的JVM调试会话，通常在IDE中手动验证
}
```

---

## 8. 常见问题

### 8.1 SMAP不生效

**症状**：调试器仍然显示Java行号，不是DRL行号

**排查步骤**：

1. **检查SMAP是否嵌入**
   ```bash
   javap -v MyClass.class | grep SourceDebugExtension
   ```
   - 如果没有输出，SMAP未嵌入

2. **检查SMAP格式**
   ```bash
   javap -v MyClass.class | grep -A 20 SourceDebugExtension
   ```
   - 检查是否以`SMAP`开头
   - 检查是否以`*E`结尾
   - 检查格式是否正确

3. **检查IDE/调试器支持**
   - IntelliJ IDEA: 完全支持JSR-45
   - Eclipse: 完全支持JSR-45
   - VS Code: 部分支持（可能需要扩展）

4. **检查源文件路径**
   - 调试器能否找到DRL文件？
   - 尝试使用绝对路径测试

### 8.2 行号偏移

**症状**：断点停在错误的行

**原因**：
- 行号计算错误（忘记偏移）
- JavaParser解析时行号是相对的

**解决方案**：

```java
// ❌ 错误：直接使用JavaParser的行号
int line = stmt.getRange().get().begin.line;  // 相对行号
smapGen.addMapping(line, javaLine, 1);

// ✅ 正确：加上偏移量
int relativeLine = stmt.getRange().get().begin.line;
int absoluteLine = rhsStartLine + relativeLine - 1;  // 绝对行号
smapGen.addMapping(absoluteLine, javaLine, 1);
```

### 8.3 框架代码可见

**症状**：调试时在`getFactHandle`、`update`等行停住

**原因**：框架代码没有标记为synthetic

**解决方案**：

```java
// ✅ 框架代码前标记synthetic
smapGen.markSynthetic();
out.println("InternalFactHandle fh = drools.getFactHandle($obj);");

// ✅ 或者，不为框架代码添加映射（推荐）
// 只为用户代码添加映射
if (isUserCode(stmt)) {
    smapGen.addMapping(drlLine, javaLine, 1);
}
out.println(stmt);
```

### 8.4 多文件映射

**症状**：规则引用多个DRL文件，只映射到一个

**解决方案**：

```java
// 注册所有文件
int orderFileId = smapGen.registerFile("order.drl");
int functionsFileId = smapGen.registerFile("functions.drl");

// 使用文件ID映射
smapGen.addMapping(10, 50, 1, orderFileId);      // order.drl:10 → Java:50
smapGen.addMapping(5, 51, 1, functionsFileId);   // functions.drl:5 → Java:51
```

### 8.5 性能问题

**症状**：编译时间显著增加

**优化策略**：

1. **延迟SMAP生成**
   ```java
   // ❌ 每次addMapping都生成SMAP
   public void addMapping(...) {
       mappings.add(...);
       this.smapString = generateSMAP();  // 慢！
   }

   // ✅ 只在最后生成一次
   public String getSMAP() {
       if (cachedSmap == null) {
           cachedSmap = generateSMAP();
       }
       return cachedSmap;
   }
   ```

2. **批量映射**
   ```java
   // ✅ 批量添加
   List<LineMapping> batch = ...;
   smapGen.addMappingsBatch(batch);
   ```

3. **并行处理**
   ```java
   // ✅ 并行生成Lambda类的SMAP
   lambdaClasses.parallelStream()
       .forEach(lambda -> lambda.setSmapData(generateSMAP(lambda)));
   ```

---

## 9. 参考资源

### 9.1 官方规范

- **JSR-45规范**: https://jcp.org/en/jsr/detail?id=45
- **JSR-45 Final Release PDF**: https://jcp.org/aboutJava/communityprocess/final/jsr045/

### 9.2 相关工具

| 工具 | 用途 | 链接 |
|------|------|------|
| **ASM** | 字节码操作库 | https://asm.ow2.io/ |
| **javap** | 查看class文件结构 | JDK自带 |
| **JDWP** | Java调试协议 | JDK文档 |
| **JVMTI** | JVM工具接口 | JDK文档 |

### 9.3 实际应用案例

| 项目 | 语言 | SMAP用途 |
|------|------|---------|
| **Tomcat/Jetty** | JSP | JSP → Java映射 |
| **Groovy** | Groovy | Groovy → Java映射 |
| **Kotlin** | Kotlin | Kotlin → Java映射 |
| **Scala** | Scala | Scala → Java映射 |
| **Drools** | DRL | DRL → Java映射 |

### 9.4 学习资源

- **Oracle JSR-45 Guide**: https://docs.oracle.com/javase/8/docs/technotes/guides/jpda/jsr045.html
- **Groovy SMAP Implementation**: Groovy编译器源码
- **Tomcat JSP Compiler**: Jasper编译器源码

---

## 10. 总结

### 10.1 关键要点

✅ **JSR-45核心**：
- SMAP是文本格式的源码映射
- 嵌入到class文件的SourceDebugExtension属性
- 调试器使用SMAP实现原始源码级调试

✅ **SMAP结构**：
- Header（3行）：`SMAP`、文件名、stratum ID
- `*S` Stratum节：层级定义
- `*F` File节：源文件列表
- `*L` Line节：行号映射（核心）
- `*E` End标记

✅ **行映射格式**：
- 简单：`InputLine:OutputLine`
- 1:N：`InputLine,LineCount:OutputLine`
- 多文件：`FileID#InputLine:OutputLine`

✅ **实现关键**：
- 使用ASM嵌入SMAP到字节码
- 框架代码不映射（synthetic）
- 输出行号必须递增

### 10.2 最佳实践

1. **简洁优先**：使用简单的映射格式，避免复杂的OutputLineIncrement
2. **精确映射**：每个用户语句独立映射，提供最佳调试体验
3. **框架隐藏**：框架代码不映射，保持用户视角清晰
4. **文件路径**：使用相对路径，提高可移植性
5. **测试验证**：在真实IDE中验证调试体验

### 10.3 下一步

- 阅读JSR-45官方规范（PDF）
- 研究Groovy/JSP的SMAP实现
- 实施Drools的SMAP支持
- 在IDE中测试验证

---

**文档结束**

**版本**: 1.0
**作者**: Claude Code
**参考**: JSR-45 Final Release, ASM Documentation
