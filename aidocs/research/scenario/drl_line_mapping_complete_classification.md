# DRL行号映射完整分类与实现指南

**文档日期**: 2025-12-11
**目的**: 重新分类DRL到Java的行号映射类型，并提供详细实现指南
**基于**: `jsp_groovy_drl_jsr45_comparison.md` 的深入分析

---

## 执行摘要

### 核心发现

原有的 `1:0`, `1:1`, `1:N` 三分类**不完整**，缺少了重要的 `0:N` 场景（框架注入代码）。

**新分类方案**采用**两个正交维度**：
- **维度1: 代码来源** - User/Framework/Synthetic
- **维度2: 映射基数** - 1:1/1:N/1:0/0:N/N:1

**实用分类（5类）**：
1. **M1 - Direct Mapping** (1:1用户代码)
2. **M2 - Expansion Mapping** (1:N用户代码)
3. **M3 - Framework Injection** (0:N框架代码) ⚠️ **最容易忽视**
4. **M4 - Synthetic Generation** (0:N合成代码)
5. **M5 - Non-Code Lines** (1:0注释/空行)

---

## 目录

- [1. 分类理论框架](#1-分类理论框架)
- [2. 完整映射类型矩阵](#2-完整映射类型矩阵)
- [3. 详细场景分析](#3-详细场景分析)
- [4. 实现设计](#4-实现设计)
- [5. 具体实现细节](#5-具体实现细节)
- [6. 测试验证](#6-测试验证)
- [7. 最佳实践](#7-最佳实践)

---

## 1. 分类理论框架

### 1.1 为什么需要两个维度？

**问题**: 单纯的数量比例分类（如1:1, 1:N）**无法表达代码来源**的本质差异。

**示例**:
- `$customer.setAge(18);` → 1行Java（用户代码，**应该映射**）
- `drools.getFactHandle($obj);` → 1行Java（框架代码，**不应该映射**）

两者都是"1:1"，但调试处理**完全不同**。

### 1.2 分类维度

#### **维度1：代码来源（Code Origin）**

| 类别 | 描述 | 调试可见性 | 示例 |
|------|------|-----------|------|
| 🟦 **User Code** | 用户在DRL中编写的业务逻辑 | ✅ **必须可见** | `$customer.setAge(18);` |
| 🟧 **Framework Code** | Drools框架注入的样板代码 | ❌ **应该隐藏** | `drools.getFactHandle($obj);` |
| 🟪 **Synthetic Code** | 编译器生成的辅助代码 | ❌ **应该隐藏** | Lambda类的`serialVersionUID` |

#### **维度2：映射基数（Mapping Cardinality）**

| 基数 | 描述 | DRL示例 | Java结果 |
|------|------|---------|----------|
| **1:1** | 一行DRL → 一行Java | `System.out.println("x");` | `System.out.println("x");` |
| **1:N** | 一行DRL → 多行Java | `modify($c) { setA(1), setB(2) }` | 3行setter调用 |
| **1:0** | DRL行存在但不生成代码 | `// 注释`, 空行 | （无对应Java代码） |
| **0:N** | 无DRL行但生成Java代码 | （无） | `getFactHandle()`, `update()` |
| **N:1** | 多行DRL → 一行Java | （理论，实际罕见） | 合并优化 |

---

## 2. 完整映射类型矩阵

### 2.1 类型矩阵表

| 类型 | 来源 | 基数 | 频率 | 调试策略 | 优先级 |
|------|------|------|------|---------|--------|
| **Type A** | User | 1:1 | 高 | ✅ 直接映射 | 🔴 P0 |
| **Type B** | User | 1:N | 中 | ✅ 多行→同一DRL行 | 🔴 P0 |
| **Type C** | User | 1:0 | 低 | ⚪ 跳过 | 🟢 P2 |
| **Type D** | Framework | 0:N | 高 | ❌ 标记synthetic | 🟡 P1 |
| **Type E** | Synthetic | 0:N | 中 | ❌ 标记synthetic | 🟡 P1 |
| **Type F** | User | N:1 | 极低 | ⚪ 忽略 | 🟢 P3 |

### 2.2 实用分类（推荐）

| 类别 | 名称 | 对应类型 | 描述 | 实现复杂度 |
|------|------|---------|------|-----------|
| **M1** | Direct Mapping | Type A | 1:1用户代码映射 | 低 |
| **M2** | Expansion Mapping | Type B | 1:N用户代码映射 | 中 |
| **M3** | Framework Injection | Type D | 0:N框架代码 | 高 ⚠️ |
| **M4** | Synthetic Generation | Type E | 0:N合成代码 | 中 |
| **M5** | Non-Code Lines | Type C | 1:0注释/空行 | 低 |

**注意**: Type F (N:1) 在实际中**极罕见**，可以忽略。

---

## 3. 详细场景分析

### 3.1 Type A / M1: Direct Mapping (1:1)

#### **场景描述**
用户编写的简单Java语句，直接拷贝到生成的Java代码中。

#### **DRL示例**
```drl
rule "ProcessOrder"
when
    $order: Order(status == "PENDING")
then
    System.out.println("Processing order: " + $order.getId());  // Line 42
    $order.setStatus("PROCESSING");                              // Line 43
    update($order);                                               // Line 44
end
```

#### **生成的Java代码**
```java
public class LambdaConsequenceXXX implements Block2<KnowledgeHelper, Order> {
    @Override
    public void execute(KnowledgeHelper drools, Order $order) {
        // Line 100
        System.out.println("Processing order: " + $order.getId());  // ← DRL:42

        // Line 101
        $order.setStatus("PROCESSING");  // ← DRL:43

        // ========== Framework Code (0:N) ==========
        // Line 102-105: update()的展开（见Type D）
    }
}
```

#### **SMAP映射**
```smap
42:100
43:101
```

#### **调试行为**
- 用户在DRL第42行设置断点 → 调试器在Java第100行停住
- 调试器显示：`order.drl:42`
- 可以单步执行，逐行进入第43行

#### **实现要点**
```java
public void writeSimpleStatement(Statement stmt, int drlLine) {
    // 1. 注册映射
    smapGen.addMapping(drlLine, currentJavaLine, 1);

    // 2. 生成代码
    out.println(stmt.toString());
    currentJavaLine++;
}
```

---

### 3.2 Type B / M2: Expansion Mapping (1:N)

#### **场景描述**
单个DRL语句展开为多行Java代码，所有Java行映射到**同一个DRL行**。

#### **典型场景**

##### **场景1: `modify()` 语句**

**DRL源码**:
```drl
rule "UpdateCustomer"
when
    $customer: Customer(age < 18)
then
    modify($customer) {                                          // Line 50
        setAge(18),
        setStatus("MINOR"),
        setDiscount(0.1)
    }
end
```

**生成的Java代码**:
```java
public void execute(KnowledgeHelper drools, Customer $customer) {
    // ========== Framework Code (Type D) ==========
    // Line 200
    InternalFactHandle __fh = drools.getFactHandle($customer);  // ← 0:N 框架代码

    // ========== User Code (Type B) ==========
    // Line 201
    $customer.setAge(18);                    // ← 映射到 DRL:50

    // Line 202
    $customer.setStatus("MINOR");            // ← 映射到 DRL:50

    // Line 203
    $customer.setDiscount(0.1);              // ← 映射到 DRL:50

    // ========== Framework Code (Type D) ==========
    // Line 204-207
    drools.update(
        __fh,
        org.drools.core.util.bitmask.AllSetButLastBitMask.get(),
        Customer.class
    );  // ← 0:N 框架代码
}
```

**SMAP映射**:
```smap
50:201,3  # DRL第50行映射到Java第201-203行（连续3行）
```

**调试行为**:
1. 用户在DRL第50行设置断点
2. 调试器在Java第201行停住（第一个setter）
3. 用户可以单步执行：201 → 202 → 203
4. 但调试器**始终显示** `order.drl:50`
5. 用户**看不到** 第200行的`getFactHandle()`，也看不到第204行的`update()`（被标记为synthetic）

##### **场景2: `insert()` 带复杂表达式**

**DRL源码**:
```drl
rule "CreateOrder"
when
    $customer: Customer()
then
    insert(new Order($customer.getId(), calculateTotal($customer.getCart())))  // Line 60
end
```

**生成的Java代码**:
```java
public void execute(KnowledgeHelper drools, Customer $customer) {
    // ========== Expansion (Type B) ==========
    // Line 300
    String __temp_id = $customer.getId();                  // ← 映射到 DRL:60

    // Line 301
    Cart __temp_cart = $customer.getCart();                // ← 映射到 DRL:60

    // Line 302
    double __temp_total = this.calculateTotal(__temp_cart);  // ← 映射到 DRL:60

    // Line 303
    Order __temp_order = new Order(__temp_id, __temp_total);  // ← 映射到 DRL:60

    // ========== Framework Code (Type D) ==========
    // Line 304
    drools.insert(__temp_order);  // ← 0:N 框架代码（可能也映射？见争议）
}
```

**SMAP映射**:
```smap
60:300,4  # DRL第60行映射到Java第300-303行（连续4行）
# 争议: drools.insert()是否应该映射？
```

**设计争议**: `drools.insert()` 应该映射还是标记为synthetic？

**选项1: 映射** (推荐)
- **理由**: 用户明确写了`insert()`，这是他们的意图
- **SMAP**: `60:300,5` （包括第304行）
- **调试**: 用户可以看到`insert()`的执行

**选项2: 不映射**
- **理由**: `drools.insert()`是框架API，不是纯用户代码
- **SMAP**: `60:300,4` （排除第304行）
- **调试**: 用户看不到`insert()`调用

**建议**: **选项1**，因为`insert()`是用户可见的DRL关键字，应该可调试。

#### **实现要点**

```java
public void writeModifyStatement(ModifyDescr modify, int drlLine) {
    // 1. Framework code: getFactHandle (Type D)
    smapGen.markSynthetic();
    out.println("InternalFactHandle __fh = drools.getFactHandle($" + modify.getVar() + ");");
    currentJavaLine++;

    // 2. User code: setters (Type B - 1:N映射)
    List<SetterCall> setters = modify.getSetters();
    int startLine = currentJavaLine;

    for (SetterCall setter : setters) {
        out.println("$" + modify.getVar() + "." + setter.getMethod() + "(" + setter.getValue() + ");");
        currentJavaLine++;
    }

    // 注册1:N映射（所有setter行映射到同一DRL行）
    smapGen.addMapping(drlLine, startLine, setters.size());

    // 3. Framework code: update (Type D)
    smapGen.markSynthetic();
    out.println("drools.update(__fh, mask, " + modify.getType() + ".class);");
    currentJavaLine++;
}
```

---

### 3.3 Type C / M5: Non-Code Lines (1:0)

#### **场景描述**
DRL中存在的行，但不生成任何Java代码。

#### **典型场景**

1. **注释**
   ```drl
   // Line 10: This is a business rule
   /* Line 11-13:
    * Multi-line comment
    */
   ```

2. **空行**
   ```drl
   // Line 20: 空行

   // Line 21: 另一个空行
   ```

3. **DRL元数据**（不生成代码）
   ```drl
   rule "MyRule"        // Line 30 - 可能映射到规则方法定义
       salience 10      // Line 31 - 不生成代码，只是元数据
       no-loop true     // Line 32 - 不生成代码
   when
   ```

#### **SMAP处理**
```smap
# 不出现在SMAP中，自然跳过
```

#### **实现要点**
```java
public void processRuleLine(String line, int drlLineNumber) {
    // 自动跳过空行和注释
    if (line.trim().isEmpty() || line.trim().startsWith("//")) {
        return;  // 不生成代码，不调用addMapping
    }

    // 跳过DRL元数据
    if (isRuleAttribute(line)) {
        // salience, no-loop等属性不生成代码
        return;
    }

    // 正常处理用户代码...
}
```

---

### 3.4 Type D / M3: Framework Injection (0:N) ⚠️ **最重要**

#### **场景描述**
编译器/框架注入的样板代码，用户**没有**在DRL中编写，但生成的Java代码中**必须存在**。

#### **为什么这是最容易忽视的？**

**反例**: 如果不标记为synthetic，会发生什么？

```drl
// DRL (Line 50)
modify($customer) { setAge(18) }
```

**错误的SMAP**（没有标记synthetic）:
```smap
50:200,4  # 错误：包括了框架代码
```

**调试体验（错误）**:
1. 用户在DRL第50行设置断点
2. 调试器在Java第200行停住：`InternalFactHandle __fh = drools.getFactHandle($customer);`
3. **用户困惑**: "我没写这行代码，为什么在这里停住？"
4. 用户单步执行，看到框架代码的细节
5. **用户更困惑**: "为什么我要调试Drools内部实现？"

**正确的SMAP**（标记synthetic）:
```smap
50:201,1  # 只映射setAge那一行
```

**调试体验（正确）**:
1. 用户在DRL第50行设置断点
2. 调试器**跳过**第200行的`getFactHandle()`
3. 调试器在Java第201行停住：`$customer.setAge(18);`
4. **用户清晰**: "这是我写的代码！"
5. 调试器**跳过**第202行的`update()`
6. 断点结束

#### **典型场景**

##### **场景1: `modify()` 的框架代码**

```java
// ========== Framework Code START (0:N) ==========
InternalFactHandle __fh = drools.getFactHandle($customer);
org.drools.core.util.bitmask.BitMask mask = org.drools.core.util.bitmask.AllSetButLastBitMask.get();
// ========== Framework Code END ==========

// ========== User Code (1:1 or 1:N) ==========
$customer.setAge(18);  // 用户代码
// ========== User Code END ==========

// ========== Framework Code START (0:N) ==========
drools.update(__fh, mask, Customer.class);
// ========== Framework Code END ==========
```

##### **场景2: 规则激活框架代码**

```java
public static Rule rule_MyRule() {
    // ========== Framework Code (0:N) ==========
    org.drools.model.Variable<Customer> var_$customer = D.declarationOf(Customer.class, "$customer");
    org.drools.model.Pattern<Customer> pattern_$customer = D.pattern(var_$customer);
    // ... 更多框架设置 ...

    // ========== User Code (可能映射) ==========
    return D.rule("MyRule")
        .consequence(D.on(var_$customer).execute(lambdaXXX));
}
```

##### **场景3: Lambda类的框架方法**

```java
public class LambdaConsequenceXXX implements Block2<KnowledgeHelper, Order> {
    // ========== Framework Code (0:N) ==========
    private static final long serialVersionUID = 1L;

    // ========== User Code ==========
    @Override
    public void execute(KnowledgeHelper drools, Order $order) {
        System.out.println("Processing...");  // 用户代码
    }

    // ========== Framework Code (0:N) ==========
    @Override
    public PredicateInformation predicateInformation() {
        return new PredicateInformation("MyRule", "order.drl");
    }
}
```

#### **识别规则**

**如何判断是框架代码？**

1. **来自Drools API**: `drools.*`, `org.drools.*`
2. **框架变量**: `__fh`, `__handle__`, `mask`
3. **样板代码**: `serialVersionUID`, `predicateInformation()`
4. **模式代码**: 在所有规则中都出现的相同逻辑

**代码级识别**:
```java
public boolean isFrameworkCode(Statement stmt) {
    String code = stmt.toString();

    // 1. Drools API调用
    if (code.contains("drools.getFactHandle") ||
        code.contains("drools.update") ||
        code.contains("drools.insert") && isInternalInsert(stmt)) {
        return true;
    }

    // 2. 框架变量声明
    if (code.matches(".*__(fh|handle|temp)__.*")) {
        return true;
    }

    // 3. 内部类型
    if (code.contains("InternalFactHandle") ||
        code.contains("BitMask") ||
        code.contains("AllSetButLastBitMask")) {
        return true;
    }

    return false;
}
```

#### **实现要点**

```java
public void writeModifyStatement(ModifyDescr modify, int drlLine) {
    // 1. Framework injection (Type D) - 标记为synthetic
    smapGen.markSynthetic();  // 关键！
    out.println("InternalFactHandle __fh = drools.getFactHandle($" + modify.getVar() + ");");
    currentJavaLine++;

    smapGen.markSynthetic();
    out.println("BitMask mask = AllSetButLastBitMask.get();");
    currentJavaLine++;

    // 2. User code (Type A/B) - 映射到DRL
    for (SetterCall setter : modify.getSetters()) {
        smapGen.addMapping(drlLine, currentJavaLine, 1);  // 用户代码
        out.println("$" + modify.getVar() + "." + setter.getMethod() + "(" + setter.getValue() + ");");
        currentJavaLine++;
    }

    // 3. Framework injection (Type D) - 标记为synthetic
    smapGen.markSynthetic();
    out.println("drools.update(__fh, mask, " + modify.getType() + ".class);");
    currentJavaLine++;
}
```

---

### 3.5 Type E / M4: Synthetic Generation (0:N)

#### **场景描述**
编译器自动生成的辅助代码，与用户逻辑无关。

#### **典型场景**

##### **场景1: Lambda类的样板字段/方法**

```java
public class LambdaConsequenceXXX implements Block2<KnowledgeHelper, Order> {
    // ========== Synthetic Code (Type E) ==========
    private static final long serialVersionUID = 1L;  // ← 自动生成

    // ========== User Code ==========
    @Override
    public void execute(KnowledgeHelper drools, Order $order) {
        System.out.println("Processing...");  // ← 用户代码
    }

    // ========== Synthetic Code (Type E) ==========
    @Override
    public PredicateInformation predicateInformation() {  // ← 自动生成
        return new PredicateInformation("MyRule", "order.drl");
    }

    // ========== Synthetic Code (Type E) ==========
    @Override
    public String toString() {  // ← 自动生成的调试方法
        return "LambdaConsequence[MyRule]";
    }
}
```

##### **场景2: 规则类的静态初始化**

```java
public class RulesXXX {
    // ========== Synthetic Code (Type E) ==========
    private static final Map<String, Rule> RULE_MAP = new HashMap<>();  // ← 自动生成

    static {  // ← 自动生成的静态初始化块
        RULE_MAP.put("MyRule", rule_MyRule());
        RULE_MAP.put("OtherRule", rule_OtherRule());
    }

    // ========== User Code (可能映射) ==========
    public static Rule rule_MyRule() {
        return D.rule("MyRule")...;
    }
}
```

##### **场景3: 优化生成的临时变量**

```java
// DRL: insert(new Order($customer.getId(), calculateTotal($customer.getCart())))

// 优化前（直接嵌套）
drools.insert(new Order($customer.getId(), this.calculateTotal($customer.getCart())));

// 优化后（提取临时变量 - Type E）
// ========== Synthetic Code ==========
String __opt_temp_0 = $customer.getId();                    // ← 编译器优化
Cart __opt_temp_1 = $customer.getCart();                    // ← 编译器优化
double __opt_temp_2 = this.calculateTotal(__opt_temp_1);    // ← 编译器优化

// ========== User Code ==========
Order __user_order = new Order(__opt_temp_0, __opt_temp_2);  // ← 用户逻辑
drools.insert(__user_order);                                  // ← 用户逻辑
```

**设计争议**: 优化生成的临时变量应该映射吗？

**选项1: 全部标记为synthetic** (推荐)
- **理由**: 用户没有明确写这些临时变量，是编译器优化
- **好处**: 调试时直接跳到`new Order()`，不看中间步骤

**选项2: 部分映射**
- **理由**: 临时变量体现了用户表达式的求值过程
- **好处**: 调试时可以看到每个子表达式的值
- **坏处**: 调试体验冗长

**建议**: **选项1**，优化生成的代码标记为synthetic。

#### **识别规则**

```java
public boolean isSyntheticCode(String code, ASTNode node) {
    // 1. 编译器生成的特殊字段
    if (code.contains("serialVersionUID")) return true;
    if (code.contains("predicateInformation")) return true;

    // 2. 自动生成的方法
    if (node instanceof MethodDeclaration) {
        MethodDeclaration method = (MethodDeclaration) node;
        if (method.getNameAsString().equals("toString") && isAutoGenerated(method)) {
            return true;
        }
    }

    // 3. 优化生成的临时变量
    if (code.matches(".*__opt_temp_\\d+.*")) return true;

    return false;
}
```

#### **实现要点**

```java
// 在Lambda类生成时
public void writeLambdaClass(LambdaDescr lambda, RuleContext context) {
    out.println("public class " + className + " implements Block2<KnowledgeHelper, " + type + "> {");

    // Synthetic field
    smapGen.markSynthetic();
    out.println("    private static final long serialVersionUID = 1L;");
    currentJavaLine++;

    // User method (execute)
    out.println("    @Override");
    out.println("    public void execute(KnowledgeHelper drools, " + type + " $obj) {");

    // User code inside execute - 这里才映射
    writeRHSStatements(lambda.getStatements(), context.getDrlStartLine());

    out.println("    }");

    // Synthetic method
    smapGen.markSynthetic();
    out.println("    @Override");
    out.println("    public PredicateInformation predicateInformation() {");
    // ...
}
```

---

### 3.6 Type F: N:1 Mapping (理论情况)

#### **场景描述**
多行DRL合并为一行Java代码（编译器优化）。

#### **为什么极罕见？**

**原因1: 破坏调试体验**
```drl
// DRL (Lines 20-22)
int a = 1;
int b = 2;
int c = 3;
```

**理论优化** (N:1):
```java
int a = 1, b = 2, c = 3;  // 一行Java代码
```

**问题**: 用户在DRL第21行设置断点，调试器停在哪里？
- 只能停在第20行（合并后的Java行）
- **用户困惑**: "我明明在第21行设置断点！"

**原因2: 语义复杂**
- Java允许 `int a = 1, b = 2;`，但这是**声明合并**
- DRL中 `$customer.setAge(18); $customer.setStatus("MINOR");` 是**两个语句**
- 合并为一行违反了语句边界

**原因3: 收益极小**
- 减少1-2行代码，但增加调试复杂度
- 不值得

#### **结论**
**Drools不应该做N:1优化**，可以在设计中**忽略这种情况**。

如果未来某个极端优化场景需要N:1映射：
- **SMAP策略**: 映射到**第一个DRL行**
- **调试体验**: 只能在第一行设置断点，其他行失效

---

## 4. 实现设计

### 4.1 核心数据结构

#### **LineMapping 类**

```java
public class LineMapping {
    private final int drlLine;        // DRL源文件行号
    private final int javaLine;       // Java生成文件起始行号
    private final int lineCount;      // 连续Java行数（用于1:N映射）
    private final LineType type;      // 代码类型

    public enum LineType {
        USER_CODE,      // 用户代码 (Type A, B)
        SYNTHETIC       // 合成/框架代码 (Type D, E)
    }

    public LineMapping(int drlLine, int javaLine, int lineCount, LineType type) {
        this.drlLine = drlLine;
        this.javaLine = javaLine;
        this.lineCount = lineCount;
        this.type = type;
    }

    // Getters...
}
```

#### **DroolsSmapGenerator 类**

```java
public class DroolsSmapGenerator {
    private final String drlFileName;
    private final List<LineMapping> mappings = new ArrayList<>();
    private int currentJavaLine = 1;  // 当前生成的Java行号

    public DroolsSmapGenerator(String drlFileName) {
        this.drlFileName = drlFileName;
    }

    /**
     * 添加用户代码映射 (Type A, B)
     *
     * @param drlLine DRL行号
     * @param javaLine Java起始行号
     * @param lineCount 连续Java行数（1:1时为1，1:N时为N）
     */
    public void addMapping(int drlLine, int javaLine, int lineCount) {
        mappings.add(new LineMapping(drlLine, javaLine, lineCount, LineType.USER_CODE));
    }

    /**
     * 标记当前Java行为synthetic (Type D, E)
     * 该行不会出现在SMAP中
     */
    public void markSynthetic() {
        // 不添加到mappings，或者添加特殊标记
        // 这里选择不添加，让SMAP生成时跳过
        currentJavaLine++;
    }

    /**
     * 标记接下来的N行为synthetic
     */
    public void markSyntheticLines(int count) {
        currentJavaLine += count;
    }

    /**
     * 生成SMAP字符串
     */
    public String generateSMAP() {
        StringBuilder sb = new StringBuilder();

        // SMAP header
        sb.append("SMAP\n");
        sb.append(drlFileName).append("\n");
        sb.append("DRL\n");
        sb.append("*S DRL\n");

        // File section
        sb.append("*F\n");
        sb.append("+ 0 ").append(drlFileName).append("\n");
        sb.append(drlFileName).append("\n");

        // Line mapping section
        sb.append("*L\n");

        for (LineMapping mapping : mappings) {
            if (mapping.getType() == LineType.SYNTHETIC) {
                continue;  // 跳过synthetic行
            }

            if (mapping.getLineCount() == 1) {
                // 1:1 映射: "DRL行:Java行"
                sb.append(mapping.getDrlLine())
                  .append(":")
                  .append(mapping.getJavaLine())
                  .append("\n");
            } else {
                // 1:N 映射: "DRL行,连续行数:Java起始行"
                sb.append(mapping.getDrlLine())
                  .append(",")
                  .append(mapping.getLineCount())
                  .append(":")
                  .append(mapping.getJavaLine())
                  .append("\n");
            }
        }

        // SMAP footer
        sb.append("*E\n");

        return sb.toString();
    }

    /**
     * 获取当前Java行号（用于同步追踪）
     */
    public int getCurrentJavaLine() {
        return currentJavaLine;
    }

    /**
     * 手动推进Java行号（用于外部代码生成）
     */
    public void advanceJavaLine(int count) {
        currentJavaLine += count;
    }
}
```

### 4.2 代码生成集成

#### **RHSWriter 类** (RHS语句生成器)

```java
public class RHSWriter {
    private final DroolsSmapGenerator smapGen;
    private final PrintWriter out;
    private int currentJavaLine = 1;

    public RHSWriter(String drlFileName, PrintWriter out) {
        this.smapGen = new DroolsSmapGenerator(drlFileName);
        this.out = out;
    }

    /**
     * 写入RHS语句列表
     */
    public void writeRHSStatements(List<Statement> statements, int rhsStartLine) {
        for (int i = 0; i < statements.size(); i++) {
            Statement stmt = statements.get(i);
            int stmtDrlLine = rhsStartLine + i;  // 假设每条语句占一行

            if (isModifyStatement(stmt)) {
                writeModifyStatement(stmt, stmtDrlLine);
            } else if (isInsertStatement(stmt)) {
                writeInsertStatement(stmt, stmtDrlLine);
            } else if (isUpdateStatement(stmt)) {
                writeUpdateStatement(stmt, stmtDrlLine);
            } else {
                writeSimpleStatement(stmt, stmtDrlLine);
            }
        }
    }

    /**
     * Type A / M1: 简单语句 (1:1)
     */
    private void writeSimpleStatement(Statement stmt, int drlLine) {
        // 1. 注册映射
        smapGen.addMapping(drlLine, currentJavaLine, 1);

        // 2. 生成代码
        out.println(stmt.toString());
        currentJavaLine++;
    }

    /**
     * Type B / M2: modify语句 (1:N + 0:N框架代码)
     */
    private void writeModifyStatement(Statement modifyStmt, int drlLine) {
        ModifyDescr modify = parseModify(modifyStmt);

        // ========== Type D: Framework Code (0:N) ==========
        smapGen.markSynthetic();
        out.println("InternalFactHandle __fh = drools.getFactHandle($" + modify.getVar() + ");");
        currentJavaLine++;

        smapGen.markSynthetic();
        out.println("BitMask __mask = AllSetButLastBitMask.get();");
        currentJavaLine++;

        // ========== Type B: User Code (1:N) ==========
        List<SetterCall> setters = modify.getSetters();
        int userCodeStartLine = currentJavaLine;

        for (SetterCall setter : setters) {
            out.println("$" + modify.getVar() + "." + setter.getMethod() + "(" + setter.getValue() + ");");
            currentJavaLine++;
        }

        // 注册1:N映射（所有setter行映射到同一DRL行）
        smapGen.addMapping(drlLine, userCodeStartLine, setters.size());

        // ========== Type D: Framework Code (0:N) ==========
        smapGen.markSynthetic();
        out.println("drools.update(__fh, __mask, " + modify.getType() + ".class);");
        currentJavaLine++;
    }

    /**
     * Type B / M2: insert语句 (1:N)
     */
    private void writeInsertStatement(Statement insertStmt, int drlLine) {
        InsertDescr insert = parseInsert(insertStmt);

        // 提取复杂表达式的临时变量
        List<TempVar> tempVars = extractTempVars(insert.getExpression());
        int userCodeStartLine = currentJavaLine;
        int userCodeLineCount = 0;

        // 临时变量声明（是否synthetic？见设计争议）
        for (TempVar tempVar : tempVars) {
            // 选项1: 映射为用户代码（推荐）
            out.println(tempVar.getType() + " " + tempVar.getName() + " = " + tempVar.getInit() + ";");
            currentJavaLine++;
            userCodeLineCount++;
        }

        // 对象构造
        out.println(insert.getType() + " __obj = " + insert.getConstructor() + ";");
        currentJavaLine++;
        userCodeLineCount++;

        // insert调用（映射还是synthetic？见设计争议）
        // 选项1: 映射（推荐）
        out.println("drools.insert(__obj);");
        currentJavaLine++;
        userCodeLineCount++;

        // 注册1:N映射
        smapGen.addMapping(drlLine, userCodeStartLine, userCodeLineCount);
    }

    /**
     * 获取SMAP数据
     */
    public String getSMAP() {
        return smapGen.generateSMAP();
    }
}
```

#### **Lambda类生成集成**

```java
public class LambdaClassWriter {
    private final DroolsSmapGenerator smapGen;

    public CreatedClass createLambdaClass(LambdaExpr lambda, RuleContext context) {
        String drlFile = context.getRuleDescr().getResource().getSourcePath();
        int rhsStartLine = context.getRuleDescr().getConsequence().getLine();

        // 创建SMAP生成器
        smapGen = new DroolsSmapGenerator(drlFile);

        StringBuilder classCode = new StringBuilder();
        int currentJavaLine = 1;

        // Class declaration
        classCode.append("public class ").append(className)
                 .append(" implements Block2<KnowledgeHelper, ").append(type).append("> {\n");
        currentJavaLine++;

        // ========== Type E: Synthetic field ==========
        smapGen.markSynthetic();
        classCode.append("    private static final long serialVersionUID = 1L;\n");
        currentJavaLine++;

        // Execute method declaration
        classCode.append("    @Override\n");
        currentJavaLine++;
        classCode.append("    public void execute(KnowledgeHelper drools, ").append(type).append(" $obj) {\n");
        currentJavaLine++;

        // ========== User Code: RHS statements ==========
        RHSWriter rhsWriter = new RHSWriter(drlFile, new PrintWriter(classCode));
        rhsWriter.writeRHSStatements(lambda.getBody().getStatements(), rhsStartLine);

        classCode.append("    }\n");
        currentJavaLine++;

        // ========== Type E: Synthetic method ==========
        smapGen.markSynthetic();
        classCode.append("    @Override\n");
        currentJavaLine++;
        classCode.append("    public PredicateInformation predicateInformation() {\n");
        currentJavaLine++;
        classCode.append("        return new PredicateInformation(\"")
                 .append(ruleName).append("\", \"")
                 .append(drlFile).append("\");\n");
        currentJavaLine++;
        classCode.append("    }\n");
        currentJavaLine++;

        classCode.append("}\n");

        // 创建Lambda类
        CreatedClass lambdaClass = new CreatedClass(className, classCode.toString());

        // ✅ 关键: 附加SMAP数据
        lambdaClass.setSmapData(smapGen.generateSMAP());

        return lambdaClass;
    }
}
```

### 4.3 SMAP嵌入到字节码

#### **JavaParserCompiler 集成**

```java
public class JavaParserCompiler {

    public static Map<String, Class<?>> compileAll(
            CanonicalKieModule kieModule,
            ClassLoader classLoader,
            List<GeneratedClassWithPackage> classes) {

        // 1. 现有的编译逻辑
        Map<String, byte[]> bytecodes = compileToJavac(classes);

        // 2. ✅ 新增: 嵌入SMAP
        for (GeneratedClassWithPackage gcwp : classes) {
            String smap = gcwp.getSmapData();
            if (smap != null && !smap.isEmpty()) {
                String className = gcwp.getPackageName() + "." + gcwp.getClassName();
                byte[] originalBytecode = bytecodes.get(className);

                // 使用ASM嵌入SMAP
                byte[] smapBytecode = embedSMAP(originalBytecode, smap, gcwp.getSourceFileName());
                bytecodes.put(className, smapBytecode);
            }
        }

        // 3. 加载类
        return loadClasses(bytecodes, classLoader);
    }

    /**
     * 使用ASM在字节码中嵌入SMAP
     */
    private static byte[] embedSMAP(byte[] originalBytecode, String smap, String sourceFileName) {
        ClassReader cr = new ClassReader(originalBytecode);
        ClassWriter cw = new ClassWriter(cr, 0);

        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public void visitSource(String source, String debug) {
                // 嵌入SMAP到SourceDebugExtension属性
                super.visitSource(sourceFileName, smap);
            }
        };

        cr.accept(cv, 0);
        return cw.toByteArray();
    }
}
```

#### **GeneratedClassWithPackage 扩展**

```java
public class GeneratedClassWithPackage {
    private final String packageName;
    private final String className;
    private final String sourceCode;

    // ✅ 新增字段
    private String smapData;           // SMAP字符串
    private String sourceFileName;     // DRL源文件名（用于SourceFile属性）

    public GeneratedClassWithPackage(String packageName, String className, String sourceCode) {
        this.packageName = packageName;
        this.className = className;
        this.sourceCode = sourceCode;
    }

    // ✅ 新增方法
    public void setSmapData(String smapData) {
        this.smapData = smapData;
    }

    public String getSmapData() {
        return smapData;
    }

    public void setSourceFileName(String sourceFileName) {
        this.sourceFileName = sourceFileName;
    }

    public String getSourceFileName() {
        return sourceFileName != null ? sourceFileName : className + ".java";
    }
}
```

---

## 5. 具体实现细节

### 5.1 Phase 1: 基础设施扩展

#### **目标**
建立行号传递机制，从`PackageDescr`到代码生成阶段。

#### **任务清单**

**Task 1.1: 扩展 PredicateInformation**

**位置**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/domain/org/drools/modelcompiler/constraints/LambdaConstraint.java`

**修改**:
```java
public class PredicateInformation {
    // 现有字段
    private final String stringConstraint;
    private final Set<RuleDef> ruleDefs;

    // ✅ 新增字段
    private final int drlStartLine;      // DRL起始行号
    private final int drlEndLine;        // DRL结束行号
    private final CodeBlockType type;    // 代码块类型

    public enum CodeBlockType {
        LHS_CONSTRAINT,   // LHS约束（现有用途）
        RHS_BLOCK,        // RHS块（新增）
        FUNCTION_BODY     // 函数体（新增）
    }

    // ✅ 新增构造函数
    public PredicateInformation(
            String stringConstraint,
            Set<RuleDef> ruleDefs,
            int drlStartLine,
            int drlEndLine,
            CodeBlockType type) {
        this.stringConstraint = stringConstraint;
        this.ruleDefs = ruleDefs;
        this.drlStartLine = drlStartLine;
        this.drlEndLine = drlEndLine;
        this.type = type;
    }

    // Getters...
    public int getDrlStartLine() { return drlStartLine; }
    public int getDrlEndLine() { return drlEndLine; }
    public CodeBlockType getType() { return type; }
}
```

**Task 1.2: 扩展 PackageModel**

**位置**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModel.java`

**修改**:
```java
public class PackageModel {
    // 现有字段: LHS约束映射
    private final Map<String, PredicateInformation> allConstraintsMap = new HashMap<>();

    // ✅ 新增字段: RHS映射
    private final Map<String, PredicateInformation> rhsInfoMap = new HashMap<>();

    // ✅ 新增字段: 函数映射
    private final Map<String, PredicateInformation> functionInfoMap = new HashMap<>();

    // ✅ 新增方法: 注册RHS信息
    public void registerRHSInfo(String ruleName, PredicateInformation info) {
        if (info.getType() != CodeBlockType.RHS_BLOCK) {
            throw new IllegalArgumentException("Expected RHS_BLOCK type");
        }
        rhsInfoMap.put(ruleName, info);
    }

    // ✅ 新增方法: 获取RHS信息
    public PredicateInformation getRHSInfo(String ruleName) {
        return rhsInfoMap.get(ruleName);
    }

    // ✅ 新增方法: 注册函数信息
    public void registerFunctionInfo(String functionName, PredicateInformation info) {
        if (info.getType() != CodeBlockType.FUNCTION_BODY) {
            throw new IllegalArgumentException("Expected FUNCTION_BODY type");
        }
        functionInfoMap.put(functionName, info);
    }

    // ✅ 新增方法: 获取函数信息
    public PredicateInformation getFunctionInfo(String functionName) {
        return functionInfoMap.get(functionName);
    }
}
```

**Task 1.3: 在 ModelGenerator 中传递行号**

**位置**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/ModelGenerator.java`

**修改**:
```java
public class ModelGenerator {

    public void processRule(RuleDescr descr, PackageModel packageModel) {
        // 提取DRL元信息
        String ruleName = descr.getName();
        String drlFile = descr.getResource().getSourcePath();
        int ruleStartLine = descr.getLine();
        int rhsStartLine = descr.getConsequence().getLine();
        int rhsEndLine = descr.getConsequence().getEndLine();

        // ✅ 创建RHS映射信息
        PredicateInformation rhsInfo = new PredicateInformation(
            descr.getConsequence().toString(),  // RHS文本
            Set.of(new PredicateInformation.RuleDef(drlFile, ruleName)),
            rhsStartLine,
            rhsEndLine,
            PredicateInformation.CodeBlockType.RHS_BLOCK
        );

        // ✅ 注册到PackageModel
        packageModel.registerRHSInfo(ruleName, rhsInfo);

        // 现有的Canonical Model生成逻辑...
    }

    public void processFunction(FunctionDescr descr, PackageModel packageModel) {
        String functionName = descr.getName();
        String drlFile = descr.getResource().getSourcePath();
        int funcStartLine = descr.getLine();
        int funcEndLine = funcStartLine + countLines(descr.getBody());

        // ✅ 创建函数映射信息
        PredicateInformation funcInfo = new PredicateInformation(
            descr.getBody(),
            Set.of(new PredicateInformation.RuleDef(drlFile, functionName)),
            funcStartLine,
            funcEndLine,
            PredicateInformation.CodeBlockType.FUNCTION_BODY
        );

        // ✅ 注册到PackageModel
        packageModel.registerFunctionInfo(functionName, funcInfo);
    }

    private int countLines(String text) {
        return text.split("\n").length;
    }
}
```

**验证**:
```java
@Test
public void testRHSInfoPropagation() {
    String drl = """
        rule "TestRule"
        when
            $p: Person(age > 18)
        then
            System.out.println("Adult");
        end
        """;

    KieBuilder kieBuilder = KieServices.Factory.get().newKieBuilder(drl);
    PackageModel packageModel = extractPackageModel(kieBuilder);

    PredicateInformation rhsInfo = packageModel.getRHSInfo("TestRule");
    assertNotNull(rhsInfo);
    assertTrue(rhsInfo.getDrlStartLine() > 0);
    assertEquals(CodeBlockType.RHS_BLOCK, rhsInfo.getType());
}
```

---

### 5.2 Phase 2: DroolsSmapGenerator实现

#### **目标**
创建SMAP生成器，支持用户代码映射和synthetic标记。

#### **完整实现** (已在4.1节提供)

**测试**:
```java
@Test
public void testSmapGeneration_SimpleMapping() {
    DroolsSmapGenerator smap = new DroolsSmapGenerator("test.drl");

    // 模拟: DRL第10行 → Java第50行 (1:1)
    smap.addMapping(10, 50, 1);

    String result = smap.generateSMAP();

    assertTrue(result.contains("SMAP"));
    assertTrue(result.contains("test.drl"));
    assertTrue(result.contains("10:50"));
}

@Test
public void testSmapGeneration_ExpansionMapping() {
    DroolsSmapGenerator smap = new DroolsSmapGenerator("test.drl");

    // 模拟: DRL第20行 → Java第100-102行 (1:3)
    smap.addMapping(20, 100, 3);

    String result = smap.generateSMAP();

    assertTrue(result.contains("20,3:100"));  // 1:N格式
}

@Test
public void testSmapGeneration_SyntheticLines() {
    DroolsSmapGenerator smap = new DroolsSmapGenerator("test.drl");

    // 模拟: modify语句
    // Line 200: getFactHandle (synthetic)
    smap.markSynthetic();

    // Line 201: setAge (user code)
    smap.addMapping(50, 201, 1);

    // Line 202: update (synthetic)
    smap.markSynthetic();

    String result = smap.generateSMAP();

    // 只有用户代码行出现在SMAP中
    assertTrue(result.contains("50:201"));
    assertFalse(result.contains(":200"));  // synthetic行不出现
    assertFalse(result.contains(":202"));
}
```

---

### 5.3 Phase 3: 规则级SMAP集成

#### **目标**
在`PackageModelWriter`中集成SMAP生成，为整个规则方法生成映射。

#### **Task 3.1: PackageModelWriter修改**

**位置**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/PackageModelWriter.java`

**修改**:
```java
public class PackageModelWriter {
    private final PackageModel packageModel;
    private DroolsSmapGenerator smapGen;

    public GeneratedClassWithPackage writeRule(Rule rule) {
        String ruleName = rule.getName();

        // ✅ 获取DRL信息
        PredicateInformation rhsInfo = packageModel.getRHSInfo(ruleName);
        if (rhsInfo == null) {
            // 降级: 没有行号信息，使用传统方式
            return writeRuleWithoutSMAP(rule);
        }

        String drlFile = rhsInfo.getRuleDefs().iterator().next().getFileName();
        int rhsStartLine = rhsInfo.getDrlStartLine();

        // ✅ 创建SMAP生成器
        smapGen = new DroolsSmapGenerator(drlFile);

        // 生成规则方法
        StringBuilder code = new StringBuilder();
        int javaLineStart = 1;  // 假设从第1行开始

        code.append("public static Rule rule_").append(rule.getName()).append("() {\n");
        javaLineStart++;

        // 规则定义代码...
        code.append("    return D.rule(\"").append(rule.getName()).append("\")\n");
        javaLineStart++;

        // ...更多代码生成...

        int javaLineEnd = javaLineStart + 10;  // 假设规则方法占10行

        // ✅ 注册映射: RHS整体 → 规则方法
        smapGen.addMapping(rhsStartLine, javaLineStart, javaLineEnd - javaLineStart);

        // ✅ 创建带SMAP的类
        GeneratedClassWithPackage gcwp = new GeneratedClassWithPackage(
            packageModel.getPackageName(),
            "Rules" + packageModel.getName(),
            code.toString()
        );

        gcwp.setSmapData(smapGen.generateSMAP());
        gcwp.setSourceFileName(drlFile);

        return gcwp;
    }
}
```

**Task 3.2: JavaParserCompiler集成SMAP嵌入**

**位置**: `drools-model-compiler/src/main/java/org/drools/modelcompiler/builder/JavaParserCompiler.java`

**修改** (已在4.3节提供)

**验证**:
```java
@Test
public void testRuleLevelSMAP() throws Exception {
    String drl = """
        rule "TestRule"
        when
            $p: Person(age > 18)
        then
            System.out.println("Adult");
        end
        """;

    KieBuilder kieBuilder = KieServices.Factory.get().newKieBuilder(drl);
    KieModule kieModule = kieBuilder.getKieModule();

    // 获取编译后的类
    Class<?> rulesClass = kieModule.getClass("org.example.RulesTestRule");

    // 验证SMAP存在
    String smap = extractSMAP(rulesClass);
    assertNotNull(smap);
    assertTrue(smap.contains("SMAP"));
    assertTrue(smap.contains("DRL"));
}

private String extractSMAP(Class<?> clazz) throws Exception {
    InputStream is = clazz.getResourceAsStream("/" + clazz.getName().replace('.', '/') + ".class");
    ClassReader cr = new ClassReader(is);

    String[] smap = new String[1];
    cr.accept(new ClassVisitor(Opcodes.ASM9) {
        @Override
        public void visitSource(String source, String debug) {
            smap[0] = debug;  // debug字段包含SMAP
        }
    }, 0);

    return smap[0];
}
```

---

### 5.4 Phase 4: 语句级SMAP (RHS)

#### **目标**
实现RHS内部每条语句的单独映射，包括`modify`, `insert`等复杂语句。

#### **Task 4.1: RHS语句解析**

**新增类**: `RHSStatementParser.java`

```java
public class RHSStatementParser {

    /**
     * 解析RHS为语句列表，附带DRL行号
     */
    public static List<StatementInfo> parseStatements(String rhsCode, int rhsStartLine) {
        // 使用JavaParser解析
        BlockStmt block = StaticJavaParser.parseBlock("{" + rhsCode + "}");

        List<StatementInfo> result = new ArrayList<>();
        int currentLine = rhsStartLine;

        for (Statement stmt : block.getStatements()) {
            StatementType type = determineStatementType(stmt);

            result.add(new StatementInfo(
                stmt.toString(),
                currentLine,
                type,
                stmt  // 保留AST节点
            ));

            // 简单假设: 每条语句占一行
            // 实际应该从AST中获取行信息
            currentLine++;
        }

        return result;
    }

    /**
     * 判断语句类型
     */
    private static StatementType determineStatementType(Statement stmt) {
        if (!stmt.isExpressionStmt()) {
            return StatementType.SIMPLE;
        }

        Expression expr = stmt.asExpressionStmt().getExpression();

        if (!expr.isMethodCallExpr()) {
            return StatementType.SIMPLE;
        }

        MethodCallExpr methodCall = expr.asMethodCallExpr();
        String methodName = methodCall.getNameAsString();

        switch (methodName) {
            case "modify":
                return StatementType.MODIFY;
            case "insert":
                return StatementType.INSERT;
            case "update":
                return StatementType.UPDATE;
            case "delete":
            case "retract":
                return StatementType.DELETE;
            default:
                return StatementType.SIMPLE;
        }
    }

    /**
     * 语句信息
     */
    public static class StatementInfo {
        public final String code;
        public final int drlLine;
        public final StatementType type;
        public final Statement astNode;

        public StatementInfo(String code, int drlLine, StatementType type, Statement astNode) {
            this.code = code;
            this.drlLine = drlLine;
            this.type = type;
            this.astNode = astNode;
        }
    }

    /**
     * 语句类型
     */
    public enum StatementType {
        SIMPLE,    // 普通Java语句
        MODIFY,    // modify($obj) { ... }
        INSERT,    // insert(...)
        UPDATE,    // update($obj)
        DELETE     // delete($obj) / retract($obj)
    }
}
```

**Task 4.2: modify语句特殊处理**

**新增类**: `ModifyStatementWriter.java`

```java
public class ModifyStatementWriter {
    private final DroolsSmapGenerator smapGen;
    private final PrintWriter out;

    /**
     * 写入modify语句，区分框架代码和用户代码
     */
    public void writeModify(StatementInfo modifyStmt, int currentJavaLine) {
        // 解析modify语法
        ModifyDescr modify = parseModifyExpression(modifyStmt.astNode);

        // ========== Type D: Framework Code ==========
        smapGen.markSynthetic();
        out.println("InternalFactHandle __fh = drools.getFactHandle($" + modify.getVar() + ");");
        currentJavaLine++;

        smapGen.markSynthetic();
        out.println("BitMask __mask = AllSetButLastBitMask.get();");
        currentJavaLine++;

        // ========== Type B: User Code (1:N) ==========
        List<SetterCall> setters = modify.getSetters();
        int userCodeStartLine = currentJavaLine;

        for (SetterCall setter : setters) {
            out.println("$" + modify.getVar() + "." + setter.getMethod() + "(" + setter.getValue() + ");");
            currentJavaLine++;
        }

        // 注册1:N映射
        smapGen.addMapping(modifyStmt.drlLine, userCodeStartLine, setters.size());

        // ========== Type D: Framework Code ==========
        smapGen.markSynthetic();
        out.println("drools.update(__fh, __mask, " + modify.getType() + ".class);");
        currentJavaLine++;
    }

    /**
     * 解析modify表达式
     */
    private ModifyDescr parseModifyExpression(Statement stmt) {
        // 解析: modify($customer) { setAge(18), setStatus("MINOR") }
        // 返回: ModifyDescr{var="customer", setters=[...]}

        // 实现细节省略...
        return new ModifyDescr(...);
    }

    /**
     * modify语句描述
     */
    public static class ModifyDescr {
        private final String var;              // 被修改的变量名
        private final String type;             // 变量类型
        private final List<SetterCall> setters; // setter调用列表

        // 构造函数和getters...
    }

    /**
     * setter调用描述
     */
    public static class SetterCall {
        private final String method;   // setter方法名
        private final String value;    // 参数值

        // 构造函数和getters...
    }
}
```

**Task 4.3: 在Consequence中集成**

**位置**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/consequence/Consequence.java`

**修改**:
```java
public class Consequence {
    private final RuleContext context;
    private DroolsSmapGenerator smapGen;

    public MethodCallExpr executeCall() {
        // ✅ 获取DRL信息
        PredicateInformation rhsInfo = context.getPackageModel().getRHSInfo(context.getRuleName());
        String drlFile = rhsInfo.getRuleDefs().iterator().next().getFileName();
        int rhsStartLine = rhsInfo.getDrlStartLine();

        // ✅ 解析RHS为语句
        List<RHSStatementParser.StatementInfo> statements =
            RHSStatementParser.parseStatements(consequence, rhsStartLine);

        // ✅ 生成代码 + 映射
        smapGen = new DroolsSmapGenerator(drlFile);
        int currentJavaLine = 1;

        for (RHSStatementParser.StatementInfo stmt : statements) {
            switch (stmt.type) {
                case MODIFY:
                    ModifyStatementWriter modifyWriter = new ModifyStatementWriter(smapGen, out);
                    modifyWriter.writeModify(stmt, currentJavaLine);
                    currentJavaLine = smapGen.getCurrentJavaLine();
                    break;

                case INSERT:
                    // 类似处理...
                    break;

                case SIMPLE:
                    smapGen.addMapping(stmt.drlLine, currentJavaLine, 1);
                    out.println(stmt.code);
                    currentJavaLine++;
                    break;
            }
        }

        // ✅ 保存SMAP到Lambda类
        lambdaClass.setSmapData(smapGen.generateSMAP());

        // 现有的executeCall逻辑...
    }
}
```

**验证**:
```java
@Test
public void testStatementLevelSMAP_Modify() {
    String drl = """
        rule "UpdateCustomer"
        when
            $c: Customer(age < 18)
        then
            modify($c) { setAge(18), setStatus("MINOR") }
        end
        """;

    KieBuilder kieBuilder = KieServices.Factory.get().newKieBuilder(drl);
    Class<?> lambdaClass = extractLambdaClass(kieBuilder, "UpdateCustomer");

    String smap = extractSMAP(lambdaClass);

    // 验证: modify语句的两个setter都映射到同一DRL行
    // 假设DRL第5行是modify语句
    assertTrue(smap.matches(".*5:\\d+,2.*"));  // 1:2映射

    // 验证: framework代码不在SMAP中
    String lambdaSource = decompile(lambdaClass);
    assertTrue(lambdaSource.contains("getFactHandle"));  // 代码存在
    // 但SMAP中不包含getFactHandle那一行
}
```

---

### 5.5 Phase 5: Lambda外化的SMAP

#### **目标**
为外化的Lambda类生成独立SMAP。

#### **Task 5.1: 扩展CreatedClass**

**位置**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/DrlxParseUtil.java` (或新建类)

**修改**:
```java
public class CreatedClass {
    // 现有字段
    private final String className;
    private final String methodName;
    private final String exprId;

    // ✅ 新增字段: DRL上下文
    private String drlFileName;
    private int drlStartLine;
    private int drlEndLine;

    // ✅ 新增字段: SMAP数据
    private String smapData;

    public CreatedClass(String className, String methodName, String exprId) {
        this.className = className;
        this.methodName = methodName;
        this.exprId = exprId;
    }

    // ✅ 新增方法
    public void setDrlContext(String drlFile, int startLine, int endLine) {
        this.drlFileName = drlFile;
        this.drlStartLine = startLine;
        this.drlEndLine = endLine;
    }

    public void setSmapData(String smap) {
        this.smapData = smap;
    }

    public String getSmapData() {
        return smapData;
    }

    // Getters...
}
```

**Task 5.2: 在ExecModelLambdaPostProcessor中生成SMAP**

**位置**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/ExecModelLambdaPostProcessor.java`

**修改**:
```java
public class ExecModelLambdaPostProcessor {

    public CreatedClass processLambda(LambdaExpr lambda, RuleContext context) {
        // 现有的Lambda外化逻辑...
        CreatedClass lambdaClass = new CreatedClass(className, "execute", exprId);

        // ✅ 设置DRL上下文
        RuleDescr ruleDescr = context.getRuleDescr();
        lambdaClass.setDrlContext(
            ruleDescr.getResource().getSourcePath(),
            ruleDescr.getConsequence().getLine(),
            ruleDescr.getConsequence().getEndLine()
        );

        // ✅ 生成Lambda类代码 + SMAP
        String lambdaCode = generateLambdaClass(lambda, context, lambdaClass);
        lambdaClass.setSourceCode(lambdaCode);

        return lambdaClass;
    }

    private String generateLambdaClass(LambdaExpr lambda, RuleContext context, CreatedClass lambdaClass) {
        DroolsSmapGenerator smapGen = new DroolsSmapGenerator(lambdaClass.getDrlFileName());
        StringBuilder code = new StringBuilder();
        int currentJavaLine = 1;

        // Class declaration
        code.append("public class ").append(lambdaClass.getClassName())
            .append(" implements Block2<KnowledgeHelper, ").append(type).append("> {\n");
        currentJavaLine++;

        // ========== Synthetic field ==========
        smapGen.markSynthetic();
        code.append("    private static final long serialVersionUID = 1L;\n");
        currentJavaLine++;

        // Execute method
        code.append("    @Override\n");
        currentJavaLine++;
        code.append("    public void execute(KnowledgeHelper drools, ").append(type).append(" $obj) {\n");
        currentJavaLine++;

        // ========== User code: RHS statements ==========
        PredicateInformation rhsInfo = context.getPackageModel().getRHSInfo(context.getRuleName());
        int rhsStartLine = rhsInfo.getDrlStartLine();

        List<RHSStatementParser.StatementInfo> statements =
            RHSStatementParser.parseStatements(lambda.getBody().toString(), rhsStartLine);

        for (RHSStatementParser.StatementInfo stmt : statements) {
            // 写入语句 + 注册映射
            writeStatement(code, stmt, smapGen, currentJavaLine);
            currentJavaLine = smapGen.getCurrentJavaLine();
        }

        code.append("    }\n");
        currentJavaLine++;

        // ========== Synthetic method ==========
        smapGen.markSynthetic();
        code.append("    @Override\n");
        currentJavaLine++;
        code.append("    public PredicateInformation predicateInformation() {\n");
        currentJavaLine++;
        code.append("        return new PredicateInformation(\"")
            .append(context.getRuleName()).append("\", \"")
            .append(lambdaClass.getDrlFileName()).append("\");\n");
        currentJavaLine++;
        code.append("    }\n");
        currentJavaLine++;

        code.append("}\n");

        // ✅ 生成SMAP并附加到CreatedClass
        lambdaClass.setSmapData(smapGen.generateSMAP());

        return code.toString();
    }
}
```

**Task 5.3: 编译时嵌入Lambda类SMAP**

**位置**: `JavaParserCompiler.java` (已在4.3节实现)

**关键**: 确保`CreatedClass`转换为`GeneratedClassWithPackage`时，SMAP数据被传递。

```java
public GeneratedClassWithPackage toGeneratedClass(CreatedClass createdClass) {
    GeneratedClassWithPackage gcwp = new GeneratedClassWithPackage(
        createdClass.getPackageName(),
        createdClass.getClassName(),
        createdClass.getSourceCode()
    );

    // ✅ 传递SMAP数据
    gcwp.setSmapData(createdClass.getSmapData());
    gcwp.setSourceFileName(createdClass.getDrlFileName());

    return gcwp;
}
```

**验证**:
```java
@Test
public void testLambdaClassSMAP() {
    String drl = """
        rule "ProcessOrder"
        when
            $o: Order(status == "PENDING")
        then
            System.out.println("Processing...");
            $o.setStatus("DONE");
        end
        """;

    KieBuilder kieBuilder = KieServices.Factory.get().newKieBuilder(drl);
    Class<?> lambdaClass = extractLambdaClass(kieBuilder, "ProcessOrder");

    String smap = extractSMAP(lambdaClass);

    // 验证SMAP存在
    assertNotNull(smap);
    assertTrue(smap.contains("SMAP"));
    assertTrue(smap.contains("DRL"));

    // 验证用户代码映射
    assertTrue(smap.matches(".*\\d+:\\d+.*"));  // 至少有一个映射

    // 验证synthetic代码不在SMAP中
    String lambdaSource = decompile(lambdaClass);
    assertTrue(lambdaSource.contains("serialVersionUID"));  // synthetic字段存在
    // 但SMAP中不包含这一行
}
```

---

### 5.6 Phase 6: Function支持

#### **目标**
实现DRL function的语句级调试。

#### **Task 6.1: 在FunctionGenerator中追踪行号**

**位置**: `drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/FunctionGenerator.java`

**修改**:
```java
public class FunctionGenerator {

    public static MethodDeclaration toFunction(FunctionDescr desc, PackageModel packageModel) {
        String drlFile = desc.getResource().getSourcePath();
        int funcStartLine = desc.getLine();

        // 解析函数体
        BlockStmt functionBody = DrlxParseUtil.parseBlock(desc.getBody());

        // ✅ 为每条语句标注DRL行号
        List<Statement> statements = functionBody.getStatements();
        DroolsSmapGenerator smapGen = new DroolsSmapGenerator(drlFile);

        int currentDrlLine = funcStartLine + 1;  // 函数体第一行
        int currentJavaLine = 1;

        for (Statement stmt : statements) {
            smapGen.addMapping(currentDrlLine, currentJavaLine, 1);
            currentDrlLine++;
            currentJavaLine++;
        }

        // ✅ 注册Function映射信息
        PredicateInformation funcInfo = new PredicateInformation(
            desc.getBody(),
            Set.of(new PredicateInformation.RuleDef(drlFile, desc.getName())),
            funcStartLine,
            currentDrlLine - 1,
            PredicateInformation.CodeBlockType.FUNCTION_BODY
        );
        packageModel.registerFunctionInfo(desc.getName(), funcInfo);

        // ✅ 保存SMAP（需要传递到代码生成阶段）
        // 这里有设计问题: MethodDeclaration不能直接携带SMAP
        // 解决方案: 在PackageModelWriter中生成Functions类时，查询PackageModel获取映射信息

        MethodDeclaration methodDeclaration = new MethodDeclaration();
        // ... 设置方法签名、参数、返回类型 ...
        methodDeclaration.setBody(functionBody);

        return methodDeclaration;
    }
}
```

**Task 6.2: 在PackageModelWriter中生成Functions类SMAP**

```java
public class PackageModelWriter {

    public GeneratedClassWithPackage writeFunctions(List<FunctionDescr> functions) {
        StringBuilder code = new StringBuilder();
        DroolsSmapGenerator smapGen = null;

        code.append("public class Functions {\n");
        int currentJavaLine = 1;

        for (FunctionDescr func : functions) {
            // ✅ 获取函数映射信息
            PredicateInformation funcInfo = packageModel.getFunctionInfo(func.getName());
            if (funcInfo != null) {
                if (smapGen == null) {
                    smapGen = new DroolsSmapGenerator(funcInfo.getRuleDefs().iterator().next().getFileName());
                }

                // 函数声明行
                code.append("    public static ").append(func.getReturnType()).append(" ")
                    .append(func.getName()).append("(").append(func.getParameters()).append(") {\n");
                currentJavaLine++;

                // 函数体
                int funcBodyStartLine = currentJavaLine;
                BlockStmt body = DrlxParseUtil.parseBlock(func.getBody());
                for (Statement stmt : body.getStatements()) {
                    code.append("        ").append(stmt.toString()).append("\n");
                    currentJavaLine++;
                }

                code.append("    }\n");
                currentJavaLine++;

                // ✅ 注册映射
                int drlBodyStartLine = funcInfo.getDrlStartLine() + 1;  // 跳过函数签名行
                int bodyLineCount = body.getStatements().size();
                smapGen.addMapping(drlBodyStartLine, funcBodyStartLine, bodyLineCount);
            }
        }

        code.append("}\n");

        GeneratedClassWithPackage gcwp = new GeneratedClassWithPackage(
            packageModel.getPackageName(),
            "Functions",
            code.toString()
        );

        if (smapGen != null) {
            gcwp.setSmapData(smapGen.generateSMAP());
        }

        return gcwp;
    }
}
```

**验证**:
```java
@Test
public void testFunctionSMAP() {
    String drl = """
        function int calculateAge(java.util.Date birthDate) {
            java.util.Calendar cal = java.util.Calendar.getInstance();
            int year = cal.get(java.util.Calendar.YEAR);
            return year - birthDate.getYear();
        }

        rule "CheckAge"
        when
            $p: Person()
        then
            int age = calculateAge($p.getBirthDate());
        end
        """;

    KieBuilder kieBuilder = KieServices.Factory.get().newKieBuilder(drl);
    Class<?> functionsClass = extractClass(kieBuilder, "Functions");

    String smap = extractSMAP(functionsClass);

    // 验证SMAP存在
    assertNotNull(smap);

    // 验证函数体每行都有映射
    // 假设function在DRL第2-5行
    assertTrue(smap.contains("3:"));  // cal = ...
    assertTrue(smap.contains("4:"));  // year = ...
    assertTrue(smap.contains("5:"));  // return ...
}
```

---

## 6. 测试验证

### 6.1 单元测试

#### **Test 1: SMAP生成器基础测试**
```java
@Test
public void testSmapGenerator_AllTypes() {
    DroolsSmapGenerator smap = new DroolsSmapGenerator("test.drl");

    // Type A: 1:1
    smap.addMapping(10, 100, 1);

    // Type D: 0:N synthetic
    smap.markSynthetic();

    // Type B: 1:N
    smap.addMapping(20, 102, 3);

    // Type D: 0:N synthetic
    smap.markSynthetic();

    String result = smap.generateSMAP();

    // 验证结构
    assertTrue(result.startsWith("SMAP\n"));
    assertTrue(result.contains("test.drl\n"));
    assertTrue(result.contains("DRL\n"));
    assertTrue(result.contains("*S DRL\n"));
    assertTrue(result.contains("*F\n"));
    assertTrue(result.contains("*L\n"));
    assertTrue(result.endsWith("*E\n"));

    // 验证映射
    assertTrue(result.contains("10:100\n"));
    assertTrue(result.contains("20,3:102\n"));

    // 验证synthetic行不出现
    assertFalse(result.contains(":101"));
    assertFalse(result.contains(":105"));
}
```

#### **Test 2: modify语句测试**
```java
@Test
public void testModifyStatement_FrameworkCodeHidden() {
    String drl = """
        rule "UpdateCustomer"
        when
            $c: Customer(age < 18)
        then
            modify($c) { setAge(18), setStatus("MINOR"), setDiscount(0.1) }
        end
        """;

    // 编译并获取Lambda类
    KieBuilder kieBuilder = buildDRL(drl);
    Class<?> lambdaClass = extractLambdaClass(kieBuilder, "UpdateCustomer");

    // 反编译查看生成的代码
    String javaCode = decompile(lambdaClass);

    // 验证框架代码存在
    assertTrue(javaCode.contains("getFactHandle"));
    assertTrue(javaCode.contains("drools.update"));

    // 验证用户代码存在
    assertTrue(javaCode.contains("setAge(18)"));
    assertTrue(javaCode.contains("setStatus(\"MINOR\")"));
    assertTrue(javaCode.contains("setDiscount(0.1)"));

    // 验证SMAP
    String smap = extractSMAP(lambdaClass);

    // 假设modify语句在DRL第5行
    // SMAP应该包含: 5:X,3 (三个setter映射到DRL第5行)
    Pattern pattern = Pattern.compile("5:(\\d+),3");
    Matcher matcher = pattern.matcher(smap);
    assertTrue(matcher.find());

    int setterStartLine = Integer.parseInt(matcher.group(1));

    // 验证getFactHandle和update行不在SMAP中
    assertFalse(smap.contains(":" + (setterStartLine - 1)));  // getFactHandle行
    assertFalse(smap.contains(":" + (setterStartLine + 3)));  // update行
}
```

#### **Test 3: Lambda类独立SMAP测试**
```java
@Test
public void testLambdaClass_IndependentSMAP() {
    String drl = """
        rule "ProcessOrder"
        when
            $o: Order(status == "PENDING")
        then
            System.out.println("Processing order: " + $o.getId());
            $o.setStatus("PROCESSING");
            update($o);
        end
        """;

    KieBuilder kieBuilder = buildDRL(drl);

    // 获取Lambda类
    Class<?> lambdaClass = extractLambdaClass(kieBuilder, "ProcessOrder");
    String lambdaSmap = extractSMAP(lambdaClass);

    // 获取主规则类
    Class<?> rulesClass = extractRulesClass(kieBuilder);
    String rulesSmap = extractSMAP(rulesClass);

    // 验证: Lambda类有独立SMAP
    assertNotNull(lambdaSmap);
    assertTrue(lambdaSmap.contains("SMAP"));

    // 验证: 主规则类也有SMAP（如果Phase 2实现了）
    // assertNotNull(rulesSmap);

    // 验证: Lambda SMAP映射到正确的DRL文件
    assertTrue(lambdaSmap.contains(".drl"));

    // 验证: RHS语句都有映射
    // 假设RHS在第4-6行
    assertTrue(lambdaSmap.matches(".*4:\\d+.*"));  // println
    assertTrue(lambdaSmap.matches(".*5:\\d+.*"));  // setStatus
    // update可能映射也可能不映射（见设计争议）
}
```

### 6.2 集成测试

#### **Test 4: 端到端调试测试**
```java
@Test
public void testEndToEnd_DebugExperience() throws Exception {
    String drl = """
        rule "ValidateOrder"
        when
            $order: Order(total > 1000)
        then
            System.out.println("High value order: " + $order.getId());
            modify($order) { setStatus("VERIFIED"), setPriority(1) }
        end
        """;

    // 构建规则
    KieServices ks = KieServices.Factory.get();
    KieFileSystem kfs = ks.newKieFileSystem();
    kfs.write("src/main/resources/rules/order.drl", drl);

    KieBuilder kieBuilder = ks.newKieBuilder(kfs);
    kieBuilder.buildAll();

    KieContainer kieContainer = ks.newKieContainer(kieBuilder.getKieModule().getReleaseId());
    KieSession ksession = kieContainer.newKieSession();

    // 准备测试数据
    Order order = new Order();
    order.setId("ORDER-001");
    order.setTotal(1500.0);
    order.setStatus("PENDING");

    // 设置断点（模拟）
    // 这里需要真实的调试器集成，单元测试只能模拟验证SMAP存在

    // 插入事实并触发规则
    ksession.insert(order);
    int fired = ksession.fireAllRules();

    // 验证规则执行
    assertEquals(1, fired);
    assertEquals("VERIFIED", order.getStatus());
    assertEquals(1, order.getPriority());

    // 验证SMAP存在
    Class<?> lambdaClass = kieContainer.getClassLoader()
        .loadClass("org.drools.modelcompiler.LambdaConsequenceXXX");  // 实际类名需要查找

    String smap = extractSMAP(lambdaClass);
    assertNotNull(smap);

    // 真实的调试体验需要在IDE中验证:
    // 1. 在DRL第4行设置断点
    // 2. 调试器应该停在Lambda类的System.out.println行
    // 3. 调试器显示: order.drl:4
    // 4. 单步执行应该跳到setStatus行，仍然显示order.drl:5
    // 5. 不应该停在getFactHandle或update行
}
```

#### **Test 5: 真实IDE调试集成测试**

**前置条件**: 需要真实的IDE调试器（IntelliJ IDEA或Eclipse）

**测试步骤**:
1. 创建Maven项目，添加Drools依赖
2. 写入DRL文件：
   ```drl
   rule "TestRule"
   when
       $p: Person(age < 18)
   then
       System.out.println("Minor detected");
       modify($p) { setAge(18), setStatus("ADULT") }
   end
   ```

3. 在DRL第4行（`System.out.println`）设置断点
4. 运行调试模式
5. **预期结果**:
   - 断点停在Lambda类的`System.out.println`行
   - 调试器**显示**: `test.drl:4`（而不是`LambdaConsequenceXXX.java:10`）
   - 单步执行 → 进入`setAge(18)`
   - 调试器**显示**: `test.drl:5`
   - 单步执行 → 进入`setStatus("ADULT")`
   - 调试器**仍然显示**: `test.drl:5`（1:N映射）
   - 单步执行 → **跳过**`drools.update()`（synthetic代码）
   - 断点结束

6. **验证synthetic隐藏**:
   - 在Lambda类的`getFactHandle()`行**无法**设置断点
   - 或者设置了断点但**不会停住**（IDE识别为synthetic）

### 6.3 性能测试

#### **Test 6: SMAP生成性能**
```java
@Test
public void testSmapGeneration_Performance() {
    int ruleCount = 1000;
    int statementsPerRule = 10;

    long startTime = System.currentTimeMillis();

    for (int i = 0; i < ruleCount; i++) {
        DroolsSmapGenerator smap = new DroolsSmapGenerator("perf_test.drl");

        for (int j = 0; j < statementsPerRule; j++) {
            smap.addMapping(j + 1, j + 100, 1);
        }

        String smapData = smap.generateSMAP();
        assertNotNull(smapData);
    }

    long endTime = System.currentTimeMillis();
    long duration = endTime - startTime;

    // 性能目标: 1000个规则 * 10条语句 = 10000个映射
    // 应该在1秒内完成
    assertTrue(duration < 1000, "SMAP generation took " + duration + "ms");
}
```

#### **Test 7: 编译性能影响**
```java
@Test
public void testCompilationPerformance_WithAndWithoutSMAP() {
    String drl = generateLargeDRL(100);  // 100个规则

    // 禁用SMAP编译
    long timeWithoutSmap = measureCompilationTime(drl, false);

    // 启用SMAP编译
    long timeWithSmap = measureCompilationTime(drl, true);

    // 性能目标: SMAP开销 < 10%
    double overhead = (double)(timeWithSmap - timeWithoutSmap) / timeWithoutSmap;
    assertTrue(overhead < 0.1, "SMAP overhead: " + (overhead * 100) + "%");
}
```

---

## 7. 最佳实践

### 7.1 设计原则

#### **原则1: 用户代码可见性优先**
- **所有**用户在DRL中编写的代码都应该可调试
- 框架注入的代码应该**透明**（用户看不到）

**反例**:
```java
// ❌ 错误: 用户代码也标记为synthetic
smapGen.markSynthetic();
out.println("$customer.setAge(18);");  // 用户写的代码！
```

**正例**:
```java
// ✅ 正确: 只有框架代码标记为synthetic
smapGen.markSynthetic();
out.println("drools.getFactHandle($customer);");  // 框架代码

smapGen.addMapping(drlLine, javaLine, 1);
out.println("$customer.setAge(18);");  // 用户代码
```

#### **原则2: 1:N映射保持一致性**
- 展开的所有Java行应该映射到**同一个**DRL行
- 用户在DRL中只写了一行，调试器也应该只显示一行

**示例**: `modify($c) { setA(1), setB(2), setC(3) }`
- 三个setter都映射到`modify`那一行
- **不要**给每个setter分配不同的DRL行号（除非DRL源码真的写成了多行）

#### **原则3: 降级优雅**
- 如果行号信息缺失，**不应该**导致编译失败
- 降级为无SMAP模式，但功能正常

```java
PredicateInformation rhsInfo = packageModel.getRHSInfo(ruleName);
if (rhsInfo == null) {
    // ✅ 降级: 没有SMAP，但规则仍然可以执行
    logger.warn("No RHS info for rule: {}, SMAP generation skipped", ruleName);
    return generateWithoutSMAP(rule);
}
```

#### **原则4: 性能优先于完美**
- SMAP生成应该**快速**，不应该成为编译瓶颈
- 如果某些边缘情况很难处理，可以退化为简单映射

**示例**: 复杂的嵌套表达式
```java
// DRL: insert(new Order(getCustomer(getId(input)).getName(), calculate(getTotal())))

// 完美方案: 解析整个表达式树，为每个子表达式创建临时变量并映射
// 实用方案: 整体作为一个1:N映射，所有临时变量都映射到这一行
smapGen.addMapping(drlLine, tempVarStartLine, tempVarCount);
```

### 7.2 常见陷阱

#### **陷阱1: 忘记标记框架代码为synthetic**

**症状**: 调试时，断点停在`getFactHandle()`或`update()`行，用户困惑

**原因**: 框架代码也被映射了

**解决方案**:
```java
// 在每个框架调用前，明确标记
smapGen.markSynthetic();
out.println("drools.getFactHandle($obj);");
```

**检测方法**:
```bash
# 反编译Lambda类，查找框架调用
javap -c LambdaConsequenceXXX.class | grep getFactHandle

# 检查SMAP，不应该有getFactHandle对应的行号
# SMAP中只应该有用户代码的映射
```

#### **陷阱2: 1:N映射时只映射第一行**

**症状**: `modify($c) { setA(1), setB(2) }` 调试时，只能在`setA`行停住，`setB`无法调试

**原因**: 只为第一个setter注册了映射

**错误代码**:
```java
// ❌ 错误
smapGen.addMapping(drlLine, firstSetterLine, 1);  // 只映射了第一个setter
```

**正确代码**:
```java
// ✅ 正确
smapGen.addMapping(drlLine, firstSetterLine, setters.size());  // 映射所有setter
```

#### **陷阱3: Lambda类SMAP丢失**

**症状**: Lambda类可以执行，但调试时显示Java行号，不是DRL行号

**原因**: Lambda类生成时创建了SMAP，但编译时没有嵌入到字节码

**解决方案**:
1. 确保`CreatedClass`携带SMAP数据
2. 转换为`GeneratedClassWithPackage`时传递SMAP
3. `JavaParserCompiler`使用ASM嵌入SMAP

**检查命令**:
```bash
# 检查.class文件是否包含SourceDebugExtension属性
javap -v LambdaConsequenceXXX.class | grep SourceDebugExtension

# 应该看到:
# SourceDebugExtension:
#   SMAP
#   order.drl
#   ...
```

#### **陷阱4: 多个DRL文件的SMAP冲突**

**症状**: 规则引用了多个DRL文件（如通过`import function`），SMAP只映射到一个文件

**原因**: SMAP的`*F`段（文件列表）没有正确处理多文件情况

**解决方案**:
```java
public class DroolsSmapGenerator {
    private final Map<String, Integer> fileIds = new HashMap<>();
    private int nextFileId = 0;

    public void addMapping(int drlLine, String drlFile, int javaLine, int lineCount) {
        int fileId = fileIds.computeIfAbsent(drlFile, f -> nextFileId++);
        mappings.add(new LineMapping(drlLine, javaLine, lineCount, fileId));
    }

    public String generateSMAP() {
        // ... header ...

        // *F section: 所有文件
        sb.append("*F\n");
        for (Map.Entry<String, Integer> entry : fileIds.entrySet()) {
            sb.append("+ ").append(entry.getValue()).append(" ")
              .append(entry.getKey()).append("\n");
            sb.append(entry.getKey()).append("\n");
        }

        // *L section: 行号映射（带文件ID）
        sb.append("*L\n");
        for (LineMapping m : mappings) {
            sb.append(m.fileId).append("#").append(m.drlLine)
              .append(":").append(m.javaLine).append("\n");
        }

        // ...
    }
}
```

**SMAP格式**（多文件）:
```smap
SMAP
LambdaConsequenceXXX.java
DRL
*S DRL
*F
+ 0 order.drl
order.drl
+ 1 functions.drl
functions.drl
*L
0#10:50     # order.drl第10行 → Java第50行
1#5:51      # functions.drl第5行 → Java第51行
*E
```

### 7.3 调试技巧

#### **技巧1: 验证SMAP是否嵌入**
```bash
# 使用javap查看字节码属性
javap -v target/classes/com/example/LambdaConsequenceXXX.class | grep -A 20 SourceDebugExtension

# 应该看到完整的SMAP内容
```

#### **技巧2: 提取SMAP进行分析**
```java
public class SmapExtractor {
    public static String extractSMAP(Class<?> clazz) throws IOException {
        InputStream is = clazz.getResourceAsStream("/" + clazz.getName().replace('.', '/') + ".class");
        ClassReader cr = new ClassReader(is);

        String[] smap = new String[1];
        cr.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visitSource(String source, String debug) {
                smap[0] = debug;
            }
        }, 0);

        return smap[0];
    }

    public static void main(String[] args) throws Exception {
        Class<?> lambdaClass = Class.forName("org.drools.modelcompiler.LambdaConsequenceXXX");
        String smap = extractSMAP(lambdaClass);

        System.out.println("=== SMAP Content ===");
        System.out.println(smap);

        System.out.println("\n=== Parsed Mappings ===");
        parseSMAP(smap);
    }

    private static void parseSMAP(String smap) {
        String[] lines = smap.split("\n");
        boolean inLineSection = false;

        for (String line : lines) {
            if (line.equals("*L")) {
                inLineSection = true;
                continue;
            }
            if (line.equals("*E")) {
                break;
            }
            if (inLineSection && !line.isEmpty()) {
                System.out.println("Mapping: " + line);
            }
        }
    }
}
```

#### **技巧3: IDE断点测试**

**IntelliJ IDEA**:
1. 打开DRL文件
2. 在RHS语句上设置断点（应该显示为红点）
3. 运行调试模式
4. 断点命中时，检查调试器显示:
   - **文件名**: 应该是`.drl`文件，不是`.java`
   - **行号**: 应该是DRL行号
   - **调用栈**: 应该显示DRL文件和行号

**如果断点无法设置或不生效**:
- 检查SMAP是否正确嵌入（使用javap）
- 检查IDE是否支持JSR-45（IntelliJ和Eclipse都支持）
- 检查SMAP格式是否正确（使用SmapExtractor）

#### **技巧4: 比对工具**

创建一个工具来比对DRL源码和生成的Java代码，验证映射正确性：

```java
public class SmapValidator {
    public static void validate(String drlFile, Class<?> lambdaClass) throws Exception {
        // 1. 读取DRL源码
        List<String> drlLines = Files.readAllLines(Paths.get(drlFile));

        // 2. 提取SMAP
        String smap = extractSMAP(lambdaClass);
        Map<Integer, List<Integer>> drlToJavaMap = parseSMAP(smap);

        // 3. 反编译Java字节码
        String javaCode = decompile(lambdaClass);
        List<String> javaLines = Arrays.asList(javaCode.split("\n"));

        // 4. 验证映射
        for (Map.Entry<Integer, List<Integer>> entry : drlToJavaMap.entrySet()) {
            int drlLine = entry.getKey();
            List<Integer> javaLineNumbers = entry.getValue();

            String drlCode = drlLines.get(drlLine - 1).trim();

            System.out.println("DRL Line " + drlLine + ": " + drlCode);
            System.out.println("  → Java Lines:");

            for (int javaLine : javaLineNumbers) {
                String javaLineCode = javaLines.get(javaLine - 1).trim();
                System.out.println("    Line " + javaLine + ": " + javaLineCode);

                // 验证: Java代码应该与DRL代码语义相符
                // 这里可以添加更复杂的验证逻辑
            }
            System.out.println();
        }
    }

    private static Map<Integer, List<Integer>> parseSMAP(String smap) {
        Map<Integer, List<Integer>> map = new HashMap<>();
        String[] lines = smap.split("\n");
        boolean inLineSection = false;

        for (String line : lines) {
            if (line.equals("*L")) {
                inLineSection = true;
                continue;
            }
            if (line.equals("*E")) {
                break;
            }
            if (inLineSection && !line.isEmpty()) {
                // 解析: "DRL行:Java起始行" 或 "DRL行,行数:Java起始行"
                String[] parts = line.split(":");
                String[] drlPart = parts[0].split(",");

                int drlLine = Integer.parseInt(drlPart[0]);
                int javaStartLine = Integer.parseInt(parts[1]);
                int lineCount = drlPart.length > 1 ? Integer.parseInt(drlPart[1]) : 1;

                List<Integer> javaLines = new ArrayList<>();
                for (int i = 0; i < lineCount; i++) {
                    javaLines.add(javaStartLine + i);
                }

                map.put(drlLine, javaLines);
            }
        }

        return map;
    }
}
```

---

## 8. 总结与建议

### 8.1 核心要点回顾

**映射类型分类（最终）**:
1. **M1 - Direct Mapping** (1:1): 简单语句直接映射 ✅ **必须实现**
2. **M2 - Expansion Mapping** (1:N): `modify`, `insert`等展开映射 ✅ **必须实现**
3. **M3 - Framework Injection** (0:N): 框架代码标记synthetic ✅ **必须实现**
4. **M4 - Synthetic Generation** (0:N): 合成代码标记synthetic ✅ **可选**
5. **M5 - Non-Code Lines** (1:0): 注释/空行自然跳过 ⚪ **自动处理**

**不需要考虑**:
- **N:1 映射**: 实际中不会出现
- **N:N 映射**: 只是多个1:1或1:N的组合

### 8.2 实施优先级

**Phase 0: 准备工作** (1周)
- 阅读JSR-45规范
- 研究Groovy/JSP的SMAP实现
- 搭建测试环境（IDE调试器验证）

**Phase 1: 基础设施** (2-3周) 🔴 **P0**
- 扩展`PredicateInformation`和`PackageModel`
- 在`ModelGenerator`中传递行号
- 创建`DroolsSmapGenerator`

**Phase 2: 规则级SMAP** (2-3周) 🔴 **P0**
- `PackageModelWriter`集成
- `JavaParserCompiler`嵌入SMAP
- 基础验证测试

**Phase 3: 语句级SMAP** (3-4周) 🟡 **P1**
- `RHSStatementParser`实现
- `modify`, `insert`特殊处理
- Framework代码标记synthetic

**Phase 4: Lambda外化SMAP** (3-4周) 🟡 **P1**
- `CreatedClass`扩展
- `ExecModelLambdaPostProcessor`集成
- 独立SMAP生成

**Phase 5: Function支持** (2周) 🟢 **P2**
- `FunctionGenerator`行号追踪
- Functions类SMAP生成

**Phase 6: 优化与完善** (2周) 🟢 **P2**
- 性能优化
- 边缘情况处理
- 文档和最佳实践

**总计**: 14-18周

### 8.3 关键成功因素

**技术因素**:
1. **ASM熟练度**: SMAP嵌入需要熟悉ASM库
2. **调试器验证**: 必须在真实IDE中验证，不能只依赖单元测试
3. **性能基线**: 建立性能基线，确保SMAP不成为瓶颈

**流程因素**:
1. **增量实施**: 先实现规则级，验证通过后再做语句级
2. **降级保障**: 每个阶段都要有降级方案，不能破坏现有功能
3. **文档同步**: 实现过程中同步更新文档

**验证因素**:
1. **自动化测试**: 单元测试 + 集成测试覆盖所有映射类型
2. **IDE验证**: 至少在IntelliJ IDEA和Eclipse中验证
3. **用户反馈**: Beta版本收集用户调试体验反馈

### 8.4 风险与缓解

**风险1: Lambda外化复杂度高** (Phase 4)
- **缓解**: 借鉴Groovy闭包外化的成熟方案
- **Plan B**: 先实现规则级和简单语句级，Lambda外化作为高级特性

**风险2: 性能影响** (所有阶段)
- **缓解**: 每个阶段都做性能测试，确保<10%开销
- **Plan B**: 提供配置开关，允许禁用SMAP生成

**风险3: IDE兼容性问题** (验证阶段)
- **缓解**: 测试多个IDE版本（IntelliJ 2023+, Eclipse 2023+）
- **Plan B**: 提供SMAP验证工具，即使IDE不支持也能检查正确性

### 8.5 后续扩展

**可能的未来增强**:
1. **Source Maps v3支持**: Web调试器支持（如果有基于Web的规则编辑器）
2. **多文件SMAP**: 规则引用多个DRL文件时的正确映射
3. **条件断点**: 支持在DRL中设置条件断点
4. **表达式求值**: 调试时求值DRL表达式（而不是Java表达式）
5. **变量映射**: 将Java变量名映射回DRL变量名

---

**文档结束**

**版本**: 1.0
**作者**: Claude Code
**审阅**: 待审阅
**最后更新**: 2025-12-11
