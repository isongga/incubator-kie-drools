# 1 先捋清 exec-model 的编译链
## 1.1 从 DRL 到 PackageModel
主要类和方法：
```
org.drools.model.codegen.execmodel.PackageModel
org.drools.model.codegen.execmodel.generator.ModelGenerator
org.drools.model.codegen.execmodel.JavaParserCompiler
```

流程大致是这样：
1. PackageModel.initPackageModel(...)
   把 package 的 import / global / window / function 等塞到 PackageModel 里。

2. ModelGenerator.generateModel(...)：真正吃 PackageDescr / RuleDescr 的地方：
```
public static void generateModel(
    TypeDeclarationContext typeDeclarationContext,
    BuildResultCollector resultCollector,
    InternalKnowledgePackage pkg,
    PackageDescr packageDescr,
    PackageModel packageModel) {

    if (!packageDescr.getRules().isEmpty()) {
        packageModel.addRuleUnits(
            processRules(typeDeclarationContext, resultCollector, packageDescr, packageModel, pkg.getTypeResolver())
        );
    }
}

```

3. processRules(...) 里循环 packageDescr.getRules()，为每条规则创建 RuleContext，再调用 processRuleDescr(context, packageDescr)。

4. processRule(...) 是关键：

从 RuleDescr 里拿到 LHS / RHS，构建 ModelGeneratorVisitor 访问 LHS，最后生成一个 MethodDeclaration ruleMethod：

生成的方法名固定为：
```
final String ruleMethodName = "rule_" + toId(ruleDescr.getName());
MethodDeclaration ruleMethod = new MethodDeclaration(..., ruleMethodName);
```

最后通过
```
packageModel.putRuleMethod(
    ruleUnitDescr != null ? ruleUnitDescr.getSimpleName() : DEFAULT_RULE_UNIT,
    ruleMethod,
    context.getRuleIndex()
);

```
把**“规则索引 + 规则方法 AST”**丢进 PackageModel。

这里的 RuleDescr 是 DRL AST，继承自 BaseDescr，你可以拿到 getLine() / getEndLine() / getResource() —— 也就是 DRL 的行号和来源文件。

## 1.2 从 PackageModel 到 Java 源

PackageModel.getRulesSource() 把刚刚收集的 rule methods 组织成真正的 Java 源文件：

1/ 创建 CompilationUnit cu，包名为 name。

2/ 新建 class <Rules + UUID>，实现 org.drools.model.Model。

3/ 把各种字段（globals, typeMetaDatas, window 引用等）塞进去。

4/ 最后调用 generateRulesInUnit(...) 把规则方法拆分到一个或者多个 RulesXxx 类里：

```
private void generateRulesInUnit(String ruleUnitName,
                                 RuleUnitMembers ruleUnitMembers,
                                 BlockStmt rulesListInitializerBody,
                                 RuleSourceResult results,
                                 ClassOrInterfaceDeclaration rulesClass) {
    results.withModel(name + "." + ruleUnitName, name + "." + rulesClass.getNameAsString());
    Collection<MethodDeclaration> ruleMethodsInUnit = ruleUnitMembers != null ? ruleUnitMembers.ruleMethods.values() : null;
    ...
    createAndAddGetRulesMethod(rulesClass);
    ...
    Map<Integer, ClassOrInterfaceDeclaration> splitted = new LinkedHashMap<>();
    for (MethodDeclaration ruleMethod : ruleMethodsInUnit) {
        String methodName = ruleMethod.getNameAsString();
        ClassOrInterfaceDeclaration rulesMethodClass = splitted.computeIfAbsent(...);
        rulesMethodClass.addMember(ruleMethod);
        ...
        rules.addArgument(new MethodCallExpr(new NameExpr(rulesMethodClass.getNameAsString()), methodName));
    }
    ...
}

```

这里有几个点对你后面做映射非常关键：

ruleMethodsInUnit 是前面 putRuleMethod 存进来的 MethodDeclaration；

rulesMethodClass.getNameAsString() 是承载具体 rule 方法的 class 名（可能被拆分成许多 RulesRuleMethodsX 或 Rules_<ruleName>）。


## 1.3 从 Java 源到字节码

JavaParserCompiler.compileAll(...) 负责把 GeneratedClassWithPackage 列表编译成 class：

