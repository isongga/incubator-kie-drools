# 一、最终字节码是否包含 SMAP？
YES

JSR-45 定义的 SMAP 信息必须被放入 class 文件的：

👉 SourceDebugExtension attribute

并且它是一个标准的 class-file attribute，HotSpot JVM 会接受它。

class 文件结构中类似下面这样：
```
ClassFile {
...
SourceFile: "Rules_12345.java"
SourceDebugExtension: "<完整的 SMAP 字符串>"
LineNumberTable (per method)
...
}
```

注意：SMAP 是完全原样存储的字符串，JVM 不修改。

# 🔥 二、JVM 如何处理 SMAP？（关键）
⚠ JVM 不解析、不执行、不映射 SMAP。

只做一件事：

把 SourceDebugExtension 作为 attribute 加载到类中，然后提供给调试协议(JDWP)。

JVM 在运行字节码时：

不根据 SMAP 行号执行代码

不根据 SMAP 决定断点

不根据 SMAP 跳转

JVM 只使用 LineNumberTable 来标识“哪个字节码 offset 属于哪个 Java 行号”。

SMAP 是为调试器准备的，而不是为 JVM 准备的。

🧠 那么 SMAP 作用在哪里？

在 JVM 的 JPDA（Java Platform Debugger Architecture）层：

调试器通过 JDI/JDWP 读到 class 信息时，JVM 会把：

SourceFile

LineNumberTable

SourceDebugExtension（SMAP）

全部提供给调试器。

调试器负责解析 SMAP。


# debugger怎么使用smap？

```
┌────────────┐        ┌──────────────┐        ┌────────────┐
│   Debugger │  JDWP  │      JVM     │  执行  │ Bytecode   │
│ (IDE/JDI)  │◀──────▶│              │◀──────▶│            │
└────────────┘        └──────────────┘        └────────────┘
        ▲
        │
   解析 SMAP
   (JSR-45)
```

## 步骤 1：Debugger 先解析 SMAP（而不是 JVM）

Debugger 会：

找到所有已加载（或即将加载）的 class

对每个 class：

读取 SourceDebugExtension

解析 SMAP

找出 DRL stratum

建立一个映射表：
(Java 行号) → (DRL 行号)
(DRL 行号)  → (Java 行号集合)

⚠️ 注意：
一个 DRL 行可能对应多个 Java 行（多个 class / 多个方法）。

## 步骤 2：把 DRL 断点“翻译”为 Java 行号断点
Debugger 查 SMAP 的 *L 段，例如：
*L
120#1,5:15

语义：

Java行	DRL行
120	15
121	16
122	17
123	18
124	19

👉 DRL 第 15 行 ↔ Java 第 120 行

如果有多个 class / 多段映射：

RulesA.class  → Java 120
InvokerB.class → Java 45

那 debugger 会得到一个集合：

DRL 15 → {(RulesA, line 120), (InvokerB, line 45)}

## 步骤 3：Debugger 向 JVM 设置“Java 行号断点”

Debugger 通过 JDWP / JDI 告诉 JVM：

“请在以下位置停住：
class = RulesA, line = 120
class = InvokerB, line = 45”

注意：

JVM 只接收：

class

method

Java 行号（或 bytecode offset）

JVM 完全不知道这是“DRL 断点”

## 步骤 4：JVM 如何真正停下来？

JVM 做的事非常简单： 执行字节码
根据 LineNumberTable： Java line 120 → bytecode offset 42
当 PC 到达 offset 42：
触发断点
暂停线程
通过 JDWP 通知 debugger

⚠️ 到这里为止，JVM 从未见过 SMAP 或 DRL。

## 步骤 5：Debugger 再用 SMAP“反向翻译”给你看

JVM 通知 debugger：

Hit breakpoint at:
class = RulesA
java line = 120


Debugger 再做一次映射：

Java line 120 → DRL line 15


于是 IDE 显示：

▶ order.drl:15


你看到的是 DRL，但 JVM 实际停在 Java 字节码。


```
[你点击 DRL:15 断点]
          │
          ▼
[Debugger 查 SMAP]
          │
          ▼
[DRL:15 → Java:(RulesA:120, InvokerB:45)]
          │
          ▼
[Debugger 向 JVM 设置 Java 行号断点]
          │
          ▼
[JVM 执行字节码 → 命中 Java 行号]
          │
          ▼
[JVM 通知 debugger]
          │
          ▼
[Debugger 用 SMAP 显示 DRL:15]

```

# 行号映射语法

JSR-45 行号映射的格式是：

InputStartLine # LineFileId , RepeatCount : OutputStartLine , OutputLineIncrement

