# DRL行号映射实现细节深入解析

**文档日期**: 2025-12-11
**目的**: 详细解释关键场景的实现细节、算法和最佳实践
**配套文档**: `drl_line_mapping_complete_classification.md`

---

## 目录

- [1. modify语句完整实现流程](#1-modify语句完整实现流程)
- [2. Lambda类外化与SMAP生成](#2-lambda类外化与smap生成)
- [3. 框架代码识别算法](#3-框架代码识别算法)
- [4. SMAP格式深入解析](#4-smap格式深入解析)
- [5. 调试器源码映射机制](#5-调试器源码映射机制)
- [6. 性能优化策略](#6-性能优化策略)
- [7. 边缘情况处理](#7-边缘情况处理)

---

## 1. modify语句完整实现流程

### 1.1 场景概述

**DRL源码**:
```drl
rule "UpdateCustomer"
when
    $customer: Customer(age < 18)
then
    modify($customer) { setAge(18), setStatus("MINOR"), setDiscount(0.1) }  // Line 50
end
```

**目标生成代码**:
```java
public void execute(KnowledgeHelper drools, Customer $customer) {
    // Line 200: Framework code (0:N - synthetic)
    InternalFactHandle __fh = drools.getFactHandle($customer);

    // Line 201: Framework code (0:N - synthetic)
    BitMask __mask = AllSetButLastBitMask.get();

    // Line 202-204: User code (1:3 - expansion mapping)
    $customer.setAge(18);            // ← DRL:50
    $customer.setStatus("MINOR");    // ← DRL:50
    $customer.setDiscount(0.1);      // ← DRL:50

    // Line 205-208: Framework code (0:N - synthetic)
    drools.update(__fh, __mask, Customer.class);
}
```

**SMAP映射**:
```smap
50:202,3  # DRL第50行 → Java第202-204行（3个setter）
# 第200-201行和第205-208行不出现在SMAP中
```

### 1.2 实现流程详解

#### **步骤1: AST解析 - 识别modify语句**

**位置**: `RHSStatementParser.java`

```java
public static StatementType determineStatementType(Statement stmt) {
    // 1. 检查是否是表达式语句
    if (!stmt.isExpressionStmt()) {
        return StatementType.SIMPLE;
    }

    Expression expr = stmt.asExpressionStmt().getExpression();

    // 2. 检查是否是方法调用
    if (!expr.isMethodCallExpr()) {
        return StatementType.SIMPLE;
    }

    MethodCallExpr methodCall = expr.asMethodCallExpr();

    // 3. 检查方法名
    String methodName = methodCall.getNameAsString();

    if (methodName.equals("modify")) {
        return StatementType.MODIFY;
    }

    // ... 其他类型 ...
}
```

#### **步骤2: 解析modify表达式结构**

**DRL modify语法**:
```
modify(<variable>) { <setter1>(<value1>), <setter2>(<value2>), ... }
```

**解析目标**:
- 变量名: `$customer`
- 变量类型: `Customer`
- Setter列表: `[setAge(18), setStatus("MINOR"), setDiscount(0.1)]`

**实现**:
```java
public class ModifyExpressionParser {

    /**
     * 解析modify表达式
     *
     * 输入: modify($customer) { setAge(18), setStatus("MINOR") }
     * 输出: ModifyDescr
     */
    public static ModifyDescr parse(MethodCallExpr modifyCall) {
        // 1. 提取变量名
        Expression varExpr = modifyCall.getArgument(0);
        String varName = extractVariableName(varExpr);  // "$customer"

        // 2. 提取setter块
        // modify语句的第二个参数是Lambda表达式或代码块
        if (modifyCall.getArguments().size() < 2) {
            throw new IllegalArgumentException("modify statement requires a setter block");
        }

        Expression setterBlockExpr = modifyCall.getArgument(1);

        // 3. 解析setter列表
        List<SetterCall> setters = new ArrayList<>();

        if (setterBlockExpr.isLambdaExpr()) {
            // Lambda形式: modify($c) { it -> it.setAge(18); it.setStatus("MINOR") }
            LambdaExpr lambda = setterBlockExpr.asLambdaExpr();
            Statement body = lambda.getBody();

            if (body.isBlockStmt()) {
                for (Statement stmt : body.asBlockStmt().getStatements()) {
                    setters.add(parseSetterStatement(stmt));
                }
            }
        } else if (setterBlockExpr.isBlockStmt()) {
            // 直接块形式: modify($c) { setAge(18), setStatus("MINOR") }
            BlockStmt block = setterBlockExpr.asBlockStmt();
            for (Statement stmt : block.getStatements()) {
                setters.add(parseSetterStatement(stmt));
            }
        }

        // 4. 推断类型（从上下文或类型信息）
        String varType = inferVariableType(varName);  // "Customer"

        return new ModifyDescr(varName, varType, setters);
    }

    /**
     * 解析单个setter语句
     *
     * 输入: setAge(18)
     * 输出: SetterCall{method="setAge", value="18"}
     */
    private static SetterCall parseSetterStatement(Statement stmt) {
        if (!stmt.isExpressionStmt()) {
            throw new IllegalArgumentException("Expected expression statement in modify block");
        }

        Expression expr = stmt.asExpressionStmt().getExpression();

        if (!expr.isMethodCallExpr()) {
            throw new IllegalArgumentException("Expected method call in modify block");
        }

        MethodCallExpr setterCall = expr.asMethodCallExpr();
        String method = setterCall.getNameAsString();  // "setAge"

        // 提取参数
        List<String> args = new ArrayList<>();
        for (Expression arg : setterCall.getArguments()) {
            args.add(arg.toString());  // "18"
        }

        return new SetterCall(method, args);
    }

    /**
     * 从变量名提取纯名称（去掉$前缀）
     */
    private static String extractVariableName(Expression expr) {
        String name = expr.toString();
        // 处理$前缀: "$customer" → "customer"
        if (name.startsWith("$")) {
            name = name.substring(1);
        }
        return name;
    }

    /**
     * 推断变量类型
     *
     * 实际实现需要从RuleContext中查找变量声明
     */
    private static String inferVariableType(String varName) {
        // 从规则上下文中查找变量类型
        // 这里简化处理，实际需要访问PackageDescr
        return "Object";  // 占位符
    }
}

/**
 * modify语句描述对象
 */
public class ModifyDescr {
    private final String varName;        // 变量名（不含$）
    private final String varType;        // 变量类型
    private final List<SetterCall> setters;  // setter调用列表

    public ModifyDescr(String varName, String varType, List<SetterCall> setters) {
        this.varName = varName;
        this.varType = varType;
        this.setters = setters;
    }

    // Getters...
    public String getVarName() { return varName; }
    public String getVarType() { return varType; }
    public List<SetterCall> getSetters() { return setters; }
}

/**
 * setter调用描述对象
 */
public class SetterCall {
    private final String method;          // 方法名（如"setAge"）
    private final List<String> arguments; // 参数列表

    public SetterCall(String method, List<String> arguments) {
        this.method = method;
        this.arguments = arguments;
    }

    // Getters...
    public String getMethod() { return method; }
    public List<String> getArguments() { return arguments; }

    /**
     * 获取参数字符串（用于代码生成）
     */
    public String getArgumentsString() {
        return String.join(", ", arguments);
    }
}
```

#### **步骤3: 代码生成 + SMAP注册**

**实现**:
```java
public class ModifyStatementWriter {
    private final DroolsSmapGenerator smapGen;
    private final PrintWriter out;

    public ModifyStatementWriter(DroolsSmapGenerator smapGen, PrintWriter out) {
        this.smapGen = smapGen;
        this.out = out;
    }

    /**
     * 生成modify语句的完整Java代码
     *
     * @param modify modify语句描述
     * @param drlLine DRL源文件行号
     * @return 生成的Java代码行数
     */
    public int write(ModifyDescr modify, int drlLine) {
        int startJavaLine = smapGen.getCurrentJavaLine();

        // ========== Part 1: Framework Code - getFactHandle ==========
        writeFrameworkCode_getFactHandle(modify);

        // ========== Part 2: Framework Code - BitMask ==========
        writeFrameworkCode_getBitMask();

        // ========== Part 3: User Code - Setters (1:N mapping) ==========
        int userCodeStartLine = smapGen.getCurrentJavaLine();
        int setterCount = writeUserCode_setters(modify);

        // ✅ 关键: 注册1:N映射（所有setter行都映射到同一个DRL行）
        smapGen.addMapping(drlLine, userCodeStartLine, setterCount);

        // ========== Part 4: Framework Code - update ==========
        writeFrameworkCode_update(modify);

        int endJavaLine = smapGen.getCurrentJavaLine();
        return endJavaLine - startJavaLine;  // 返回总行数
    }

    /**
     * Part 1: 生成getFactHandle框架代码
     */
    private void writeFrameworkCode_getFactHandle(ModifyDescr modify) {
        // 标记为synthetic - 不会出现在SMAP中
        smapGen.markSynthetic();

        // 生成代码
        out.println("        InternalFactHandle __fh_" + modify.getVarName() +
                    " = (InternalFactHandle) drools.getFactHandle($" + modify.getVarName() + ");");

        // 推进Java行号
        smapGen.advanceJavaLine(1);
    }

    /**
     * Part 2: 生成BitMask框架代码
     */
    private void writeFrameworkCode_getBitMask() {
        smapGen.markSynthetic();

        out.println("        BitMask __mask_" + System.currentTimeMillis() +
                    " = org.drools.core.util.bitmask.AllSetButLastBitMask.get();");

        smapGen.advanceJavaLine(1);
    }

    /**
     * Part 3: 生成用户代码 - setter调用
     *
     * @return setter数量（用于1:N映射）
     */
    private int writeUserCode_setters(ModifyDescr modify) {
        List<SetterCall> setters = modify.getSetters();

        for (SetterCall setter : setters) {
            // 不标记synthetic - 这是用户代码，应该映射
            out.println("        $" + modify.getVarName() + "." +
                       setter.getMethod() + "(" + setter.getArgumentsString() + ");");

            smapGen.advanceJavaLine(1);
        }

        return setters.size();
    }

    /**
     * Part 4: 生成update框架代码
     */
    private void writeFrameworkCode_update(ModifyDescr modify) {
        smapGen.markSynthetic();

        out.println("        drools.update(__fh_" + modify.getVarName() + ", __mask_" +
                    System.currentTimeMillis() + ", " + modify.getVarType() + ".class);");

        smapGen.advanceJavaLine(1);
    }
}
```

#### **步骤4: 集成到RHS写入器**

```java
public class RHSWriter {
    private final DroolsSmapGenerator smapGen;
    private final PrintWriter out;
    private final ModifyStatementWriter modifyWriter;

    public RHSWriter(String drlFileName, PrintWriter out) {
        this.smapGen = new DroolsSmapGenerator(drlFileName);
        this.out = out;
        this.modifyWriter = new ModifyStatementWriter(smapGen, out);
    }

    /**
     * 写入RHS语句列表
     */
    public void writeRHSStatements(List<Statement> statements, int rhsStartLine) {
        for (int i = 0; i < statements.size(); i++) {
            Statement stmt = statements.get(i);
            int stmtDrlLine = rhsStartLine + i;

            // 判断语句类型
            StatementType type = RHSStatementParser.determineStatementType(stmt);

            switch (type) {
                case MODIFY:
                    // 解析modify语句
                    MethodCallExpr modifyCall = stmt.asExpressionStmt()
                                                    .getExpression()
                                                    .asMethodCallExpr();
                    ModifyDescr modify = ModifyExpressionParser.parse(modifyCall);

                    // 生成代码 + SMAP
                    modifyWriter.write(modify, stmtDrlLine);
                    break;

                case SIMPLE:
                    // 简单语句 - 1:1映射
                    writeSimpleStatement(stmt, stmtDrlLine);
                    break;

                // ... 其他类型 ...
            }
        }
    }

    private void writeSimpleStatement(Statement stmt, int drlLine) {
        // 1:1映射
        smapGen.addMapping(drlLine, smapGen.getCurrentJavaLine(), 1);
        out.println("        " + stmt.toString());
        smapGen.advanceJavaLine(1);
    }

    public String getSMAP() {
        return smapGen.generateSMAP();
    }
}
```

### 1.3 完整示例

**输入DRL**:
```drl
rule "UpdateCustomer"
when
    $c: Customer(age < 18)
then
    System.out.println("Minor customer");           // Line 4
    modify($c) { setAge(18), setStatus("MINOR") }   // Line 5
    System.out.println("Updated to adult");         // Line 6
end
```

**生成的Java代码** (Lambda类):
```java
public class LambdaConsequenceXXX implements Block2<KnowledgeHelper, Customer> {
    @Override
    public void execute(KnowledgeHelper drools, Customer $c) {
        // Line 10: User code (DRL:4)
        System.out.println("Minor customer");

        // Line 11: Framework code (synthetic)
        InternalFactHandle __fh_c = (InternalFactHandle) drools.getFactHandle($c);

        // Line 12: Framework code (synthetic)
        BitMask __mask_12345 = org.drools.core.util.bitmask.AllSetButLastBitMask.get();

        // Line 13: User code (DRL:5)
        $c.setAge(18);

        // Line 14: User code (DRL:5)
        $c.setStatus("MINOR");

        // Line 15: Framework code (synthetic)
        drools.update(__fh_c, __mask_12345, Customer.class);

        // Line 16: User code (DRL:6)
        System.out.println("Updated to adult");
    }
}
```

**生成的SMAP**:
```smap
SMAP
UpdateCustomer.drl
DRL
*S DRL
*F
+ 0 UpdateCustomer.drl
UpdateCustomer.drl
*L
4:10        # System.out.println("Minor customer")
5:13,2      # modify语句的两个setter (Line 13-14都映射到DRL:5)
6:16        # System.out.println("Updated to adult")
*E
```

**调试体验**:
1. 用户在DRL第5行（`modify`）设置断点
2. 调试器跳过第11-12行（框架代码）
3. 调试器在第13行停住（`setAge`），显示 `UpdateCustomer.drl:5`
4. 单步执行 → 第14行（`setStatus`），仍然显示 `UpdateCustomer.drl:5`
5. 调试器跳过第15行（框架代码）
6. 继续执行到第16行（下一个用户代码）

---

## 2. Lambda类外化与SMAP生成

### 2.1 Lambda外化概述

**为什么需要Lambda外化？**

Drools的Canonical Model使用Lambda表达式来表示规则的RHS（then块）和LHS约束：

**概念代码**:
```java
Rule rule = D.rule("MyRule")
    .consequence(D.on($customer)
        .execute((drools, $c) -> {
            // RHS逻辑
            System.out.println($c.getName());
            $c.setStatus("PROCESSED");
        }));
```

**问题**: Lambda表达式在Java字节码中是**内联**的，很难生成独立的SMAP。

**解决方案**: 将Lambda外化为**独立的类**（类似Groovy的闭包外化）：
```java
// 主规则类
public class RulesMyRule {
    public static Rule rule_MyRule() {
        return D.rule("MyRule")
            .consequence(D.on($customer).execute(new LambdaConsequenceXXX()));
    }
}

// 外化的Lambda类（独立文件）
public class LambdaConsequenceXXX implements Block2<KnowledgeHelper, Customer> {
    @Override
    public void execute(KnowledgeHelper drools, Customer $customer) {
        System.out.println($customer.getName());
        $customer.setStatus("PROCESSED");
    }
}
```

**优势**:
- Lambda类是独立的`.class`文件
- 可以为其生成独立的SMAP
- SMAP映射回原始DRL文件

### 2.2 Lambda外化流程

#### **步骤1: 识别需要外化的Lambda**

**位置**: `ExecModelLambdaPostProcessor.java`

```java
public class ExecModelLambdaPostProcessor extends VoidVisitorAdapter<Void> {
    private final List<CreatedClass> createdClasses = new ArrayList<>();
    private final RuleContext context;

    @Override
    public void visit(LambdaExpr lambda, Void arg) {
        // 1. 检查是否是consequence或constraint lambda
        if (isConsequenceLambda(lambda) || isConstraintLambda(lambda)) {
            // 2. 外化为独立类
            CreatedClass lambdaClass = externalizeLambda(lambda);
            createdClasses.add(lambdaClass);
        }

        super.visit(lambda, arg);
    }

    private boolean isConsequenceLambda(LambdaExpr lambda) {
        // 检查Lambda是否在consequence上下文中
        // 例如: D.on($c).execute(lambda)

        Node parent = lambda.getParentNode().orElse(null);
        if (parent instanceof MethodCallExpr) {
            MethodCallExpr call = (MethodCallExpr) parent;
            return call.getNameAsString().equals("execute");
        }
        return false;
    }
}
```

#### **步骤2: 创建Lambda类结构**

```java
private CreatedClass externalizeLambda(LambdaExpr lambda) {
    // 1. 生成唯一类名
    String className = generateUniqueLambdaClassName();  // "LambdaConsequence123ABC"

    // 2. 提取Lambda参数和返回类型
    List<Parameter> params = lambda.getParameters();  // (KnowledgeHelper drools, Customer $c)
    Type returnType = inferReturnType(lambda);        // void

    // 3. 提取Lambda体
    Statement body = lambda.getBody();

    // 4. 确定实现的接口
    String interfaceType = determineInterfaceType(params.size(), returnType);
    // Block2<KnowledgeHelper, Customer>

    // 5. ✅ 获取DRL上下文信息
    RuleDescr ruleDescr = context.getRuleDescr();
    String drlFile = ruleDescr.getResource().getSourcePath();
    int rhsStartLine = ruleDescr.getConsequence().getLine();
    int rhsEndLine = ruleDescr.getConsequence().getEndLine();

    // 6. 生成Lambda类代码
    CreatedClass lambdaClass = generateLambdaClass(
        className,
        interfaceType,
        params,
        returnType,
        body,
        drlFile,
        rhsStartLine,
        rhsEndLine
    );

    return lambdaClass;
}

private String generateUniqueLambdaClassName() {
    String ruleName = context.getRuleName();
    String type = "Consequence";  // or "Predicate", "Accumulate"
    String hash = Integer.toHexString(System.identityHashCode(this));

    return "Lambda" + type + ruleName.replace(" ", "") + hash;
}
```

#### **步骤3: 生成Lambda类代码 + SMAP**

```java
private CreatedClass generateLambdaClass(
        String className,
        String interfaceType,
        List<Parameter> params,
        Type returnType,
        Statement body,
        String drlFile,
        int rhsStartLine,
        int rhsEndLine) {

    // 创建SMAP生成器
    DroolsSmapGenerator smapGen = new DroolsSmapGenerator(drlFile);

    StringBuilder code = new StringBuilder();
    int currentJavaLine = 1;

    // ========== Class Declaration ==========
    code.append("package org.drools.modelcompiler;\n\n");
    currentJavaLine += 2;

    code.append("public class ").append(className)
        .append(" implements ").append(interfaceType).append(" {\n");
    currentJavaLine++;

    // ========== Synthetic Field: serialVersionUID ==========
    smapGen.markSynthetic();
    code.append("    private static final long serialVersionUID = 1L;\n\n");
    currentJavaLine += 2;

    // ========== Execute Method Declaration ==========
    code.append("    @Override\n");
    currentJavaLine++;

    code.append("    public ").append(returnType.toString()).append(" execute(");
    for (int i = 0; i < params.size(); i++) {
        if (i > 0) code.append(", ");
        code.append(params.get(i).toString());
    }
    code.append(") {\n");
    currentJavaLine++;

    // ========== User Code: RHS Statements ==========
    int userCodeStartLine = currentJavaLine;

    if (body.isBlockStmt()) {
        BlockStmt block = body.asBlockStmt();
        List<Statement> statements = block.getStatements();

        for (int i = 0; i < statements.size(); i++) {
            Statement stmt = statements.get(i);
            int stmtDrlLine = rhsStartLine + i;  // DRL行号

            // 判断语句类型并生成代码
            StatementType type = RHSStatementParser.determineStatementType(stmt);

            switch (type) {
                case MODIFY:
                    // modify语句特殊处理
                    ModifyDescr modify = ModifyExpressionParser.parse(
                        stmt.asExpressionStmt().getExpression().asMethodCallExpr()
                    );
                    ModifyStatementWriter modifyWriter = new ModifyStatementWriter(smapGen,
                                                                                   new PrintWriter(code));
                    modifyWriter.write(modify, stmtDrlLine);
                    currentJavaLine = smapGen.getCurrentJavaLine();
                    break;

                case SIMPLE:
                    // 简单语句 - 1:1映射
                    smapGen.addMapping(stmtDrlLine, currentJavaLine, 1);
                    code.append("        ").append(stmt.toString()).append("\n");
                    currentJavaLine++;
                    break;

                // ... 其他类型 ...
            }
        }
    }

    code.append("    }\n");
    currentJavaLine++;

    // ========== Synthetic Method: predicateInformation ==========
    smapGen.markSynthetic();
    code.append("\n    @Override\n");
    currentJavaLine += 2;

    code.append("    public PredicateInformation predicateInformation() {\n");
    currentJavaLine++;

    code.append("        return new PredicateInformation(\"")
        .append(context.getRuleName()).append("\", \"")
        .append(drlFile).append("\");\n");
    currentJavaLine++;

    code.append("    }\n");
    currentJavaLine++;

    // ========== Class End ==========
    code.append("}\n");
    currentJavaLine++;

    // ========== 创建CreatedClass对象 ==========
    CreatedClass lambdaClass = new CreatedClass(className, "execute", generateExprId());
    lambdaClass.setSourceCode(code.toString());

    // ✅ 关键: 设置DRL上下文
    lambdaClass.setDrlContext(drlFile, rhsStartLine, rhsEndLine);

    // ✅ 关键: 附加SMAP数据
    lambdaClass.setSmapData(smapGen.generateSMAP());

    return lambdaClass;
}
```

#### **步骤4: CreatedClass数据结构**

```java
public class CreatedClass {
    // 基本信息
    private final String className;
    private final String methodName;
    private final String exprId;

    // 源代码
    private String sourceCode;

    // ✅ DRL上下文信息
    private String drlFileName;
    private int drlStartLine;
    private int drlEndLine;

    // ✅ SMAP数据
    private String smapData;

    public CreatedClass(String className, String methodName, String exprId) {
        this.className = className;
        this.methodName = methodName;
        this.exprId = exprId;
    }

    // ========== DRL上下文设置 ==========
    public void setDrlContext(String drlFile, int startLine, int endLine) {
        this.drlFileName = drlFile;
        this.drlStartLine = startLine;
        this.drlEndLine = endLine;
    }

    public String getDrlFileName() { return drlFileName; }
    public int getDrlStartLine() { return drlStartLine; }
    public int getDrlEndLine() { return drlEndLine; }

    // ========== SMAP数据设置 ==========
    public void setSmapData(String smap) {
        this.smapData = smap;
    }

    public String getSmapData() {
        return smapData;
    }

    // ========== 源代码设置 ==========
    public void setSourceCode(String code) {
        this.sourceCode = code;
    }

    public String getSourceCode() {
        return sourceCode;
    }

    // ========== 其他getters ==========
    public String getClassName() { return className; }
    public String getMethodName() { return methodName; }
    public String getExprId() { return exprId; }
}
```

#### **步骤5: 转换为GeneratedClassWithPackage**

```java
public class LambdaClassConverter {

    /**
     * 将CreatedClass转换为GeneratedClassWithPackage
     * （用于JavaParserCompiler编译）
     */
    public static GeneratedClassWithPackage convert(CreatedClass createdClass) {
        // 1. 提取包名和类名
        String fullClassName = createdClass.getClassName();
        String packageName = extractPackageName(fullClassName);
        String simpleClassName = extractSimpleClassName(fullClassName);

        // 2. 创建GeneratedClassWithPackage
        GeneratedClassWithPackage gcwp = new GeneratedClassWithPackage(
            packageName,
            simpleClassName,
            createdClass.getSourceCode()
        );

        // ✅ 关键: 传递SMAP数据
        gcwp.setSmapData(createdClass.getSmapData());

        // ✅ 关键: 设置源文件名（用于SourceFile属性）
        gcwp.setSourceFileName(createdClass.getDrlFileName());

        return gcwp;
    }

    private static String extractPackageName(String fullClassName) {
        int lastDot = fullClassName.lastIndexOf('.');
        return lastDot > 0 ? fullClassName.substring(0, lastDot) : "";
    }

    private static String extractSimpleClassName(String fullClassName) {
        int lastDot = fullClassName.lastIndexOf('.');
        return lastDot > 0 ? fullClassName.substring(lastDot + 1) : fullClassName;
    }
}
```

#### **步骤6: 编译时嵌入SMAP**

**位置**: `JavaParserCompiler.java`

```java
public static Map<String, Class<?>> compileAll(
        CanonicalKieModule kieModule,
        ClassLoader classLoader,
        List<GeneratedClassWithPackage> classes) {

    // 1. 编译所有Java源码到字节码
    Map<String, byte[]> bytecodes = compileToJavac(classes);

    // 2. ✅ 为每个类嵌入SMAP
    for (GeneratedClassWithPackage gcwp : classes) {
        String smap = gcwp.getSmapData();

        if (smap != null && !smap.isEmpty()) {
            String fullClassName = gcwp.getPackageName() + "." + gcwp.getClassName();
            byte[] originalBytecode = bytecodes.get(fullClassName);

            if (originalBytecode != null) {
                // 使用ASM嵌入SMAP
                byte[] smapBytecode = embedSMAP(
                    originalBytecode,
                    smap,
                    gcwp.getSourceFileName()
                );

                bytecodes.put(fullClassName, smapBytecode);
            }
        }
    }

    // 3. 加载字节码为Class对象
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
            // ✅ 关键: 设置SourceDebugExtension属性
            // source: 源文件名（如"order.drl"）
            // debug: SMAP字符串
            super.visitSource(sourceFileName, smap);
        }
    };

    cr.accept(cv, 0);
    return cw.toByteArray();
}
```

### 2.3 完整流程图

```
DRL源码
    ↓
[PackageDescr解析]
    ↓
RuleDescr (包含RHS行号)
    ↓
[ModelGenerator]
    ↓
Canonical Model (Rule对象)
    ↓
[PackageModelWriter]
    ↓
Java源码（包含Lambda表达式）
    ↓
[ExecModelLambdaPostProcessor]
    ├─ 识别Lambda
    ├─ 提取DRL上下文 (文件名、行号)
    ├─ 外化为CreatedClass
    └─ 生成SMAP
    ↓
CreatedClass (附带SMAP)
    ↓
[LambdaClassConverter]
    ↓
GeneratedClassWithPackage (附带SMAP)
    ↓
[JavaParserCompiler]
    ├─ 编译Java → 字节码
    └─ 使用ASM嵌入SMAP
    ↓
.class文件 (包含SourceDebugExtension)
    ↓
[IDE调试器]
    ├─ 读取SourceDebugExtension
    ├─ 解析SMAP
    └─ 映射Java行号 → DRL行号
```

### 2.4 验证示例

**输入DRL**:
```drl
rule "ProcessOrder"
when
    $o: Order(status == "PENDING")
then
    System.out.println("Processing: " + $o.getId());
    $o.setStatus("DONE");
end
```

**生成的Lambda类**:
```java
package org.drools.modelcompiler;

public class LambdaConsequenceProcessOrderABC123 implements Block2<KnowledgeHelper, Order> {
    // Synthetic field
    private static final long serialVersionUID = 1L;

    @Override
    public void execute(KnowledgeHelper drools, Order $o) {
        // User code - mapped to DRL
        System.out.println("Processing: " + $o.getId());  // DRL:4
        $o.setStatus("DONE");                             // DRL:5
    }

    // Synthetic method
    @Override
    public PredicateInformation predicateInformation() {
        return new PredicateInformation("ProcessOrder", "order.drl");
    }
}
```

**生成的SMAP**:
```smap
SMAP
order.drl
DRL
*S DRL
*F
+ 0 order.drl
order.drl
*L
4:5        # System.out.println mapped to line 5 in Java
5:6        # setStatus mapped to line 6 in Java
*E
```

**验证命令**:
```bash
# 1. 编译Lambda类
javac LambdaConsequenceProcessOrderABC123.java

# 2. 检查SourceDebugExtension
javap -v LambdaConsequenceProcessOrderABC123.class | grep -A 15 SourceDebugExtension

# 输出:
# SourceDebugExtension:
#   SMAP
#   order.drl
#   DRL
#   *S DRL
#   *F
#   + 0 order.drl
#   order.drl
#   *L
#   4:5
#   5:6
#   *E
```

---

## 3. 框架代码识别算法

### 3.1 识别策略

**目标**: 区分用户代码（应该映射）和框架代码（应该标记synthetic）

**策略**:
1. **基于API模式**: 识别Drools特定的API调用
2. **基于命名约定**: 框架变量使用特殊前缀（如`__fh`, `__mask`）
3. **基于代码模式**: 识别样板代码（如所有规则都有的相同逻辑）
4. **基于上下文**: 根据代码位置判断（如在modify块的前后）

### 3.2 识别器实现

```java
public class FrameworkCodeDetector {

    /**
     * 判断语句是否是框架代码
     */
    public static boolean isFrameworkCode(Statement stmt, Context context) {
        // 策略1: 基于API模式
        if (isDroolsAPICall(stmt)) {
            return true;
        }

        // 策略2: 基于变量命名
        if (hasFrameworkVariable(stmt)) {
            return true;
        }

        // 策略3: 基于代码模式
        if (isBoilerplateCode(stmt)) {
            return true;
        }

        // 策略4: 基于上下文
        if (isInFrameworkContext(stmt, context)) {
            return true;
        }

        return false;
    }

    /**
     * 策略1: 识别Drools API调用
     */
    private static boolean isDroolsAPICall(Statement stmt) {
        if (!stmt.isExpressionStmt()) {
            return false;
        }

        Expression expr = stmt.asExpressionStmt().getExpression();

        if (!expr.isMethodCallExpr()) {
            return false;
        }

        MethodCallExpr call = expr.asMethodCallExpr();

        // 检查方法调用者
        Optional<Expression> scope = call.getScope();
        if (scope.isPresent()) {
            String scopeStr = scope.get().toString();

            // drools.* 调用
            if (scopeStr.equals("drools")) {
                String method = call.getNameAsString();

                // getFactHandle, update, insert, delete, retract 等
                if (isFrameworkMethod(method)) {
                    return true;
                }
            }
        }

        // 检查完全限定名调用
        String callStr = call.toString();

        // org.drools.* 调用
        if (callStr.contains("org.drools.core") ||
            callStr.contains("org.drools.modelcompiler")) {
            return true;
        }

        return false;
    }

    private static boolean isFrameworkMethod(String method) {
        Set<String> frameworkMethods = Set.of(
            "getFactHandle",
            "update",
            "insert",
            "delete",
            "retract",
            "halt",
            "getWorkingMemory",
            "getKnowledgeRuntime"
        );

        return frameworkMethods.contains(method);
    }

    /**
     * 策略2: 识别框架变量
     */
    private static boolean hasFrameworkVariable(Statement stmt) {
        String code = stmt.toString();

        // 模式1: __前缀变量（框架约定）
        if (code.matches(".*__\\w+.*")) {
            return true;
        }

        // 模式2: 特定框架类型
        if (code.contains("InternalFactHandle") ||
            code.contains("BitMask") ||
            code.contains("AllSetButLastBitMask")) {
            return true;
        }

        return false;
    }

    /**
     * 策略3: 识别样板代码
     */
    private static boolean isBoilerplateCode(Statement stmt) {
        String code = stmt.toString();

        // serialVersionUID声明
        if (code.contains("serialVersionUID")) {
            return true;
        }

        // predicateInformation方法
        if (code.contains("predicateInformation")) {
            return true;
        }

        return false;
    }

    /**
     * 策略4: 基于上下文判断
     */
    private static boolean isInFrameworkContext(Statement stmt, Context context) {
        // 检查是否在modify块的框架代码部分
        if (context.isInModifyBlock()) {
            // modify块的结构:
            // [框架代码] getFactHandle
            // [框架代码] getBitMask
            // [用户代码] setter调用
            // [框架代码] update

            String code = stmt.toString();

            if (code.contains("getFactHandle") ||
                code.contains("update") ||
                code.contains("BitMask")) {
                return true;
            }
        }

        return false;
    }

    /**
     * 上下文信息
     */
    public static class Context {
        private boolean inModifyBlock = false;
        private String currentBlockType = null;  // "modify", "insert", etc.

        public void enterModifyBlock() {
            this.inModifyBlock = true;
            this.currentBlockType = "modify";
        }

        public void exitModifyBlock() {
            this.inModifyBlock = false;
            this.currentBlockType = null;
        }

        public boolean isInModifyBlock() {
            return inModifyBlock;
        }
    }
}
```

### 3.3 使用示例

```java
public class ModifyStatementWriter {

    public void write(ModifyDescr modify, int drlLine) {
        // 创建上下文
        FrameworkCodeDetector.Context context = new FrameworkCodeDetector.Context();
        context.enterModifyBlock();

        // Part 1: getFactHandle
        Statement getFactHandleStmt = parseStatement(
            "InternalFactHandle __fh = drools.getFactHandle($obj);"
        );

        if (FrameworkCodeDetector.isFrameworkCode(getFactHandleStmt, context)) {
            smapGen.markSynthetic();  // ✅ 标记为synthetic
        }
        out.println(getFactHandleStmt.toString());

        // Part 2: setters (用户代码)
        for (SetterCall setter : modify.getSetters()) {
            Statement setterStmt = parseStatement(
                "$obj." + setter.getMethod() + "(" + setter.getArgumentsString() + ");"
            );

            if (!FrameworkCodeDetector.isFrameworkCode(setterStmt, context)) {
                smapGen.addMapping(drlLine, currentJavaLine, 1);  // ✅ 映射用户代码
            }
            out.println(setterStmt.toString());
        }

        // Part 3: update
        Statement updateStmt = parseStatement(
            "drools.update(__fh, mask, Object.class);"
        );

        if (FrameworkCodeDetector.isFrameworkCode(updateStmt, context)) {
            smapGen.markSynthetic();  // ✅ 标记为synthetic
        }
        out.println(updateStmt.toString());

        context.exitModifyBlock();
    }
}
```

### 3.4 白名单/黑名单方法

**替代策略**: 维护明确的框架代码模式列表

```java
public class FrameworkCodeRegistry {

    // 框架代码模式（正则表达式）
    private static final List<Pattern> FRAMEWORK_PATTERNS = List.of(
        // Drools API调用
        Pattern.compile("drools\\.getFactHandle\\(.*\\)"),
        Pattern.compile("drools\\.update\\(.*\\)"),
        Pattern.compile("drools\\.insert\\(.*\\)"),
        Pattern.compile("drools\\.delete\\(.*\\)"),

        // 内部类型
        Pattern.compile(".*InternalFactHandle.*"),
        Pattern.compile(".*BitMask.*"),
        Pattern.compile(".*AllSetButLastBitMask.*"),

        // 框架变量声明
        Pattern.compile(".*__fh.*=.*"),
        Pattern.compile(".*__mask.*=.*"),
        Pattern.compile(".*__handle.*=.*"),

        // 样板代码
        Pattern.compile(".*serialVersionUID.*"),
        Pattern.compile(".*predicateInformation\\(\\).*")
    );

    /**
     * 判断代码是否匹配框架模式
     */
    public static boolean matches(String code) {
        String normalized = code.trim();

        for (Pattern pattern : FRAMEWORK_PATTERNS) {
            if (pattern.matcher(normalized).find()) {
                return true;
            }
        }

        return false;
    }

    /**
     * 添加自定义框架模式
     */
    public static void registerPattern(String regex) {
        FRAMEWORK_PATTERNS.add(Pattern.compile(regex));
    }
}
```

---

## 4. SMAP格式深入解析

### 4.1 SMAP完整格式

**JSR-45规范**: https://jcp.org/en/jsr/detail?id=45

**完整SMAP示例**:
```smap
SMAP
order.drl
DRL
*S DRL
*F
+ 0 order.drl
order.drl
*L
10:50
20,3:100
*E
```

**逐行解释**:
```
SMAP                    # 固定头：标识这是SMAP数据
order.drl               # 生成的Java文件名（或描述）
DRL                     # 语言标识（任意字符串，通常是语言名）
*S DRL                  # Stratum节（*S开始，后跟stratum ID）
*F                      # File节（*F开始）
+ 0 order.drl          # 文件条目（+ <fileID> <文件路径>）
order.drl               # 文件条目的第二行（重复路径）
*L                      # Line节（*L开始）
10:50                   # 行映射（源行:输出行）
20,3:100                # 行映射（源行,行数:输出起始行）
*E                      # 固定尾：SMAP结束
```

### 4.2 SMAP组成部分详解

#### **1. Header（头部）**

```
SMAP
<GeneratedFileName>
<DefaultStratumId>
```

**字段说明**:
- `SMAP`: 固定标识，必须是第一行
- `<GeneratedFileName>`: 生成的文件名（如`LambdaConsequenceXXX.java`）
  - 可以是任意描述性字符串
  - 通常使用源文件名（如`order.drl`）或生成的类名
- `<DefaultStratumId>`: 默认stratum标识符
  - 通常与语言名相同（如`DRL`, `JSP`, `Groovy`）
  - 调试器使用此ID来选择调试视图

**示例**:
```smap
SMAP
order.drl
DRL
```

#### **2. Stratum Section（层级节）**

```
*S <StratumID>
```

**说明**:
- SMAP支持多个stratum（层级），用于多语言嵌套
- 每个stratum包含独立的文件列表和行映射
- DRL通常只需要一个stratum

**单层级示例**:
```smap
*S DRL
*F
...
*L
...
```

**多层级示例**（理论，DRL不需要）:
```smap
*S Java
*F
+ 0 Generated.java
Generated.java
*L
...

*S DRL
*F
+ 0 order.drl
order.drl
*L
...
```

#### **3. File Section（文件节）**

```
*F
+ <FileID> <SourceFilePath>
<SourceFileName>
```

**字段说明**:
- `*F`: 文件节开始标记
- `+ <FileID>`: 文件ID（从0开始的整数）
- `<SourceFilePath>`: 源文件完整路径或相对路径
- `<SourceFileName>`: 源文件名（第二行，通常重复路径）

**单文件示例**:
```smap
*F
+ 0 order.drl
order.drl
```

**多文件示例**:
```smap
*F
+ 0 src/main/resources/rules/order.drl
order.drl
+ 1 src/main/resources/rules/functions.drl
functions.drl
```

**文件ID用途**: 在行映射中引用文件

#### **4. Line Section（行映射节）**

```
*L
<InputStartLine> : <OutputStartLine> , <RepeatCount>
<InputStartLine> , <LineFileID> # <InputStartLine> : <OutputStartLine> , <RepeatCount>
```

**基本格式**:
- `InputStartLine:OutputStartLine` - 1:1映射
- `InputStartLine,LineCount:OutputStartLine` - 1:N映射
- `FileID#InputStartLine:OutputStartLine` - 指定源文件

**完整格式**:
```
InputStartLine[,RepeatCount][:OutputStartLine][,OutputLineIncrement]
```

**示例解析**:

**1. 简单1:1映射**:
```smap
10:50
```
- 源文件第10行 → 输出文件第50行

**2. 1:N映射**:
```smap
20,3:100
```
- 源文件第20行 → 输出文件第100-102行（连续3行）

**3. 多文件映射**:
```smap
*F
+ 0 order.drl
order.drl
+ 1 functions.drl
functions.drl
*L
0#10:50      # order.drl第10行 → Java第50行
1#5:51       # functions.drl第5行 → Java第51行
```

**4. RepeatCount（重复次数）**:
```smap
10,5:50
```
表示: 源文件第10-14行 → 输出文件第50-54行（5行对5行）

**5. OutputLineIncrement（输出行增量）**:
```smap
10:50,2
```
表示: 源文件第10行 → 输出文件第50, 52, 54...（每次跳2行）

**实际应用中的简化**:
- DRL通常只使用基本格式: `InputLine:OutputLine` 和 `InputLine,Count:OutputLine`
- 不需要复杂的跳跃或重复映射

#### **5. End Marker（结束标记）**

```
*E
```

**说明**:
- 固定标识，必须是最后一行
- 标记SMAP结束

### 4.3 完整SMAP示例

**场景**: 规则引用了两个DRL文件

**DRL文件1**: `order.drl`
```drl
rule "ProcessOrder"  // Line 1
when                  // Line 2
    $o: Order()       // Line 3
then                  // Line 4
    System.out.println("Processing");  // Line 5
    validateOrder($o);                  // Line 6 (调用functions.drl中的函数)
end                   // Line 7
```

**DRL文件2**: `functions.drl`
```drl
function void validateOrder(Order order) {  // Line 1
    if (order.getTotal() > 1000) {          // Line 2
        order.setPriority(1);                // Line 3
    }                                         // Line 4
}                                            // Line 5
```

**生成的Lambda类**:
```java
public class LambdaConsequenceProcessOrder implements Block2<KnowledgeHelper, Order> {
    @Override
    public void execute(KnowledgeHelper drools, Order $o) {
        System.out.println("Processing");  // Java Line 10 ← order.drl:5
        this.validateOrder($o);             // Java Line 11 ← order.drl:6
    }

    // Functions类中的validateOrder已经有自己的SMAP
}
```

**生成的SMAP**:
```smap
SMAP
LambdaConsequenceProcessOrder.java
DRL
*S DRL
*F
+ 0 src/main/resources/rules/order.drl
order.drl
+ 1 src/main/resources/rules/functions.drl
functions.drl
*L
0#5:10       # order.drl第5行 → Java第10行
0#6:11       # order.drl第6行 → Java第11行
*E
```

**调试体验**:
1. 用户在`order.drl`第5行设置断点
2. 调试器在Lambda类第10行停住
3. 调试器显示: `order.drl:5`
4. 用户单步执行到第6行（`validateOrder`调用）
5. 进入函数后，调试器切换到`functions.drl`的SMAP
6. 显示: `functions.drl:2`

### 4.4 SMAP生成器完整实现

```java
public class DroolsSmapGenerator {
    private final String generatedFileName;
    private final String defaultStratumId;

    // 文件映射: 文件路径 → 文件ID
    private final Map<String, Integer> fileMap = new LinkedHashMap<>();
    private int nextFileId = 0;

    // 行映射列表
    private final List<LineMapping> lineMappings = new ArrayList<>();

    // 当前Java行号（用于同步追踪）
    private int currentJavaLine = 1;

    public DroolsSmapGenerator(String drlFileName) {
        this.generatedFileName = drlFileName;  // 可以使用DRL文件名作为生成文件名
        this.defaultStratumId = "DRL";

        // 自动注册第一个文件
        registerFile(drlFileName);
    }

    /**
     * 注册源文件，返回文件ID
     */
    public int registerFile(String filePath) {
        return fileMap.computeIfAbsent(filePath, f -> nextFileId++);
    }

    /**
     * 添加行映射（单文件项目）
     */
    public void addMapping(int drlLine, int javaLine, int lineCount) {
        // 使用默认文件（第一个注册的文件）
        addMapping(drlLine, javaLine, lineCount, 0);
    }

    /**
     * 添加行映射（多文件项目）
     */
    public void addMapping(int drlLine, int javaLine, int lineCount, int fileId) {
        lineMappings.add(new LineMapping(drlLine, javaLine, lineCount, fileId, false));
    }

    /**
     * 标记当前Java行为synthetic
     */
    public void markSynthetic() {
        // Synthetic行不添加到映射中，只推进行号
        currentJavaLine++;
    }

    /**
     * 推进Java行号
     */
    public void advanceJavaLine(int count) {
        currentJavaLine += count;
    }

    /**
     * 获取当前Java行号
     */
    public int getCurrentJavaLine() {
        return currentJavaLine;
    }

    /**
     * 生成SMAP字符串
     */
    public String generateSMAP() {
        StringBuilder sb = new StringBuilder();

        // ========== Header ==========
        sb.append("SMAP\n");
        sb.append(generatedFileName).append("\n");
        sb.append(defaultStratumId).append("\n");

        // ========== Stratum Section ==========
        sb.append("*S ").append(defaultStratumId).append("\n");

        // ========== File Section ==========
        sb.append("*F\n");

        for (Map.Entry<String, Integer> entry : fileMap.entrySet()) {
            String filePath = entry.getKey();
            int fileId = entry.getValue();

            // 提取文件名
            String fileName = extractFileName(filePath);

            sb.append("+ ").append(fileId).append(" ").append(filePath).append("\n");
            sb.append(fileName).append("\n");
        }

        // ========== Line Section ==========
        sb.append("*L\n");

        for (LineMapping mapping : lineMappings) {
            if (mapping.isSynthetic) {
                continue;  // 跳过synthetic行
            }

            // 格式: [FileID#]InputLine[,LineCount]:OutputLine

            // 如果不是默认文件（fileId != 0），需要加文件ID前缀
            if (mapping.fileId != 0) {
                sb.append(mapping.fileId).append("#");
            }

            sb.append(mapping.inputLine);

            // 如果是1:N映射，加LineCount
            if (mapping.lineCount > 1) {
                sb.append(",").append(mapping.lineCount);
            }

            sb.append(":").append(mapping.outputLine);
            sb.append("\n");
        }

        // ========== End Marker ==========
        sb.append("*E\n");

        return sb.toString();
    }

    /**
     * 从路径中提取文件名
     */
    private String extractFileName(String filePath) {
        int lastSlash = Math.max(filePath.lastIndexOf('/'), filePath.lastIndexOf('\\'));
        return lastSlash >= 0 ? filePath.substring(lastSlash + 1) : filePath;
    }

    /**
     * 行映射数据结构
     */
    private static class LineMapping {
        final int inputLine;       // 源文件行号
        final int outputLine;      // 输出文件行号
        final int lineCount;       // 连续行数（1:N映射）
        final int fileId;          // 源文件ID
        final boolean isSynthetic; // 是否是synthetic代码

        LineMapping(int inputLine, int outputLine, int lineCount, int fileId, boolean isSynthetic) {
            this.inputLine = inputLine;
            this.outputLine = outputLine;
            this.lineCount = lineCount;
            this.fileId = fileId;
            this.isSynthetic = isSynthetic;
        }
    }
}
```

### 4.5 SMAP验证工具

```java
public class SmapValidator {

    /**
     * 解析SMAP字符串
     */
    public static ParsedSmap parse(String smap) {
        String[] lines = smap.split("\n");

        ParsedSmap result = new ParsedSmap();
        String currentSection = null;
        int currentFileId = -1;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();

            if (line.isEmpty()) continue;

            // Header
            if (line.equals("SMAP")) {
                result.header = new SmapHeader();
                result.header.generatedFileName = lines[++i].trim();
                result.header.defaultStratumId = lines[++i].trim();
                continue;
            }

            // Stratum
            if (line.startsWith("*S ")) {
                currentSection = "STRATUM";
                result.stratumId = line.substring(3).trim();
                continue;
            }

            // File Section
            if (line.equals("*F")) {
                currentSection = "FILE";
                continue;
            }

            // Line Section
            if (line.equals("*L")) {
                currentSection = "LINE";
                continue;
            }

            // End
            if (line.equals("*E")) {
                break;
            }

            // Process sections
            switch (currentSection) {
                case "FILE":
                    if (line.startsWith("+")) {
                        // File entry: + <fileId> <path>
                        String[] parts = line.substring(2).split("\\s+", 2);
                        currentFileId = Integer.parseInt(parts[0]);
                        String filePath = parts.length > 1 ? parts[1] : "";

                        // Next line is file name
                        String fileName = lines[++i].trim();

                        result.files.put(currentFileId, new FileEntry(currentFileId, filePath, fileName));
                    }
                    break;

                case "LINE":
                    // Parse line mapping
                    LineEntry entry = parseLineEntry(line);
                    result.lineMappings.add(entry);
                    break;
            }
        }

        return result;
    }

    /**
     * 解析行映射条目
     *
     * 格式: [FileID#]InputLine[,LineCount]:OutputLine
     */
    private static LineEntry parseLineEntry(String line) {
        LineEntry entry = new LineEntry();

        // 1. 提取文件ID（如果有）
        int hashPos = line.indexOf('#');
        if (hashPos > 0) {
            entry.fileId = Integer.parseInt(line.substring(0, hashPos));
            line = line.substring(hashPos + 1);
        } else {
            entry.fileId = 0;  // 默认文件
        }

        // 2. 分割输入和输出部分
        String[] parts = line.split(":");
        String inputPart = parts[0];
        String outputPart = parts[1];

        // 3. 解析输入部分
        if (inputPart.contains(",")) {
            String[] inputParts = inputPart.split(",");
            entry.inputLine = Integer.parseInt(inputParts[0]);
            entry.lineCount = Integer.parseInt(inputParts[1]);
        } else {
            entry.inputLine = Integer.parseInt(inputPart);
            entry.lineCount = 1;
        }

        // 4. 解析输出部分
        entry.outputLine = Integer.parseInt(outputPart);

        return entry;
    }

    /**
     * 验证SMAP有效性
     */
    public static List<String> validate(ParsedSmap smap) {
        List<String> errors = new ArrayList<>();

        // 1. 检查必需的header
        if (smap.header == null) {
            errors.add("Missing SMAP header");
        }

        // 2. 检查文件引用
        for (LineEntry line : smap.lineMappings) {
            if (!smap.files.containsKey(line.fileId)) {
                errors.add("Line mapping references undefined file ID: " + line.fileId);
            }
        }

        // 3. 检查行号有效性
        for (LineEntry line : smap.lineMappings) {
            if (line.inputLine <= 0) {
                errors.add("Invalid input line number: " + line.inputLine);
            }
            if (line.outputLine <= 0) {
                errors.add("Invalid output line number: " + line.outputLine);
            }
            if (line.lineCount <= 0) {
                errors.add("Invalid line count: " + line.lineCount);
            }
        }

        // 4. 检查映射顺序（输出行应该递增）
        int prevOutputLine = 0;
        for (LineEntry line : smap.lineMappings) {
            if (line.outputLine < prevOutputLine) {
                errors.add("Line mappings not in order: " + line.outputLine + " after " + prevOutputLine);
            }
            prevOutputLine = line.outputLine + line.lineCount - 1;
        }

        return errors;
    }

    /**
     * 解析结果
     */
    public static class ParsedSmap {
        SmapHeader header;
        String stratumId;
        Map<Integer, FileEntry> files = new HashMap<>();
        List<LineEntry> lineMappings = new ArrayList<>();
    }

    public static class SmapHeader {
        String generatedFileName;
        String defaultStratumId;
    }

    public static class FileEntry {
        int fileId;
        String filePath;
        String fileName;

        FileEntry(int fileId, String filePath, String fileName) {
            this.fileId = fileId;
            this.filePath = filePath;
            this.fileName = fileName;
        }
    }

    public static class LineEntry {
        int fileId;
        int inputLine;
        int lineCount;
        int outputLine;
    }
}
```

---

## 5. 调试器源码映射机制

### 5.1 调试器如何使用SMAP

**调试流程**:
```
1. IDE设置断点 (在DRL文件)
   ↓
2. 调试器读取.class文件的SourceDebugExtension属性
   ↓
3. 解析SMAP，建立映射表
   ↓
4. 将DRL行号转换为Java字节码行号
   ↓
5. 在字节码对应位置设置JVM断点
   ↓
6. 程序执行到断点
   ↓
7. 调试器读取当前Java行号
   ↓
8. 使用SMAP反向映射到DRL行号
   ↓
9. IDE显示DRL文件和行号
```

### 5.2 SMAP映射表构建

**调试器内部数据结构**:
```java
public class SmapLineMapper {
    // Java行号 → DRL行号映射
    private Map<Integer, SourceLocation> javaToDrl = new HashMap<>();

    // DRL行号 → Java行号映射
    private Map<SourceLocation, List<Integer>> drlToJava = new HashMap<>();

    /**
     * 从SMAP构建映射表
     */
    public void buildFrom(ParsedSmap smap) {
        for (LineEntry entry : smap.lineMappings) {
            String drlFile = smap.files.get(entry.fileId).filePath;

            // 1:1 或 1:N 映射
            for (int i = 0; i < entry.lineCount; i++) {
                int javaLine = entry.outputLine + i;
                int drlLine = entry.inputLine;  // 注意: 所有Java行都映射到同一个DRL行

                SourceLocation loc = new SourceLocation(drlFile, drlLine);

                // 建立双向映射
                javaToDrl.put(javaLine, loc);
                drlToJava.computeIfAbsent(loc, k -> new ArrayList<>()).add(javaLine);
            }
        }
    }

    /**
     * DRL行号 → Java行号（用于设置断点）
     */
    public List<Integer> getJavaLines(String drlFile, int drlLine) {
        SourceLocation loc = new SourceLocation(drlFile, drlLine);
        return drlToJava.getOrDefault(loc, Collections.emptyList());
    }

    /**
     * Java行号 → DRL行号（用于显示源码）
     */
    public SourceLocation getDrlLocation(int javaLine) {
        return javaToDrl.get(javaLine);
    }

    /**
     * 源码位置
     */
    public static class SourceLocation {
        String file;
        int line;

        SourceLocation(String file, int line) {
            this.file = file;
            this.line = line;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof SourceLocation)) return false;
            SourceLocation other = (SourceLocation) o;
            return line == other.line && Objects.equals(file, other.file);
        }

        @Override
        public int hashCode() {
            return Objects.hash(file, line);
        }
    }
}
```

### 5.3 断点设置过程

**用户操作**: 在`order.drl`第50行设置断点

**调试器处理**:
```java
public class DebuggerBreakpointHandler {
    private SmapLineMapper mapper;

    /**
     * 用户在DRL文件设置断点
     */
    public void setBreakpoint(String drlFile, int drlLine) {
        // 1. 查找对应的Java行号
        List<Integer> javaLines = mapper.getJavaLines(drlFile, drlLine);

        if (javaLines.isEmpty()) {
            // 没有对应的Java代码（可能是注释或空行）
            showWarning("Cannot set breakpoint at line " + drlLine + " (no executable code)");
            return;
        }

        // 2. 在所有对应的Java行设置JVM断点
        for (int javaLine : javaLines) {
            setJvmBreakpoint(javaLine);
        }

        // 3. 在IDE中显示断点标记
        showBreakpointMarker(drlFile, drlLine);
    }

    /**
     * 在JVM字节码级别设置断点
     */
    private void setJvmBreakpoint(int javaLine) {
        // 使用JDWP (Java Debug Wire Protocol) 设置断点
        // 实际实现依赖于JDI (Java Debug Interface)

        // 伪代码:
        // Location location = referenceType.locationsOfLine(javaLine).get(0);
        // BreakpointRequest breakpoint = eventRequestManager.createBreakpointRequest(location);
        // breakpoint.enable();
    }
}
```

### 5.4 断点命中后的源码显示

**JVM事件**: 断点命中，当前Java行号为202

**调试器处理**:
```java
public class DebuggerEventHandler {
    private SmapLineMapper mapper;

    /**
     * 处理断点命中事件
     */
    public void onBreakpointHit(BreakpointEvent event) {
        // 1. 获取当前Java行号
        Location location = event.location();
        int javaLine = location.lineNumber();

        // 2. 使用SMAP映射到DRL行号
        SourceLocation drlLocation = mapper.getDrlLocation(javaLine);

        if (drlLocation == null) {
            // 没有SMAP映射，显示Java源码（降级）
            showJavaSource(location);
            return;
        }

        // 3. 显示DRL源码
        showDrlSource(drlLocation.file, drlLocation.line);

        // 4. 更新调用栈显示
        updateCallStack(drlLocation);
    }

    /**
     * 显示DRL源码
     */
    private void showDrlSource(String drlFile, int drlLine) {
        // 1. 打开DRL文件
        openFile(drlFile);

        // 2. 高亮当前行
        highlightLine(drlLine);

        // 3. 更新调试器状态栏
        updateStatusBar("Stopped at " + drlFile + ":" + drlLine);
    }

    /**
     * 更新调用栈显示
     */
    private void updateCallStack(SourceLocation drlLocation) {
        // 调用栈应该显示DRL文件和行号，而不是Java类
        //
        // 显示格式:
        //   order.drl:50  (UpdateCustomer rule)
        //   LambdaConsequenceXXX.execute():202
        //   ...

        // 对于有SMAP的栈帧，显示DRL位置
        // 对于没有SMAP的栈帧，显示Java位置
    }
}
```

### 5.5 单步调试

**用户操作**: 在断点处单步执行（Step Over）

**调试器处理**:
```java
public class DebuggerStepHandler {
    private SmapLineMapper mapper;

    /**
     * 单步执行（Step Over）
     */
    public void stepOver() {
        // 1. 获取当前Java行号
        int currentJavaLine = getCurrentJavaLine();

        // 2. 查找下一个有SMAP映射的Java行
        int nextJavaLine = findNextMappedJavaLine(currentJavaLine);

        if (nextJavaLine < 0) {
            // 没有找到下一个映射行，执行标准单步
            executeStandardStepOver();
            return;
        }

        // 3. 设置临时断点在下一个映射行
        setTemporaryBreakpoint(nextJavaLine);

        // 4. 继续执行
        resume();
    }

    /**
     * 查找下一个有SMAP映射的Java行
     * （跳过synthetic代码）
     */
    private int findNextMappedJavaLine(int currentJavaLine) {
        // 遍历后续Java行，找到第一个在SMAP中的行
        for (int line = currentJavaLine + 1; line < currentJavaLine + 100; line++) {
            if (mapper.getDrlLocation(line) != null) {
                return line;
            }
        }
        return -1;
    }
}
```

**效果**:
- 用户在DRL第50行（`modify`语句）单步执行
- 调试器跳过第200-201行（框架代码）
- 直接进入第202行（第一个setter）
- 用户看到的是仍然在DRL第50行

### 5.6 变量查看

**挑战**: Java变量名和DRL变量名可能不同

**DRL变量**: `$customer`
**Java变量**: `$customer` 或 `_customer` 或 `var_customer`

**解决方案1**: 保持变量名一致
```java
// 生成Java代码时，保留DRL变量名
public void execute(KnowledgeHelper drools, Customer $customer) {
    $customer.setAge(18);  // ✅ 和DRL一致
}
```

**解决方案2**: 提供变量名映射
```java
// 在SMAP中扩展LocalVariable节（JSR-45扩展）
*V
$customer:_customer    # DRL变量 → Java变量
$order:var_order
*E
```

**当前Drools策略**: 保持变量名一致（方案1），不需要额外映射

---

## 6. 性能优化策略

### 6.1 SMAP生成性能

**性能目标**: 1000个规则 * 10条语句 = 10000个映射，应在1秒内完成

**优化策略**:

#### **1. 使用StringBuilder而不是String拼接**

```java
// ❌ 低效
String smap = "";
for (LineMapping m : mappings) {
    smap += m.drlLine + ":" + m.javaLine + "\n";  // 每次都创建新String
}

// ✅ 高效
StringBuilder sb = new StringBuilder(10000);  // 预分配容量
for (LineMapping m : mappings) {
    sb.append(m.drlLine).append(":").append(m.javaLine).append("\n");
}
String smap = sb.toString();
```

#### **2. 批量注册映射**

```java
// ❌ 低效：逐个注册
for (Statement stmt : statements) {
    smapGen.addMapping(drlLine, javaLine, 1);
    javaLine++;
}

// ✅ 高效：批量注册
List<LineMapping> batch = new ArrayList<>();
for (Statement stmt : statements) {
    batch.add(new LineMapping(drlLine, javaLine, 1));
    javaLine++;
}
smapGen.addMappingsBatch(batch);
```

#### **3. 延迟SMAP生成**

```java
// ❌ 低效：每次addMapping都更新SMAP字符串
public void addMapping(int drlLine, int javaLine, int count) {
    mappings.add(new LineMapping(...));
    this.smapString = regenerateSMAP();  // 每次都重新生成
}

// ✅ 高效：只在最后生成一次
public void addMapping(int drlLine, int javaLine, int count) {
    mappings.add(new LineMapping(...));
    // SMAP字符串只在getSMAP()时生成
}

public String getSMAP() {
    if (cachedSmap == null) {
        cachedSmap = generateSMAP();  // 只生成一次
    }
    return cachedSmap;
}
```

### 6.2 编译性能影响

**性能目标**: SMAP开销 < 10%

**测量点**:
1. SMAP生成时间
2. ASM字节码修改时间
3. 总编译时间

**优化策略**:

#### **1. 并行SMAP生成**

```java
// 为每个Lambda类并行生成SMAP
List<CreatedClass> lambdaClasses = extractLambdaClasses();

// ✅ 并行处理
lambdaClasses.parallelStream()
    .forEach(lambdaClass -> {
        String smap = generateSMAP(lambdaClass);
        lambdaClass.setSmapData(smap);
    });
```

#### **2. ASM优化**

```java
// ❌ 低效：多次读写字节码
byte[] bytecode = originalBytes;
bytecode = embedSMAP(bytecode, smap);
bytecode = addSourceFileName(bytecode, fileName);

// ✅ 高效：单次遍历完成所有修改
byte[] bytecode = enhanceBytecode(originalBytes, smap, fileName);

private static byte[] enhanceBytecode(byte[] original, String smap, String fileName) {
    ClassReader cr = new ClassReader(original);
    ClassWriter cw = new ClassWriter(cr, 0);

    ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
        @Override
        public void visitSource(String source, String debug) {
            // 一次性设置源文件名和SMAP
            super.visitSource(fileName, smap);
        }

        // 其他优化...
    };

    cr.accept(cv, 0);
    return cw.toByteArray();
}
```

#### **3. 缓存机制**

```java
// 缓存已生成的SMAP，避免重复生成
public class SmapCache {
    private static final Map<String, String> cache = new ConcurrentHashMap<>();

    public static String getOrGenerate(String key, Supplier<String> generator) {
        return cache.computeIfAbsent(key, k -> generator.get());
    }

    public static void clear() {
        cache.clear();
    }
}

// 使用
String cacheKey = ruleName + "_" + rhsHash;
String smap = SmapCache.getOrGenerate(cacheKey, () -> generateSMAP(...));
```

### 6.3 运行时性能

**SMAP对运行时性能没有影响**：
- SMAP只在调试时使用
- 不调试时，JVM完全忽略SourceDebugExtension属性
- 不增加内存占用（SMAP存储在.class文件中，不加载到内存）

**验证**:
```java
@Test
public void testRuntimePerformance_WithAndWithoutSMAP() {
    // 测试规则执行时间
    KieSession session1 = createSessionWithSMAP();
    KieSession session2 = createSessionWithoutSMAP();

    long time1 = measureRuleExecution(session1);
    long time2 = measureRuleExecution(session2);

    // 性能差异应该在误差范围内（<1%）
    double diff = Math.abs(time1 - time2) / (double) time2;
    assertTrue(diff < 0.01, "Runtime performance difference: " + (diff * 100) + "%");
}
```

### 6.4 性能监控

```java
public class SmapPerformanceMonitor {
    private static final Map<String, Long> timings = new ConcurrentHashMap<>();

    public static void recordTiming(String operation, long durationMs) {
        timings.merge(operation, durationMs, Long::sum);
    }

    public static void printReport() {
        System.out.println("=== SMAP Performance Report ===");

        long totalSmapGen = timings.getOrDefault("smap_generation", 0L);
        long totalAsmEmbed = timings.getOrDefault("asm_embed", 0L);
        long totalCompile = timings.getOrDefault("total_compile", 0L);

        System.out.println("SMAP Generation: " + totalSmapGen + "ms");
        System.out.println("ASM Embedding: " + totalAsmEmbed + "ms");
        System.out.println("Total Compile: " + totalCompile + "ms");

        double smapOverhead = (double)(totalSmapGen + totalAsmEmbed) / totalCompile * 100;
        System.out.println("SMAP Overhead: " + String.format("%.2f%%", smapOverhead));
    }
}

// 使用
long start = System.currentTimeMillis();
String smap = generateSMAP(...);
SmapPerformanceMonitor.recordTiming("smap_generation", System.currentTimeMillis() - start);
```

---

## 7. 边缘情况处理

### 7.1 嵌套modify语句

**场景**: 在modify块中调用方法，方法内部又有modify

**DRL示例**:
```drl
rule "NestedModify"
when
    $customer: Customer()
then
    modify($customer) {
        setAge(18),
        updateAddress()  // 这个方法内部可能有modify
    }
end

function void updateAddress() {
    // ... 获取地址对象 ...
    modify($address) {
        setCity("Beijing")
    }
}
```

**问题**: 如何区分外层modify和内层modify的框架代码？

**解决方案**: 使用上下文栈

```java
public class ModifyContextStack {
    private Stack<ModifyContext> stack = new Stack<>();

    public void push(String varName) {
        stack.push(new ModifyContext(varName));
    }

    public void pop() {
        stack.pop();
    }

    public boolean isInModifyBlock() {
        return !stack.isEmpty();
    }

    public int getDepth() {
        return stack.size();
    }

    public String getCurrentVarName() {
        return stack.isEmpty() ? null : stack.peek().varName;
    }

    private static class ModifyContext {
        String varName;

        ModifyContext(String varName) {
            this.varName = varName;
        }
    }
}

// 使用
ModifyContextStack contextStack = new ModifyContextStack();

public void writeModify(ModifyDescr modify, int drlLine) {
    contextStack.push(modify.getVarName());

    try {
        // 生成框架代码时，使用唯一变量名
        String fhVar = "__fh_" + modify.getVarName() + "_" + contextStack.getDepth();

        smapGen.markSynthetic();
        out.println("InternalFactHandle " + fhVar + " = drools.getFactHandle($" + modify.getVarName() + ");");

        // ... 其他代码 ...

    } finally {
        contextStack.pop();
    }
}
```

### 7.2 多行DRL语句

**场景**: DRL语句跨越多行

**DRL示例**:
```drl
rule "MultiLineStatement"
then
    System.out.println(
        "This is a very long message: " +
        $customer.getName() +
        " with ID: " +
        $customer.getId()
    );  // Lines 4-8
end
```

**问题**: 应该映射到哪一行？

**解决方案1**: 映射到第一行
```java
// 映射到DRL:4
smapGen.addMapping(4, javaLine, 1);
```

**解决方案2**: 映射到整个范围
```java
// 映射到DRL:4-8（使用RepeatCount）
smapGen.addMapping(4, javaLine, 5);  // 5行DRL映射到1行Java（反向1:N）
```

**推荐**: **方案1**（映射到第一行），因为：
- 简单直观
- 调试器会在第一行停住，用户可以看到整个语句
- 避免复杂的N:1映射

### 7.3 动态表达式

**场景**: DRL中使用动态求值的表达式

**DRL示例**:
```drl
rule "DynamicExpression"
then
    eval("$customer.setAge(18)");  // Line 4
end
```

**生成的Java代码**:
```java
public void execute(KnowledgeHelper drools, Customer $customer) {
    // 框架代码：创建求值器
    Evaluator eval = new Evaluator();

    // 框架代码：解析表达式
    Expression expr = eval.parse("$customer.setAge(18)");

    // 框架代码：执行表达式
    expr.evaluate(drools, $customer);
}
```

**问题**: 整个执行都是框架代码，没有直接的用户代码

**解决方案1**: 映射整个eval调用
```java
smapGen.addMapping(4, evalStartLine, evalLineCount);
```

**解决方案2**: 只映射eval()调用行
```java
// 框架代码
smapGen.markSynthetic();
out.println("Evaluator eval = new Evaluator();");

smapGen.markSynthetic();
out.println("Expression expr = eval.parse(\"...\");");

// 用户代码：映射到DRL:4
smapGen.addMapping(4, currentJavaLine, 1);
out.println("expr.evaluate(drools, $customer);");
```

**推荐**: **方案2**，只映射关键的执行行

### 7.4 异常处理

**场景**: 生成的Java代码包含try-catch

**生成的Java代码**:
```java
public void execute(KnowledgeHelper drools, Customer $customer) {
    try {  // Framework code
        $customer.setAge(18);  // User code - DRL:50
    } catch (Exception e) {  // Framework code
        drools.error("Failed to update customer: " + e.getMessage());
    }
}
```

**SMAP处理**:
```java
smapGen.markSynthetic();
out.println("try {");

smapGen.addMapping(50, currentJavaLine, 1);
out.println("    $customer.setAge(18);");

smapGen.markSynthetic();
out.println("} catch (Exception e) {");

smapGen.markSynthetic();
out.println("    drools.error(\"Failed to update customer: \" + e.getMessage());");

smapGen.markSynthetic();
out.println("}");
```

**调试体验**:
- 用户在DRL第50行设置断点
- 只会在`setAge`行停住
- 不会在try、catch、error调用处停住

### 7.5 注释中的代码

**场景**: DRL注释中包含看起来像代码的内容

**DRL示例**:
```drl
rule "CommentedCode"
then
    // $customer.setAge(18);  // Line 4 - 注释掉的代码
    $customer.setStatus("ACTIVE");  // Line 5
end
```

**处理**:
- 注释行（Line 4）不生成Java代码
- 只有Line 5生成代码并映射

**实现**: 在解析阶段过滤注释
```java
public List<Statement> parseRHS(String rhsCode) {
    // 使用JavaParser解析，自动忽略注释
    BlockStmt block = StaticJavaParser.parseBlock("{" + rhsCode + "}");

    // 只返回实际语句，注释被过滤
    return block.getStatements();
}
```

### 7.6 空规则

**场景**: RHS为空的规则

**DRL示例**:
```drl
rule "EmptyRule"
when
    $customer: Customer(age > 18)
then
    // 空的RHS
end
```

**生成的Lambda类**:
```java
public class LambdaConsequenceEmptyRule implements Block2<KnowledgeHelper, Customer> {
    @Override
    public void execute(KnowledgeHelper drools, Customer $customer) {
        // 空方法体
    }
}
```

**SMAP处理**:
```java
// 空规则不生成任何映射
public String generateSMAP() {
    if (lineMappings.isEmpty()) {
        // 可以选择不生成SMAP，或生成空的SMAP
        return null;
    }

    // ... 正常生成 ...
}
```

**建议**: 对于空规则，**不生成SMAP**（返回null），减少开销。

---

## 总结

本文档详细解释了DRL行号映射实现的关键场景：

1. **modify语句**: 完整的解析→生成→映射流程，重点是框架代码标记
2. **Lambda外化**: 从识别到SMAP嵌入的完整生命周期
3. **框架代码识别**: 多策略识别算法，确保用户代码可见性
4. **SMAP格式**: JSR-45规范的深入解析和验证工具
5. **调试器机制**: SMAP如何被IDE使用，实现源码级调试
6. **性能优化**: 从生成到编译的全方位优化策略
7. **边缘情况**: 嵌套、多行、异常等特殊场景处理

**关键要点**:
- ✅ 用户代码必须映射，框架代码必须隐藏
- ✅ 1:N映射所有Java行映射到同一DRL行
- ✅ Lambda类需要独立SMAP
- ✅ SMAP格式必须严格遵守JSR-45规范
- ✅ 性能开销应控制在10%以内

**下一步**:
- 开始Phase 1实施（基础设施扩展）
- 搭建测试环境（IDE调试器验证）
- 建立性能基线

---

**文档结束**