```
public static Map<String, Class<?>> compileAll(
        BuildResultCollector resultAccumulator,
        ClassLoader classLoader,
        List<GeneratedClassWithPackage> classes) {

    MemoryFileSystem srcMfs = new MemoryFileSystem();
    MemoryFileSystem trgMfs = new MemoryFileSystem();

    String[] resources = writeModel(classes, srcMfs);
    CompilationResult resultCompilation =
        createDefaultCompiler().compile(resources, srcMfs, trgMfs, classLoader);
    ...
}

```

writeModel(...) 会把每个 GeneratedClassWithPackage 里的 TypeDeclaration generatedClass 用 toPojoSource pretty print 成字符串写入 srcMfs：

```
final String varsSourceName =
    String.format("src/main/java/%s/%s.java", folderName, generatedClass.getName());
srcMfs.write(varsSourceName,
    toPojoSource(pkgName, generatedPojo.getImports(), generatedPojo.getStaticImports(), generatedClass)
        .getBytes());

```

这一步之后，Javac/Eclipse Compiler 会生成带 LineNumberTable 的标准 Java class，你可以通过 JDI 拿到 className + lineNumber → Java 源行号。

# 2. 规则级行号映射：最实用、改动最小的方案

你可以先做一个规则级别的 mapping（即：把“当前执行的 rule / then block”映射回 DRL 中这条 rule 的起始行号），这对日常 debug 已经很够用了，而且用现有结构很好落地。

## 2.1 在 PackageModel 里挂一个 RuleSourceInfo

在 PackageModel 里加一个结构体和 map，例如：
```
public static class RuleSourceInfo {
    public final String unitName;        // DEFAULT_RULE_UNIT 或 RuleUnit 名
    public final int ruleIndex;         // context.getRuleIndex()
    public final String ruleName;       // RuleDescr.getName()
    public final String drlSource;      // Resource.getSourcePath() or getSourceName()
    public final int drlStartLine;      // RuleDescr.getLine()
    public final int drlEndLine;        // RuleDescr.getEndLine()
    // 下面这些是生成 Java 后填的：
    public String javaClassName;        // e.g. "com.example.rules.Rules_xxxRuleMethods0"
    public String javaMethodName;       // "rule_orderTimeout"
    public String javaFilePath;         // "src/main/java/.../Rules_xxxRuleMethods0.java"
    public int javaStartLine;           // 方法在 Java 源中的起始行号（可选）
}

```

再加一个字段：

```
private final Map<String, RuleSourceInfo> ruleSourceInfos = new ConcurrentHashMap<>();

// key 可以简单用 unitName + "#" + ruleIndex
private static String key(String unitName, int ruleIndex) {
    return unitName + "#" + ruleIndex;
}

public void registerRuleSourceInfo(String unitName, int ruleIndex, RuleSourceInfo info) {
    ruleSourceInfos.put(key(unitName, ruleIndex), info);
}
public Map<String, RuleSourceInfo> getRuleSourceInfos() {
    return ruleSourceInfos;
}

```

## 2.2 在 ModelGenerator.processRule 中注册 DRL 侧信息

在 ModelGenerator.processRule(...) 里，你已经拿到了 RuleDescr：

```
private static void processRule(PackageDescr packageDescr, RuleContext context) {
    PackageModel packageModel = context.getPackageModel();
    RuleDescr ruleDescr = context.getRuleDescr();
    ...
    final String ruleMethodName = "rule_" + toId(ruleDescr.getName());
    MethodDeclaration ruleMethod = new MethodDeclaration(..., ruleMethodName);
    ...
    packageModel.putRuleMethod(..., ruleMethod, context.getRuleIndex());
}

```

你可以在 putRuleMethod 调用之前新增一段：
```
RuleSourceInfo info = new RuleSourceInfo(
    context.getRuleUnitDescr() != null ? context.getRuleUnitDescr().getSimpleName() : DEFAULT_RULE_UNIT,
    context.getRuleIndex(),
    ruleDescr.getName(),
    ruleDescr.getResource() != null ? ruleDescr.getResource().getSourcePath() : "<unknown>",
    ruleDescr.getLine(),
    ruleDescr.getEndLine()
);
packageModel.registerRuleSourceInfo(info.unitName, info.ruleIndex, info);

// 然后照旧调用 putRuleMethod
packageModel.putRuleMethod(info.unitName, ruleMethod, info.ruleIndex);

```