语义：
对 n = 0 .. RepeatCount-1：
Input 行号：InputStartLine + n
映射到 Output 行号区间：OutputStartLine + n * OutputLineIncrement（持续一个区间）

⭐ RepeatCount 只对 Input 行（输入源行号）和 Output 行（输出源行号）同时“成对”起作用。
它并不单独作用于某一个文件，而是作用在 Input → Output 这一段“行号映射关系”的扩展上。
换句话说： RepeatCount 表示：这一条映射规则要重复多少次，每次都把 Input 行号 +1 映射到 Output 行号 +1（或按 Increment 增加）。

对于drl, input file就是drl文件，output file就是java文件。

因此，我下面讨论的几对几，左面是input file，也就是规则文件，右侧是output file, 也就是java文件。

## 一对一批量映射（batch one-to-one mapping）

对应你的语句：``120#1,5:15``

含义是：

Input file（rules.drl）第 120–124 行
映射到
Output file（Rules_12345.java）第 15–19 行

## 一对一映射（1 Input → 1 Output）
例如：100#1,1:20
用途：
一行 Java → 一行 DRL
一行 DSL → 一行 Java
普通表达式、普通语句

## 一对多映射（1 Input → 多 Output）
👉 一行 DSL 展开成多行（较多出现在 DSL → Java 的映射中）

关键：使用 OutputLineIncrement = 0

示例：

200#1,3:75,0
用途：

DRL 第 75 行包含多个子表达式或子节点

例如 composite constraint (a == 1 && b > 2 && c < 3)

生成了多行 Java，但全部源自同一 DRL 行， 示例中，java的200，201，202都对应drl的第75行。

## 多对一映射
多行drl规则代码对应一行java语句。
示例：
200#1,3:30,0
意思是规则文件1的第200、201，202行都对应java类的第30行。


## 跨文件映射（多 Input 文件 → 单一 Output 文件）

在 Drools 中，**Package 是编译单位，不是文件**。多个 DRL 文件可以声明同一个 package，它们的代码会被合并编译到同一组生成类中。


## 非线性映射（通过 OutputLineIncrement 实现）
👉 Output 行号递增不为 1，用于代码布局稀疏或非线性结构

示例：

140#1,3:250,7


展开：

Input	Output
140	250
141	257
142	264

用途：

语言结构展开存在“空洞”（如多个 switch case）

调试器显示的 Output 行可能不连续（但合法）

Drools exec-model 里不常用，但规范允许。

## 组合映射（典型真实场景）

现实语言（如 DRL）通常会混合各种映射段：

*L
100#1,1:10        # 一对一
120#1,3:15        # 多对多
150#1,5:20        # 大片段映射
200#1,3:30,0      # 多对一
250#2,2:35        # 跨文件


实际含义：

规则头

条件部分

then 部分

复杂表达式拆解

中间代码生成文件参与映射

这样的 SMAP 才是你最终为 Drools 生成的真实结构。


⭐ 永远都是 Input 行 ↔ Output 行 的“一一成对”映射

规范一点也没有允许：

一个 Input 映射到多个 Output（1→N）

多个 Input 映射到同一个 Output（N→1）

👉 它只允许：

一条 Input 行映射到一个 Output 行，但可以通过 RepeatCount 批量产生多对映射。

# smap header的第二行到底是什么？

The second line is the name of the generated file.

第二行是 **生成文件的名称**（不包含路径）。

# 是否存在一个class包含多个drl文件的代码的情况

## 答案：会, 就是跨文件映射。

在 Drools 中，**Package 是编译单位，不是文件**。多个 DRL 文件可以声明同一个 package，它们的代码会被合并编译到同一组生成类中。

## 实际场景示例

假设有以下三个 DRL 文件：

**order.drl**:
```drl
package com.example.rules

rule "Apply VIP Discount"
when
    $order : Order(customer.type == "VIP")
then
    $order.setDiscount(0.2);
end
```

**utils.drl**:
```drl
package com.example.rules  // 同一个 package!

function boolean isExpired(Order order) {
    return order.getCreateTime() < System.currentTimeMillis() - 86400000;
}
```

**promotion.drl**:
```drl
package com.example.rules  // 同一个 package!

rule "Free Shipping"
when
    $order : Order(amount > 100)
then
    $order.setShippingCost(0);
end
```

## 编译结果

这 3 个 DRL 文件会被编译成**同一组类**：

```
RulesXXXRuleMethods0.class
├─ rule_Apply_VIP_Discount()   ← 来自 order.drl
├─ rule_Free_Shipping()         ← 来自 promotion.drl
└─ function_isExpired()         ← 来自 utils.drl
```

