# modify语句多行映射详细示例

**文档日期**: 2025-12-11
**目的**: 详细说明modify语句在DRL中跨多行时的行号映射策略

---

## 目录

- [1. 基础场景：单行modify](#1-基础场景单行modify)
- [2. 场景1：setter调用跨多行](#2-场景1setter调用跨多行)
- [3. 场景2：modify块本身跨多行](#3-场景2modify块本身跨多行)
- [4. 场景3：复杂表达式跨多行](#4-场景3复杂表达式跨多行)
- [5. 场景4：嵌套调用跨多行](#5-场景4嵌套调用跨多行)
- [6. 实现策略总结](#6-实现策略总结)

---

## 1. 基础场景：单行modify

### DRL源码

```drl
rule "SingleLineModify"
when
    $c: Customer(age < 18)
then
    System.out.println("Processing");                // Line 4
    modify($c) { setAge(18), setStatus("MINOR") }    // Line 5 - 单行
    System.out.println("Done");                       // Line 6
end
```

### 生成的Java代码

```java
public void execute(KnowledgeHelper drools, Customer $c) {
    // Line 10: User code
    System.out.println("Processing");

    // Line 11: Framework code (synthetic)
    InternalFactHandle __fh = drools.getFactHandle($c);

    // Line 12: Framework code (synthetic)
    BitMask __mask = AllSetButLastBitMask.get();

    // Line 13: User code
    $c.setAge(18);

    // Line 14: User code
    $c.setStatus("MINOR");

    // Line 15: Framework code (synthetic)
    drools.update(__fh, __mask, Customer.class);

    // Line 16: User code
    System.out.println("Done");
}
```

### SMAP映射

```smap
SMAP
SingleLineModify.drl
DRL
*S DRL
*F
+ 0 SingleLineModify.drl
SingleLineModify.drl
*L
4:10          # System.out.println("Processing")
5:13,2        # modify语句的两个setter（Line 13-14都映射到DRL:5）
6:16          # System.out.println("Done")
*E
```

### 调试体验

1. 用户在DRL第5行设置断点
2. 调试器跳过第11-12行（框架代码）
3. **停在第13行**（`setAge`），显示 `SingleLineModify.drl:5`
4. 单步执行 → **第14行**（`setStatus`），仍显示 `SingleLineModify.drl:5`
5. 调试器跳过第15行（框架代码）
6. 继续到第16行（下一个用户代码）

**关键**: 所有setter都显示在DRL第5行，因为用户在DRL中就是写在一行的。

---

## 2. 场景1：setter调用跨多行

### DRL源码

```drl
rule "MultiLineSetter"
when
    $c: Customer(age < 18)
then
    System.out.println("Processing");    // Line 4
    modify($c) {                          // Line 5 - modify开始
        setAge(18),                       // Line 6 - 第一个setter
        setStatus("MINOR"),               // Line 7 - 第二个setter
        setDiscount(0.1)                  // Line 8 - 第三个setter
    }                                     // Line 9 - modify结束
    System.out.println("Done");          // Line 10
end
```

### 问题分析

**DRL语义**: 用户在第6、7、8行分别写了三个setter，期望调试时能分别停在这三行。

**映射策略选择**:

**选项A: 映射到modify开始行** (简单但不精确)
```smap
5:13,3  # 所有setter都映射到Line 5
```
- ✅ 实现简单
- ❌ 调试时无法区分是哪个setter
- ❌ 用户在Line 7设置断点会失效

**选项B: 每个setter映射到自己的行** (精确但复杂) ⭐ **推荐**
```smap
6:13    # setAge(18) → Line 13
7:14    # setStatus("MINOR") → Line 14
8:15    # setDiscount(0.1) → Line 15
```
- ✅ 精确映射，用户可以在任意setter行设置断点
- ✅ 调试时清楚地显示当前是哪个setter
- ⚠️ 需要从AST中提取每个setter的实际行号

### 生成的Java代码

```java
public void execute(KnowledgeHelper drools, Customer $c) {
    // Line 10: User code (DRL:4)
    System.out.println("Processing");

    // Line 11: Framework code (synthetic)
    InternalFactHandle __fh = drools.getFactHandle($c);

    // Line 12: Framework code (synthetic)
    BitMask __mask = AllSetButLastBitMask.get();

    // Line 13: User code (DRL:6)
    $c.setAge(18);

    // Line 14: User code (DRL:7)
    $c.setStatus("MINOR");

    // Line 15: User code (DRL:8)
    $c.setDiscount(0.1);

    // Line 16: Framework code (synthetic)
    drools.update(__fh, __mask, Customer.class);

    // Line 17: User code (DRL:10)
    System.out.println("Done");
}
```

### SMAP映射（推荐方案B）

```smap
SMAP
MultiLineSetter.drl
DRL
*S DRL
*F
+ 0 MultiLineSetter.drl
MultiLineSetter.drl
*L
4:10      # System.out.println("Processing")
6:13      # setAge(18) - 映射到DRL:6
7:14      # setStatus("MINOR") - 映射到DRL:7
8:15      # setDiscount(0.1) - 映射到DRL:8
10:17     # System.out.println("Done")
*E
```

### 调试体验（方案B）

1. 用户在DRL第6行（`setAge`）设置断点
2. 调试器在Java第13行停住，显示 `MultiLineSetter.drl:6`
3. 用户单步执行 → 第14行，显示 `MultiLineSetter.drl:7`
4. 用户单步执行 → 第15行，显示 `MultiLineSetter.drl:8`
5. **每个setter都显示正确的DRL行号** ✅

### 实现：提取setter行号

```java
public class ModifyExpressionParser {

    /**
     * 解析modify表达式，提取每个setter的行号
     */
    public static ModifyDescr parseWithLineNumbers(MethodCallExpr modifyCall) {
        String varName = extractVariableName(modifyCall.getArgument(0));
        String varType = inferVariableType(varName);

        // 提取setter块
        Expression setterBlockExpr = modifyCall.getArgument(1);
        List<SetterWithLine> setters = new ArrayList<>();

        if (setterBlockExpr.isBlockStmt()) {
            BlockStmt block = setterBlockExpr.asBlockStmt();

            for (Statement stmt : block.getStatements()) {
                // ✅ 关键: 从AST节点获取行号
                Optional<Range> range = stmt.getRange();
                int setterLine = range.map(r -> r.begin.line).orElse(-1);

                SetterCall setter = parseSetterStatement(stmt);

                setters.add(new SetterWithLine(setter, setterLine));
            }
        }

        return new ModifyDescr(varName, varType, setters);
    }

    /**
     * 带行号的Setter描述
     */
    public static class SetterWithLine {
        public final SetterCall setter;
        public final int drlLine;  // DRL源文件中的行号

        public SetterWithLine(SetterCall setter, int drlLine) {
            this.setter = setter;
            this.drlLine = drlLine;
        }
    }

    public static class ModifyDescr {
        private final String varName;
        private final String varType;
        private final List<SetterWithLine> setters;

        public ModifyDescr(String varName, String varType, List<SetterWithLine> setters) {
            this.varName = varName;
            this.varType = varType;
            this.setters = setters;
        }

        // Getters...
    }
}
```

### 实现：生成代码 + SMAP

```java
public class ModifyStatementWriter {
    private final DroolsSmapGenerator smapGen;
    private final PrintWriter out;

    public void write(ModifyDescr modify, int modifyStartLine) {
        // ========== Framework code: getFactHandle ==========
        smapGen.markSynthetic();
        out.println("InternalFactHandle __fh = drools.getFactHandle($" + modify.getVarName() + ");");
        smapGen.advanceJavaLine(1);

        // ========== Framework code: BitMask ==========
        smapGen.markSynthetic();
        out.println("BitMask __mask = AllSetButLastBitMask.get();");
        smapGen.advanceJavaLine(1);

        // ========== User code: Setters (每个setter独立映射) ==========
        for (SetterWithLine setterWithLine : modify.getSetters()) {
            SetterCall setter = setterWithLine.setter;
            int setterDrlLine = setterWithLine.drlLine;

            // ✅ 关键: 每个setter映射到自己的DRL行号
            if (setterDrlLine > 0) {
                smapGen.addMapping(setterDrlLine, smapGen.getCurrentJavaLine(), 1);
            } else {
                // 降级: 如果没有行号信息，映射到modify开始行
                smapGen.addMapping(modifyStartLine, smapGen.getCurrentJavaLine(), 1);
            }

            out.println("$" + modify.getVarName() + "." +
                       setter.getMethod() + "(" + setter.getArgumentsString() + ");");
            smapGen.advanceJavaLine(1);
        }

        // ========== Framework code: update ==========
        smapGen.markSynthetic();
        out.println("drools.update(__fh, __mask, " + modify.getVarType() + ".class);");
        smapGen.advanceJavaLine(1);
    }
}
```

---

## 3. 场景2：modify块本身跨多行

### DRL源码

```drl
rule "ModifyBlockSpansLines"
when
    $c: Customer(age < 18)
then
    modify($c) {        // Line 4 - modify关键字
        setAge(18)      // Line 5 - setter
    }                   // Line 6 - 闭合括号
end
```

### 问题分析

**行号分布**:
- Line 4: `modify($c) {` - modify关键字和开括号
- Line 5: `setAge(18)` - setter调用
- Line 6: `}` - 闭合括号

**映射策略**:
- Line 4: 不生成用户代码（只是语法结构）
- Line 5: 映射到setter的Java代码
- Line 6: 不生成用户代码（只是语法结构）

### 生成的Java代码

```java
public void execute(KnowledgeHelper drools, Customer $c) {
    // Framework code (synthetic)
    InternalFactHandle __fh = drools.getFactHandle($c);
    BitMask __mask = AllSetButLastBitMask.get();

    // Line 10: User code (DRL:5)
    $c.setAge(18);

    // Framework code (synthetic)
    drools.update(__fh, __mask, Customer.class);
}
```

### SMAP映射

```smap
5:10  # 只有setter行有映射
```

### 调试体验

1. 用户在DRL第4行（`modify($c) {`）设置断点 → **断点无效**（没有可执行代码）
2. 用户在DRL第5行（`setAge`）设置断点 → ✅ **有效**
3. 用户在DRL第6行（`}`）设置断点 → **断点无效**

**IDE优化建议**:
- IDE应该智能地将第4行的断点**自动移动**到第5行（第一个可执行语句）
- 类似于在C/C++中，在`{`上设置断点会自动移到下一行

---

## 4. 场景3：复杂表达式跨多行

### DRL源码

```drl
rule "ComplexExpression"
when
    $c: Customer()
then
    modify($c) {                                    // Line 4
        setComplexData(                             // Line 5 - setter方法名
            new ComplexData(                        // Line 6 - 构造器
                calculateParam1($c.getAge()),       // Line 7 - 参数1
                calculateParam2($c.getStatus())     // Line 8 - 参数2
            )                                       // Line 9 - 构造器结束
        )                                           // Line 10 - setter结束
    }                                               // Line 11 - modify结束
end
```

### 问题分析

**DRL语义**: 整个setter调用（Line 5-10）是一个逻辑单元，但跨越了6行。

**映射策略选择**:

**选项A: 映射到第一行** (简单)
```smap
5:13,N  # 所有生成的Java代码都映射到Line 5
```

**选项B: 每行映射到对应的子表达式** (复杂)
```smap
5:13    # setComplexData调用
6:14    # new ComplexData
7:15    # calculateParam1
8:16    # calculateParam2
```

**选项C: 混合策略** (平衡) ⭐ **推荐**
```smap
5:13,M  # setter整体映射到第一行
```
- 临时变量（框架生成）标记为synthetic
- 最终的setter调用映射到Line 5

### 生成的Java代码（选项C）

```java
public void execute(KnowledgeHelper drools, Customer $c) {
    // Framework code (synthetic)
    InternalFactHandle __fh = drools.getFactHandle($c);
    BitMask __mask = AllSetButLastBitMask.get();

    // ========== 临时变量提取 (synthetic) ==========
    // Line 10: Synthetic
    int __temp_param1 = this.calculateParam1($c.getAge());

    // Line 11: Synthetic
    String __temp_param2 = this.calculateParam2($c.getStatus());

    // Line 12: Synthetic
    ComplexData __temp_data = new ComplexData(__temp_param1, __temp_param2);

    // ========== 用户代码 (mapped to DRL:5) ==========
    // Line 13: User code (DRL:5)
    $c.setComplexData(__temp_data);

    // Framework code (synthetic)
    drools.update(__fh, __mask, Customer.class);
}
```

### SMAP映射（选项C）

```smap
5:13  # setComplexData调用映射到DRL:5（setter的第一行）
```

### 调试体验（选项C）

1. 用户在DRL第5行设置断点
2. 调试器**跳过**第10-12行（临时变量，synthetic）
3. 停在第13行（`setComplexData`），显示 `ComplexExpression.drl:5`
4. 用户看到的是setter调用，但临时变量已经求值完成

**权衡**:
- ✅ 简洁：用户不需要看到临时变量的细节
- ❌ 精度损失：无法单步调试`calculateParam1`、`calculateParam2`等子表达式

**如果需要精细调试子表达式**，可以启用选项B（每行映射），但这会增加复杂度。

---

## 5. 场景4：嵌套调用跨多行

### DRL源码

```drl
rule "NestedCalls"
when
    $o: Order()
then
    modify(                                      // Line 4 - modify关键字
        getCustomerById(                         // Line 5 - 获取对象
            $o.getCustomerId()                   // Line 6 - 参数
        )                                        // Line 7 - 调用结束
    ) {                                          // Line 8 - modify块开始
        setAge(18)                               // Line 9 - setter
    }                                            // Line 10 - modify结束
end
```

### 问题分析

**复杂点**:
- modify的参数本身是一个跨多行的表达式（Line 5-7）
- setter在Line 9

**映射策略**:
- Line 5-7的表达式求值 → synthetic（临时变量）
- Line 9的setter → 映射到DRL:9

### 生成的Java代码

```java
public void execute(KnowledgeHelper drools, Order $o) {
    // ========== 临时变量提取 (synthetic) ==========
    // Line 10: Synthetic
    String __temp_customerId = $o.getCustomerId();

    // Line 11: Synthetic
    Customer __temp_customer = this.getCustomerById(__temp_customerId);

    // ========== Framework code (synthetic) ==========
    // Line 12: Synthetic
    InternalFactHandle __fh = drools.getFactHandle(__temp_customer);

    // Line 13: Synthetic
    BitMask __mask = AllSetButLastBitMask.get();

    // ========== User code (mapped to DRL:9) ==========
    // Line 14: User code (DRL:9)
    __temp_customer.setAge(18);

    // Line 15: Synthetic
    drools.update(__fh, __mask, Customer.class);
}
```

### SMAP映射

```smap
9:14  # setAge(18) 映射到DRL:9
```

### 调试体验

1. 用户在DRL第9行（`setAge`）设置断点
2. 调试器跳过第10-13行（临时变量和框架代码）
3. 停在第14行，显示 `NestedCalls.drl:9`

**注意**:
- 用户在Line 5-7设置断点**无效**（表达式被提取为synthetic临时变量）
- 如果需要调试`getCustomerById`，需要进入（Step Into）该方法

---

## 6. 实现策略总结

### 6.1 推荐的映射策略

| DRL结构 | 映射策略 | 优先级 |
|---------|---------|--------|
| **单行modify** | 所有setter映射到同一行 | 🟢 简单 |
| **多行setter（每行一个）** | 每个setter映射到自己的行 | 🔴 推荐 |
| **modify块跨行** | 只映射setter行，忽略`{}`行 | 🟢 简单 |
| **复杂表达式参数** | 临时变量synthetic，setter映射到第一行 | 🟡 平衡 |
| **嵌套调用** | 临时变量synthetic，setter映射到setter行 | 🟡 平衡 |

### 6.2 核心实现：提取行号

**关键代码**:
```java
public class RHSStatementParser {

    /**
     * 解析RHS语句，附带行号信息
     */
    public static List<StatementWithLine> parseStatementsWithLines(
            String rhsCode,
            int rhsStartLine) {

        // 1. 使用JavaParser解析
        BlockStmt block = StaticJavaParser.parseBlock("{" + rhsCode + "}");

        // 2. 遍历语句，提取行号
        List<StatementWithLine> result = new ArrayList<>();

        for (Statement stmt : block.getStatements()) {
            StatementType type = determineStatementType(stmt);

            // ✅ 关键: 从AST节点获取行号
            Optional<Range> range = stmt.getRange();
            int stmtLine = range.map(r -> r.begin.line).orElse(-1);

            // 如果是modify语句，进一步解析setter行号
            if (type == StatementType.MODIFY) {
                ModifyDescr modify = ModifyExpressionParser.parseWithLineNumbers(
                    stmt.asExpressionStmt().getExpression().asMethodCallExpr()
                );

                result.add(new StatementWithLine(
                    stmt,
                    stmtLine,
                    type,
                    modify  // 包含setter的行号信息
                ));
            } else {
                result.add(new StatementWithLine(stmt, stmtLine, type, null));
            }
        }

        return result;
    }

    /**
     * 带行号的语句描述
     */
    public static class StatementWithLine {
        public final Statement stmt;
        public final int drlLine;
        public final StatementType type;
        public final ModifyDescr modifyDetails;  // 仅modify语句有值

        public StatementWithLine(
                Statement stmt,
                int drlLine,
                StatementType type,
                ModifyDescr modifyDetails) {
            this.stmt = stmt;
            this.drlLine = drlLine;
            this.type = type;
            this.modifyDetails = modifyDetails;
        }
    }
}
```

### 6.3 生成代码 + SMAP（完整流程）

```java
public class RHSWriter {
    private final DroolsSmapGenerator smapGen;
    private final PrintWriter out;

    public void writeRHSStatements(List<StatementWithLine> statements) {
        for (StatementWithLine stmtWithLine : statements) {
            switch (stmtWithLine.type) {
                case MODIFY:
                    writeModifyStatement(stmtWithLine);
                    break;

                case SIMPLE:
                    writeSimpleStatement(stmtWithLine);
                    break;

                // ... 其他类型 ...
            }
        }
    }

    /**
     * 写入modify语句（支持多行setter）
     */
    private void writeModifyStatement(StatementWithLine stmtWithLine) {
        ModifyDescr modify = stmtWithLine.modifyDetails;

        // Framework code: getFactHandle
        smapGen.markSynthetic();
        out.println("InternalFactHandle __fh = drools.getFactHandle($" +
                   modify.getVarName() + ");");
        smapGen.advanceJavaLine(1);

        // Framework code: BitMask
        smapGen.markSynthetic();
        out.println("BitMask __mask = AllSetButLastBitMask.get();");
        smapGen.advanceJavaLine(1);

        // User code: Setters (每个setter独立映射)
        for (SetterWithLine setter : modify.getSetters()) {
            int setterDrlLine = setter.drlLine;

            // ✅ 映射到setter的实际行号
            if (setterDrlLine > 0) {
                smapGen.addMapping(setterDrlLine, smapGen.getCurrentJavaLine(), 1);
            } else {
                // 降级: 映射到modify开始行
                smapGen.addMapping(stmtWithLine.drlLine, smapGen.getCurrentJavaLine(), 1);
            }

            out.println("$" + modify.getVarName() + "." +
                       setter.setter.getMethod() + "(" +
                       setter.setter.getArgumentsString() + ");");
            smapGen.advanceJavaLine(1);
        }

        // Framework code: update
        smapGen.markSynthetic();
        out.println("drools.update(__fh, __mask, " + modify.getVarType() + ".class);");
        smapGen.advanceJavaLine(1);
    }

    /**
     * 写入简单语句
     */
    private void writeSimpleStatement(StatementWithLine stmtWithLine) {
        // 1:1映射
        smapGen.addMapping(stmtWithLine.drlLine, smapGen.getCurrentJavaLine(), 1);
        out.println(stmtWithLine.stmt.toString());
        smapGen.advanceJavaLine(1);
    }
}
```

### 6.4 AST行号获取要点

**JavaParser的Range API**:
```java
// Statement对象包含位置信息
Optional<Range> range = stmt.getRange();

if (range.isPresent()) {
    Range r = range.get();

    // 起始位置
    int startLine = r.begin.line;
    int startColumn = r.begin.column;

    // 结束位置
    int endLine = r.end.line;
    int endColumn = r.end.column;

    System.out.println("Statement spans from " +
                      startLine + ":" + startColumn +
                      " to " +
                      endLine + ":" + endColumn);
}
```

**注意事项**:
1. **行号是相对的**: JavaParser解析时，行号是相对于解析的文本块开始的
2. **需要偏移**: 如果RHS从DRL第4行开始，解析出的行号需要加偏移量：
   ```java
   int absoluteLine = rhsStartLine + relativeLineFromParser - 1;
   ```

### 6.5 边缘情况处理

#### **情况1: 行号信息缺失**

```java
if (setterDrlLine <= 0) {
    // 降级策略: 映射到modify开始行
    logger.warn("No line info for setter: {}, using modify start line",
                setter.getMethod());
    setterDrlLine = modifyStartLine;
}

smapGen.addMapping(setterDrlLine, javaLine, 1);
```

#### **情况2: 表达式跨多行但只想映射一次**

```java
// 对于复杂表达式，只映射最终的setter调用
// 临时变量标记为synthetic

// Synthetic: 临时变量提取
smapGen.markSynthetic();
out.println("ComplexData __temp = new ComplexData(...);");

// Mapped: setter调用
smapGen.addMapping(setterStartLine, javaLine, 1);
out.println("$obj.setSomething(__temp);");
```

#### **情况3: 用户在非可执行行设置断点**

IDE应该提供智能断点移动：
- 用户在`modify($c) {`设置断点 → 自动移到第一个setter行
- 用户在`}`设置断点 → 提示"No executable code"

---

## 总结

### 核心策略

1. **多行setter - 精确映射** ⭐
   - 每个setter映射到自己的DRL行号
   - 从AST中提取行号信息
   - 提供最佳调试体验

2. **复杂表达式 - 简化映射**
   - 临时变量标记为synthetic
   - 最终setter调用映射到第一行
   - 平衡精度和复杂度

3. **框架代码 - 始终synthetic**
   - `getFactHandle`, `update`, `BitMask`等
   - 用户永远不应该看到这些

### 实现优先级

| 特性 | 优先级 | 理由 |
|------|--------|------|
| 多行setter精确映射 | 🔴 P0 | 最常见的多行场景 |
| 框架代码synthetic | 🔴 P0 | 核心体验 |
| 复杂表达式简化映射 | 🟡 P1 | 较少见，可接受降级 |
| 嵌套调用处理 | 🟡 P1 | 高级场景 |
| IDE智能断点移动 | 🟢 P2 | 优化体验 |

### 测试验证

```java
@Test
public void testMultiLineSetter_PreciseMapping() {
    String drl = """
        rule "Test"
        when
            $c: Customer()
        then
            modify($c) {
                setAge(18),       // Line 5
                setStatus("OK"),  // Line 6
                setScore(100)     // Line 7
            }
        end
        """;

    // 编译并获取Lambda类
    Class<?> lambdaClass = compileAndGetLambdaClass(drl);
    String smap = extractSMAP(lambdaClass);

    // 验证: 每个setter都有独立映射
    assertTrue(smap.contains("5:"));  // setAge
    assertTrue(smap.contains("6:"));  // setStatus
    assertTrue(smap.contains("7:"));  // setScore

    // 验证: 框架代码不在SMAP中
    String javaCode = decompile(lambdaClass);
    assertTrue(javaCode.contains("getFactHandle"));  // 代码存在
    assertFalse(smap.contains("getFactHandle"));     // 但不在SMAP中
}
```

---

**文档结束**