这样一来，每条规则在 DRL 里的“源位置信息”已经全部挂在 PackageModel.ruleSourceInfos 里了。


## 2.3 在 generateRulesInUnit 里填 Java 侧 class / method 信息

还记得 generateRulesInUnit 里是按 ruleMethodsInUnit 遍历的：

```
Collection<MethodDeclaration> ruleMethodsInUnit = ruleUnitMembers != null ? ruleUnitMembers.ruleMethods.values() : null;
...
for (MethodDeclaration ruleMethod : ruleMethodsInUnit) {
    String methodName = ruleMethod.getNameAsString();
    ClassOrInterfaceDeclaration rulesMethodClass = splitted.computeIfAbsent(...);
    rulesMethodClass.addMember(ruleMethod);
    ...
}

```

你可以在这里反向查出 ruleIndex，很简单：

ruleUnitMembers.ruleMethods 是 Map<Integer, MethodDeclaration>

你遍历的是 values()，可以在前面把它变成 entrySet()，或者在进入循环之前先构造一个 Map<MethodDeclaration, Integer> 的反向索引。

示意修改：

```
Map<MethodDeclaration, Integer> reverseIndex = new IdentityHashMap<>();
ruleUnitMembers.ruleMethods.forEach((idx, md) -> reverseIndex.put(md, idx));

for (MethodDeclaration ruleMethod : ruleMethodsInUnit) {
    String methodName = ruleMethod.getNameAsString();
    ClassOrInterfaceDeclaration rulesMethodClass = splitted.computeIfAbsent(...);

    // 先记录 class/method 信息
    int ruleIndex = reverseIndex.get(ruleMethod);
    RuleSourceInfo info = ruleSourceInfos.get(key(ruleUnitName, ruleIndex));
    if (info != null) {
        info.javaClassName = name + "." + rulesMethodClass.getNameAsString();
        info.javaMethodName = methodName;
        info.javaFilePath = "src/main/java/" +
            name.replace('.', '/') + "/" +
            rulesMethodClass.getNameAsString() + ".java";
        // javaStartLine 可以晚点再填（见下）
    }

    rulesMethodClass.addMember(ruleMethod);
    ...
}

```

至此，你已经有了 (drlSource, drlStartLine, drlEndLine) ↔ (javaClassName, javaMethodName) 的一一映射。


## 2.4 Java 源行号（可选的增强）

精确到 Java 行号有点 tricky，因为：

你用 JavaParser AST 拼 Class，然后再用 DefaultPrettyPrinter 打印；

默认情况下，AST 上是没有位置信息的（getBegin()/getEnd() 为 empty）。

一个比较务实的做法是：

1/ 在 JavaParserCompiler.toPojoSource(...) 里，把 pretty-printed 源码的每一行分割出来；

2/ 用一个稳定的 marker 去找方法起始行，比如：

```java
"public static org.drools.model.Rule " + methodName + "("
```

或者直接查 ruleMethodName 之前你设置过的 Javadoc：

```java
ruleMethod.setJavadocComment(" Rule name: " + ruleDescr.getName() + " ");

```

3/ 找到行号之后，把它回写到 RuleSourceInfo 里（可以用一个回调或一个全局 map）。

这种做法不改编译器，只在源码生成阶段做简单字符串分析，足够稳定且容易实现。


# 3. 怎么在 IDE / agent 里用这套 mapping？

有了上面的 RuleSourceInfo map，你可以在编译结束后导出一个 mapping.json：

```java
{
  "com.example.rules.RulesUUID_0#rule_orderTimeout": {
    "drl": "rules/order.drl",
    "drlStart": 42,
    "drlEnd": 67,
    "javaClass": "com.example.rules.RulesUUIDRuleMethods0",
    "javaMethod": "rule_orderTimeout",
    "javaFile": "src/main/java/com/example/rules/RulesUUIDRuleMethods0.java",
    "javaStart": 120
  }
}

```

然后你的 IDEA 插件 / javaagent 做两件事：

1. JDI 侧

拿到当前 Location loc：loc.declaringType().name() + loc.method().name()；

用 className + "#" + methodName 作为 key 查 mapping；

在 UI 里展示成「当前执行：order.drl:42」。