**关键特征**
- 一个 `.class` 文件包含多个 DRL 文件的代码
- 方法来源于不同的 DRL 文件
- 需要 SMAP 区分每个方法的原始 DRL 文件

## SMAP 多文件映射

因此 SMAP **必须支持多个输入文件**：

```smap
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 0 order.drl           ← 输入文件 0 (默认文件)
src/main/resources/com/example/rules/order.drl
+ 1 utils.drl           ← 输入文件 1
src/main/resources/com/example/rules/utils.drl
+ 2 promotion.drl       ← 输入文件 2
src/main/resources/com/example/rules/promotion.drl
*L
10:50        ← order.drl 第 10 行 → Java 第 50 行 (默认文件，无需 #0)
15,3:55      ← order.drl 第 15-17 行 → Java 第 55-57 行
25#1:80      ← utils.drl (InputFileID=1) 第 25 行 → Java 第 80 行
30#1,2:85    ← utils.drl 第 30-31 行 → Java 第 85-86 行
12#2:100     ← promotion.drl (InputFileID=2) 第 12 行 → Java 第 100 行
*E
```

**SMAP 语法解释**：
- `*F` 节：列出所有**输入 DRL 文件**（InputFileID 0, 1, 2）
- `10:50`：默认文件 (InputFileID=0, order.drl) 的映射，无需写 `#0`
- `25#1:80`：显式指定 InputFileID=1 (utils.drl) 的映射
- `12#2:100`：显式指定 InputFileID=2 (promotion.drl) 的映射

## 关键要点

| 项目 | 说明 |
|------|------|
| **编译单位** | Drools 按 **package** 编译，不是按文件 |
| **代码合并** | 同一 package 的所有 DRL 文件代码会合并到一个 `PackageModel` |
| **类生成** | 一个 `PackageModel` 生成一组类（`RulesXXXRuleMethods0`, `RulesXXXRuleMethods1`, ...） |
| **多文件映射** | SMAP *F 节使用 InputFileID 区分不同的输入 DRL 文件 |
| **JSR-45 支持** | JSR-45 规范本身就是为了支持"多输入文件 → 单个输出类"的场景 |
| **Input FileID** | 输入文件 FileID 从 **0** 开始（0 为默认文件） |
| **一个 SMAP = 一个 .class** | 每个生成的 .class 文件有独立的 SMAP，*F 节只列出输入 DRL 文件 |

## 为什么需要这样设计？

1. **模块化**：将大型规则集拆分为多个文件便于管理
   - 订单相关规则 → `order.drl`
   - 促销相关规则 → `promotion.drl`
   - 公共工具函数 → `utils.drl`

2. **代码复用**：公共函数（utils.drl）可以被多个规则文件引用
   - `isExpired()` 函数可以在 order.drl 和 promotion.drl 中使用

3. **团队协作**：不同开发人员可以维护不同的 DRL 文件
   - 开发者 A 维护 order.drl
   - 开发者 B 维护 promotion.drl
   - 合并时按 package 组织，不会冲突

4. **命名空间隔离**：package 命名空间提供了逻辑隔离
   - `com.example.rules` 与 `com.example.utils` 是不同的 package
   - 生成不同的类文件组

## 与 JSP/Groovy 的对比

| 语言 | 编译单位 | 多文件场景 | SMAP 多文件支持 |
|------|---------|-----------|----------------|
| **JSP** | 单个 JSP 文件 | 通过 `<%@ include %>` 包含其他文件 | ✅ 支持（主 JSP + 包含的片段） |
| **Groovy** | 单个 Groovy 脚本 | 通过 `import` 引用其他类 | ✅ 支持（脚本 + 闭包外化类） |
| **DRL** | Package（非文件） | 同 package 的多个 DRL 文件自动合并 | ✅ 支持（必需，核心场景） |

## 调试体验

当用户在 IDE 中调试时：

1. **在 order.drl:10 打断点**：
   - IDE 解析 SMAP：DRL FileID=0, line 10 → Java line 50
   - JVM 在 Java line 50 对应的字节码停下
   - IDE 显示 `order.drl:10`

2. **单步进入 utils.drl 的函数**：
   - 执行到调用 `isExpired()` 的代码
   - IDE 解析 SMAP：DRL FileID=1, line 25 → Java line 80
   - IDE 自动打开 `utils.drl`，定位到第 25 行

3. **查看调用栈**：
   ```
   at order.drl:10 (rule_Apply_VIP_Discount)
   at utils.drl:25 (function_isExpired)
   ```
   调用栈显示的是 DRL 文件和行号，不是 Java 文件

这就是 JSR-45 多文件映射的威力：**调试器能够在多个 DRL 文件之间无缝切换，就像调试单一语言一样**。