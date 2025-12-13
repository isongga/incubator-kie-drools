# JSR‑045：对其他语言的调试支持（完整中文翻译）

> 原文来源：[https://www.iteye.com/blog/dollyn-1401547](https://www.iteye.com/blog/dollyn-1401547)
>
> 本文为 **JSR‑045: Debugging Support for Other Languages** 的完整中文翻译，按照规范原有结构逐节翻译，适合规则引擎、DSL、代码生成、字节码调试、SourceDebugExtension / SMAP 等场景参考。

---

## 1. Introduction（引言）

JSR‑045 is a specification for languages other than Java, which need to be compiled to class files and run and debug on the Java VM.

JSR‑045 是一个针对 **非 Java 语言** 的规范，这些语言需要被编译成 **class 文件**，并且能够在 **Java 虚拟机（JVM）** 上运行和调试。

The following content is from:
[http://jcp.org/aboutJava/communityprocess/review/jsr045/index.html](http://jcp.org/aboutJava/communityprocess/review/jsr045/index.html)

以下内容来自 JCP 官方对 JSR‑045 的规范描述。

---

## 2. Goal（目标）

A mechanism is needed by which programs executed under the Java™ virtual machine but written in languages other than the Java programming language, can be debugged with references to the original source (for example, source file and line number references).

需要一种机制，使得 **在 JVM 上执行、但并非用 Java 编写的程序**，在调试时仍然可以 **回溯到原始语言的源代码**（例如原始源文件名和行号）。

### Constraints（约束）

* No change to the Java programming language.

  不修改 Java 编程语言本身。

* Optional change to Java programming language compiler.

  Java 编译器可以选择性修改。

* No change to JPDA clients (debuggers, …) for basic functionality, except tools that arbitrarily prohibit non‑Java programming language source.

  不要求修改 JPDA 客户端（调试器等）的基本功能，除非某些工具人为禁止非 Java 源代码。

* Minimal change to Java virtual machine.

  对 Java 虚拟机的修改应当尽可能少。

* No change to the Java platform class libraries.

  不修改 Java 平台类库。

---

## 3. Terminology（术语说明）

### final‑source（最终源）

The final form of source. This source will be compiled into a class file. Typically, final‑source is Java programming language source.

最终形式的源代码，该源代码会被编译成 class 文件。通常情况下，final‑source 是 Java 源代码。

---

### translated‑source（被翻译的源）

Source that will be translated by a language‑processor into another language or form.

将被语言处理器翻译为另一种语言或形式的源代码。

---

### language‑processor（语言处理器）

A program that translates source from one language to another.

一种将源代码从一种语言翻译为另一种语言的程序。

---

### class file（类文件）

A collection of bytes in Java virtual machine class file format.

以 JVM class 文件格式表示的一组字节。

---

### compiler（编译器）

A compiler which converts final‑source to class files.

将 final‑source 编译为 class 文件的编译器。

---

### post‑processor（后处理器）

A tool that processes class files after compilation.

在编译之后对 class 文件进行处理的工具。

---

### Source Map / SMAP（源映射 / SMAP 文件）

A Source Map describes a mapping between source positions in an input language and generated output.

源映射（SMAP）描述了输入语言中的源代码位置与生成输出之间的映射关系。

---

### stratum（语言层 / 视图层）

A view of a class from a particular, named, programming language level.

从某一个特定命名的编程语言层级来查看一个类的视图。

---

### JPDA / JDI

Java Platform Debugger Architecture / Java Debug Interface。

Java 平台调试架构 / Java 调试接口。

---

### SourceDebugExtension attribute

A class file attribute that stores source mapping information.

class 文件中的一个属性，用于存储源代码映射信息。

---

## 4. Approach（总体方案）

JSR‑045 defines a way to associate source mapping information with class files.

JSR‑045 定义了一种 **将源代码映射信息关联到 class 文件中** 的方法。

---

### 4.1 Single Translation（单次翻译）

A language‑processor translates the translated‑source to final‑source and also creates an SMAP file that describes mapping between input and output.

语言处理器将 translated‑source 翻译为 final‑source，同时生成一个 SMAP 文件，用于描述输入与输出之间的映射关系。

The post‑processor takes the class file and the SMAP file as input, and adds a SourceDebugExtension attribute to the class file.

后处理器以 class 文件和 SMAP 文件作为输入，并向 class 文件中写入 SourceDebugExtension 属性。

Debugging tools using JPDA can then use this mapping so that the debugger displays information at the level of the original language.

调试工具（基于 JPDA）即可利用这些映射，使调试器展示 **原始语言级别** 的调试信息。

---

### 4.2 Multiple Translation（多阶段翻译）

JSR‑045 supports multiple translation steps by chaining strata.

JSR‑045 支持通过 **多层 stratum** 的方式表示多阶段翻译过程。

Each translation step may define its own stratum.

每一次翻译步骤都可以定义自己的 stratum（语言视图层）。

---

## 5. Scope（规范范围）

Mapping semantics (like variable and data views) across languages is discussed but deferred for a possible subsequent JSR.

跨语言的语义映射（例如变量和数据视图）虽然被讨论过，但被推迟到未来可能的 JSR 中处理。

The ability to choose the source level to view is addressed in this JSR.

本 JSR 处理的是 **选择查看哪一层源代码视图** 的能力。

Finding source files currently uses existing debugger mechanisms such as source path and package directory structures.

源文件的查找仍然使用现有调试器机制，例如 source path 和包目录结构。

---

## 6. Source Map Format（SMAP 格式）

An SMAP consists of a header and one or more sections of mapping information.

一个 SMAP 文件由 **头部** 和 **一个或多个映射段** 组成。

### 6.1 SMAP Header（头部）

The first line of an SMAP is the four letters "SMAP".

SMAP 的第一行必须是字符串 `SMAP`。

The second line is the name of the generated file.

第二行是 **生成文件的名称**（不包含路径）。

The third line is the default stratum.

第三行是默认的 stratum 名称。

---

### 6.2 File Section（文件段）

The File Section maps file identifiers to source file names.

文件段用于将文件 ID 映射到源文件名。

---

### 6.3 Line Section（行号映射段）

The Line Section maps input line numbers to output line numbers.

行号映射段用于描述 **输入语言行号** 与 **输出语言行号** 的对应关系。

Repeat counts may be used to compress mappings.

可以使用 RepeatCount 来压缩重复映射。

---

## 7. SourceDebugExtension Attribute（SourceDebugExtension 属性）

The SMAP is stored in the class file in the SourceDebugExtension attribute.

SMAP 内容被存储在 class 文件的 SourceDebugExtension 属性中。

The JVM ignores this attribute except when queried by debugging tools.

JVM 在执行时会忽略该属性，只有调试工具会读取它。

---

## 8. Debugger Support（调试器支持）

JPDA exposes source mapping information to debugging tools.

JPDA 会将源代码映射信息暴露给调试器。

Debuggers may allow the user to select which stratum to view.

调试器可以允许用户选择要查看的语言层（stratum）。

---

## 9. Example（示例）

An example SMAP mapping a fictitious language Foo to Java:

以下是一个将虚构语言 Foo 映射到 Java 的 SMAP 示例：

```
SMAP
Example.java
Foo
*S Foo
*F
1 FooFile.foo
*L
1#1,10:1
*E
```

该示例描述了 FooFile.foo 的前 10 行映射到 Example.java 的前 10 行。

---

## 10. Summary（总结）

JSR‑045 provides a standardized mechanism for mapping non‑Java source languages onto Java bytecode for debugging.

JSR‑045 提供了一套 **标准化机制**，用于将非 Java 语言的源代码映射到 Java 字节码，从而实现可调试性。

It is the foundation for debugging JSP, Groovy, Kotlin, Scala, rule languages, DSLs, and code‑generation systems.

它是 JSP、Groovy、Kotlin、Scala、规则语言、DSL 以及代码生成系统调试能力的基础。

---

（完）