2. breakpoint 侧（IDEA 插件）

用户在 order.drl:42 点下断点时，你用 mapping 反查出对应的 javaClass/javaMethod/javaLine；

实际在 Java 源文件 / class 上插一个 breakpoint。


这种方案的优点是——完全不需要改 JVM 字节码结构，不需要玩 JSR-45 的 SourceDebugExtension，也不和 javac 深度耦合，对 Drools 源码的侵入仅限于 exec-model 这一块。

# 4. 如果你想做到“表达式级”（约束 / then 里每一行）的映射

这一层会复杂一些，但是 Drools 已经给了你两个非常重要的 hook：

DRLIdGenerator exprIdGenerator 和 PredicateInformation（PackageModel.allConstraintsMap）

lambda 编译相关的 CreatedClass / lambdaClasses。

大致思路：

1. 在 DRL parser / ConstraintParser 阶段

每解析出一个约束表达式 (DrlxParseResult)，都会分配一个 exprId；

你可以把 exprId → (drlSource, startLine, endLine) 塞进 PredicateInformation，Drools 部分已经这么做了一部分；

再把它塞进 PackageModel.allConstraintsMap。

2. 在 lambda 编译阶段

相关代码在：

org.drools.model.codegen.execmodel.util.lambdareplace.CreatedClass

PackageModel.lambdaClasses 等。

你可以扩展 CreatedClass 增加一个 exprId 字段：
```java
public class CreatedClass {
    private final String className;
    private final String methodName;
    private final String exprId;   // 新增
    ...
}

```

并在构造 CreatedClass 时，把对应约束的 exprId 传进来。

3. 生成 mapping

编译完成后，你手里就有：

从 PredicateInformation 得到：exprId → (drlSource, drlLine)；

从 CreatedClass 得到：exprId → (javaClassName, javaMethodName)；

可选再加 javaLine（同 2.4 源码扫描的手法）。

最终形成：“约束级/表达式级” 的双向映射。

4. IDE 里的使用方式

当你在 then 里执行到某个 lambda（Constraint / RHS 里的 Java 代码），JDI 给你的是 (className, methodName, line)；

你用 (className, methodName) 反查 exprId，再映射到 DRL 的 (drlFile, drlLine)；

UI 可以做到：step 时在 DRL 文件里跳光标，而不是在 exec-model 的 Java 文件里。

### 4.x RHS 行号获取的两种思路对比

- **改解析器打标记**：在 DRL parser 里给 RHS 源码注入行号标记或 AST 节点。优点是行号与原始 DRL 最一致，经典/exec 两条链都能用；缺点是要动语法、DSL/模板入口，必须保证标记不破坏 Java/MVEL 语义，改动面大、兼容风险高。
- **exec-model 侧 exprId/后置解析**：保持 parser 不变，RHS 由 exec-model 再次解析/切分，给每个表达式分配 exprId 并映射到 DRL 行；生成的 Java/lambda 带回 exprId→Java 位置。优点是改动集中在 exec-model，风险低；缺点是经典引擎无细粒度行号，行号精度取决于后置解析。

# 5. 其他资产的行号覆盖（function / declared type 等）

- **function**：`FunctionDescr` 在 DRL 解析时有起止行号，但函数体内部未分行。可在生成函数的 Java 源时记录 `drlStartLine`，并可选在 Java 源里用 marker 搜索方法起始行，形成 `functionName ↔ drlLine ↔ javaClass/javaLine` 的映射。
- **Declared Type (`declare ... end`)**：`TypeDeclarationDescr`/`TypeFieldDescr` 带声明行号。可以在 `DeclaredTypeCompilationPhase` / `POJOGenerator` 里把 DRL 行号与生成的 POJO 类名、字段所在 Java 行建立对应关系，便于在类型定义上设断点或跳转。
- **规则**：前文已覆盖规则级和表达式级（LHS 约束 + RHS 语句）。
- **其他声明**：如 `window`、`entry-point`、`accumulate function`、`query` 等也有对应的 `Descr` 对象带行号，若需要调试跳转，可用与函数类似的方式在生成/注册阶段记录 DRL 行号 ↔ Java/元数据的映射。

建议按需求优先级落地：先保证规则级/表达式级；如需要在调试中跳转 function/declared type，再在生成阶段补充对应映射。
