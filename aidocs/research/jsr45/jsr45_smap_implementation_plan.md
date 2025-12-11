# JSR-45 SMAP实施方案

## 1. 概述

本方案旨在为Drools 8引入JSR-45 SMAP（Source Map）支持，实现DRL源码到Java字节码的标准化调试映射。

### 1.1 目标

- ✅ 在生成的.class文件中添加SourceDebugExtension属性
- ✅ 建立DRL行号到Java行号的精确映射
- ✅ 使IDE（IntelliJ IDEA、Eclipse）原生支持DRL调试
- ✅ 无需额外插件即可在DRL源文件中设置断点

### 1.2 收益

| 特性 | 无SMAP（当前） | 有SMAP（目标） |
|------|---------------|---------------|
| DRL断点支持 | ❌ 需要自定义插件 | ✅ IDE原生支持 |
| 调试定位 | ❌ 只能在Java代码 | ✅ 直接在DRL源文件 |
| 映射存储 | ❌ 外部JSON文件 | ✅ 内嵌在.class |
| 版本一致性 | ⚠️ 需要手动同步 | ✅ 随.class自动同步 |
| 标准化程度 | ❌ 自定义方案 | ✅ JVM官方标准 |

---

## 2. SMAP格式详解

### 2.1 基本格式

```smap
SMAP
生成的Java文件名.java
Stratum名称
*S Stratum名称
*F
+ 文件ID 源文件名
  源文件完整路径
*L
源行号[,行数]:Java起始行号[,重复次数]
*E
```

### 2.2 Drools的SMAP示例

假设DRL规则：

**order.drl (42-67行)**:
```drl
rule "Order Timeout Check"
when
    $order: Order(status == "PENDING",
                  createdTime < "2024-01-01")
then
    System.out.println("Order timeout: " + $order.getId());
    $order.setStatus("TIMEOUT");
    update($order);
end
```

**生成的Java代码 (RulesXXXRuleMethods0.java, 120-145行)**:
```java
public static Rule rule_OrderTimeoutCheck() {
    // when部分生成的代码: 120-135行
    Variable<Order> var_order = D.declarationOf(Order.class);
    // ... 约束代码 ...

    // then部分生成的代码: 136-145行
    return D.rule("Order Timeout Check")
        .build(D.on(var_order).execute(...));
}
```

**对应的SMAP**:
```smap
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 1 order.drl
  /Users/wusong/project/src/main/resources/rules/order.drl
*L
42,25:120
*E
```

**解读**：
- DRL文件ID=1，名称=order.drl
- DRL第42行开始，连续25行（42-66）
- 对应Java第120行开始
- 调试时：在order.drl:42设置断点 → 实际在.class的120行下断点

---

## 3. 实施架构

### 3.1 数据流

```
┌─────────────────────────────────────────────────────────────┐
│ Phase 1: 编译时收集映射信息                                    │
└─────────────────────────────────────────────────────────────┘
DRL解析 (RuleDescr)
    │ getLine() = 42
    │ getEndLine() = 67
    │ getResource().getSourcePath() = "order.drl"
    ↓
ModelGenerator.processRule
    │ 记录：DRL(order.drl, 42-67) ↔ 规则名(OrderTimeoutCheck)
    ↓
PackageModel.generateRulesInUnit
    │ 生成Java代码
    │ 分配方法到类：RulesXXXRuleMethods0
    ↓
JavaParser生成源码
    │ 获取Java行号：120-145（通过重新解析）
    ↓
存储LineMapping
    ├─ drlFile: "order.drl"
    ├─ drlStartLine: 42
    ├─ drlEndLine: 67
    ├─ javaClass: "RulesXXXRuleMethods0"
    ├─ javaMethod: "rule_OrderTimeoutCheck"
    ├─ javaStartLine: 120
    └─ javaEndLine: 145

┌─────────────────────────────────────────────────────────────┐
│ Phase 2: 编译后注入SMAP                                        │
└─────────────────────────────────────────────────────────────┘
JavaCompiler编译 → .class字节码
    ↓
SmapGenerator.generate(mappings)
    │ 生成SMAP文本
    ↓
ASM字节码操作
    │ ClassReader读取.class
    │ ClassVisitor拦截visitSource
    │ 注入SMAP到SourceDebugExtension
    ↓
修改后的.class文件（包含SMAP）

┌─────────────────────────────────────────────────────────────┐
│ Phase 3: 调试时使用                                            │
└─────────────────────────────────────────────────────────────┘
IDE调试器
    │ 用户在order.drl:42设置断点
    ↓
JDI API读取SMAP
    │ ReferenceType.sourceDebugExtension()
    ↓
解析SMAP
    │ DRL行42 → Java行120
    ↓
在字节码偏移量设置断点
    ↓
运行时触发 → IDE显示：order.drl:42暂停
```

### 3.2 核心组件

#### 组件1: LineMapping数据结构

```java
package org.drools.model.codegen.execmodel.debug;

public class LineMapping {
    private final String drlFile;           // DRL源文件路径
    private final String drlFileName;       // 文件名（用于SMAP）
    private final int drlStartLine;         // DRL起始行
    private final int drlEndLine;           // DRL结束行

    private final String javaClass;         // 生成的Java类全名
    private final String javaFileName;      // Java文件名（用于SMAP）
    private final int javaStartLine;        // Java起始行
    private final int javaEndLine;          // Java结束行

    // 构造函数、getter等
}
```

#### 组件2: SmapGenerator生成器

```java
package org.drools.model.codegen.execmodel.debug;

public class SmapGenerator {

    /**
     * 生成SMAP文本
     * @param javaFileName 生成的Java文件名（如RulesXXXRuleMethods0.java）
     * @param mappings 行号映射列表
     * @return SMAP文本
     */
    public static String generate(String javaFileName, List<LineMapping> mappings) {
        StringBuilder smap = new StringBuilder();

        // 头部
        smap.append("SMAP\n");
        smap.append(javaFileName).append("\n");
        smap.append("DRL\n");
        smap.append("*S DRL\n");

        // 文件段 (*F)
        smap.append("*F\n");
        Map<String, Integer> fileIds = new HashMap<>();
        int fileId = 1;

        for (LineMapping mapping : mappings) {
            if (!fileIds.containsKey(mapping.getDrlFile())) {
                fileIds.put(mapping.getDrlFile(), fileId);
                smap.append("+ ").append(fileId).append(" ")
                    .append(mapping.getDrlFileName()).append("\n");
                smap.append(mapping.getDrlFile()).append("\n");
                fileId++;
            }
        }

        // 行号映射段 (*L)
        smap.append("*L\n");

        // 按Java类分组
        Map<String, List<LineMapping>> byJavaClass = mappings.stream()
            .collect(Collectors.groupingBy(LineMapping::getJavaClass));

        for (Map.Entry<String, List<LineMapping>> entry : byJavaClass.entrySet()) {
            for (LineMapping mapping : entry.getValue()) {
                int fId = fileIds.get(mapping.getDrlFile());
                int drlLines = mapping.getDrlEndLine() - mapping.getDrlStartLine() + 1;

                // 格式: drlStartLine#fileId,lineCount:javaStartLine
                smap.append(mapping.getDrlStartLine())
                    .append("#").append(fId)
                    .append(",").append(drlLines)
                    .append(":").append(mapping.getJavaStartLine())
                    .append("\n");
            }
        }

        // 结束
        smap.append("*E\n");

        return smap.toString();
    }
}
```

#### 组件3: SmapInjector字节码注入器

```java
package org.drools.model.codegen.execmodel.debug;

import org.objectweb.asm.*;

public class SmapInjector {

    /**
     * 向.class文件注入SMAP
     * @param classBytes 原始字节码
     * @param smap SMAP文本
     * @return 修改后的字节码
     */
    public static byte[] inject(byte[] classBytes, String smap) {
        ClassReader cr = new ClassReader(classBytes);
        ClassWriter cw = new ClassWriter(cr, 0);

        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public void visitSource(String source, String debug) {
                // 用SMAP替换原有的debug参数（通常为null）
                super.visitSource(source, smap);
            }
        };

        cr.accept(cv, 0);
        return cw.toByteArray();
    }

    /**
     * 批量注入SMAP到多个类
     * @param compiledClasses 编译后的类字节码映射 (className -> bytecode)
     * @param mappingsByClass 映射分组 (className -> mappings)
     * @return 修改后的字节码映射
     */
    public static Map<String, byte[]> injectBatch(
            Map<String, byte[]> compiledClasses,
            Map<String, List<LineMapping>> mappingsByClass) {

        Map<String, byte[]> result = new HashMap<>();

        for (Map.Entry<String, byte[]> entry : compiledClasses.entrySet()) {
            String className = entry.getKey();
            byte[] originalBytes = entry.getValue();

            List<LineMapping> mappings = mappingsByClass.get(className);
            if (mappings != null && !mappings.isEmpty()) {
                // 生成这个类的SMAP
                String javaFileName = className.substring(className.lastIndexOf('.') + 1) + ".java";
                String smap = SmapGenerator.generate(javaFileName, mappings);

                // 注入SMAP
                byte[] modifiedBytes = inject(originalBytes, smap);
                result.put(className, modifiedBytes);
            } else {
                // 没有映射，保持原样
                result.put(className, originalBytes);
            }
        }

        return result;
    }
}
```

---

## 4. 集成点

### 4.1 Phase 1: 收集映射信息

#### 修改点1: ModelGenerator.processRule

```java
// 文件: drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/ModelGenerator.java

private static void processRule(PackageDescr packageDescr, RuleContext context) {
    PackageModel packageModel = context.getPackageModel();
    RuleDescr ruleDescr = context.getRuleDescr();

    // ... 原有逻辑 ...

    final String ruleMethodName = "rule_" + toId(ruleDescr.getName());
    MethodDeclaration ruleMethod = new MethodDeclaration(..., ruleMethodName);

    // ✅ 新增：记录DRL侧信息
    String unitName = context.getRuleUnitDescr() != null
        ? context.getRuleUnitDescr().getSimpleName()
        : DEFAULT_RULE_UNIT;
    int ruleIndex = context.getRuleIndex();

    // 创建临时映射对象（Java信息稍后填充）
    LineMapping.Builder mappingBuilder = LineMapping.builder()
        .drlFile(getDrlFilePath(ruleDescr))
        .drlFileName(getDrlFileName(ruleDescr))
        .drlStartLine(ruleDescr.getLine())
        .drlEndLine(ruleDescr.getEndLine())
        .ruleName(ruleDescr.getName());

    // 存储到PackageModel
    packageModel.registerLineMappingBuilder(unitName, ruleIndex, mappingBuilder);

    // 原有putRuleMethod调用
    packageModel.putRuleMethod(unitName, ruleMethod, ruleIndex);
}

// 辅助方法
private static String getDrlFilePath(RuleDescr ruleDescr) {
    if (ruleDescr.getResource() != null) {
        String path = ruleDescr.getResource().getSourcePath();
        if (path != null) return path;

        String name = ruleDescr.getResource().getSourceName();
        if (name != null) return name;
    }
    return "<dynamic-rule:" + ruleDescr.getName() + ">";
}

private static String getDrlFileName(RuleDescr ruleDescr) {
    String path = getDrlFilePath(ruleDescr);
    int lastSlash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
    return lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
}
```

#### 修改点2: PackageModel添加映射存储

```java
// 文件: drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModel.java

public class PackageModel {
    // ... 原有字段 ...

    // ✅ 新增：映射构建器存储
    private final Map<String, LineMapping.Builder> lineMappingBuilders = new ConcurrentHashMap<>();

    private static String mappingKey(String unitName, int ruleIndex) {
        return unitName + "#" + ruleIndex;
    }

    public void registerLineMappingBuilder(String unitName, int ruleIndex,
                                          LineMapping.Builder builder) {
        lineMappingBuilders.put(mappingKey(unitName, ruleIndex), builder);
    }

    public LineMapping.Builder getLineMappingBuilder(String unitName, int ruleIndex) {
        return lineMappingBuilders.get(mappingKey(unitName, ruleIndex));
    }

    public Collection<LineMapping> getAllLineMappings() {
        return lineMappingBuilders.values().stream()
            .map(LineMapping.Builder::build)
            .collect(Collectors.toList());
    }
}
```

#### 修改点3: generateRulesInUnit填充Java信息

```java
// 文件: PackageModel.java

private void generateRulesInUnit(String ruleUnitName, RuleUnitMembers ruleUnitMembers,
                                  BlockStmt rulesListInitializerBody, RuleSourceResult results,
                                  ClassOrInterfaceDeclaration rulesClass) {

    // ... 原有逻辑 ...

    Map<Integer, MethodDeclaration> ruleMethods = ruleUnitMembers.ruleMethods;

    int count = -1;
    Map<Integer, ClassOrInterfaceDeclaration> splitted = new LinkedHashMap<>();

    // ✅ 修改：使用entrySet遍历
    for (Map.Entry<Integer, MethodDeclaration> entry : ruleMethods.entrySet()) {
        int ruleIndex = entry.getKey();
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

        // ✅ 新增：填充Java侧信息
        LineMapping.Builder builder = getLineMappingBuilder(ruleUnitName, ruleIndex);
        if (builder != null) {
            String javaClassName = name + "." + rulesMethodClass.getNameAsString();
            String javaFileName = rulesMethodClass.getNameAsString() + ".java";

            builder.javaClass(javaClassName)
                   .javaFileName(javaFileName)
                   .javaMethod(methodName);

            // Java行号稍后通过重解析获取（见Phase 1.5）
        }

        // ... 原有逻辑 ...
    }
}
```

### 4.2 Phase 1.5: 获取Java行号

```java
// 新增文件: drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/JavaLineNumberExtractor.java

public class JavaLineNumberExtractor {

    /**
     * 从生成的Java源码中提取方法的行号
     * @param javaSource Java源码文本
     * @param methodName 方法名
     * @return 方法起始行号，如果未找到返回-1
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
        } catch (ParseException e) {
            // 记录警告，不影响主流程
            System.err.println("Failed to parse Java source for line number: " + e.getMessage());
        }

        return -1;
    }

    /**
     * 批量提取所有方法的行号
     * @param javaSource Java源码
     * @return 方法名 -> 行号的映射
     */
    public static Map<String, Integer> extractAllMethodLineNumbers(String javaSource) {
        Map<String, Integer> result = new HashMap<>();

        try {
            CompilationUnit cu = StaticJavaParser.parse(javaSource);

            cu.findAll(MethodDeclaration.class).forEach(md -> {
                String methodName = md.getNameAsString();
                int lineNumber = md.getBegin().map(pos -> pos.line).orElse(-1);
                if (lineNumber > 0) {
                    result.put(methodName, lineNumber);
                }
            });
        } catch (ParseException e) {
            System.err.println("Failed to parse Java source: " + e.getMessage());
        }

        return result;
    }
}
```

#### 集成到PackageModel.getRulesSource

```java
// 文件: PackageModel.java

public RuleSourceResult getRulesSource() {
    // ... 原有生成逻辑 ...

    RuleSourceResult results = new RuleSourceResult(cu);

    // ... 原有代码 ...

    // ✅ 新增：提取Java行号并回填
    for (CompilationUnit generatedCU : results.getModelClasses()) {
        String javaSource = generatedCU.toString();
        Map<String, Integer> methodLineNumbers =
            JavaLineNumberExtractor.extractAllMethodLineNumbers(javaSource);

        // 回填到mappingBuilders
        for (LineMapping.Builder builder : lineMappingBuilders.values()) {
            if (builder.getJavaMethod() != null) {
                Integer lineNumber = methodLineNumbers.get(builder.getJavaMethod());
                if (lineNumber != null && lineNumber > 0) {
                    builder.javaStartLine(lineNumber);
                }
            }
        }
    }

    return results;
}
```

### 4.3 Phase 2: 编译后注入SMAP

#### 修改点: JavaParserCompiler.compileAll

```java
// 文件: drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/JavaParserCompiler.java

public static Map<String, Class<?>> compileAll(
        BuildResultCollector resultAccumulator,
        ClassLoader classLoader,
        List<GeneratedClassWithPackage> classes,
        Collection<PackageModel> packageModels) {  // ✅ 新增参数

    MemoryFileSystem srcMfs = new MemoryFileSystem();
    MemoryFileSystem trgMfs = new MemoryFileSystem();

    String[] resources = writeModel(classes, srcMfs);
    CompilationResult resultCompilation =
        createDefaultCompiler().compile(resources, srcMfs, trgMfs, classLoader);

    if (resultCompilation.getErrors().length > 0) {
        // ... 错误处理 ...
        return Collections.emptyMap();
    }

    // ✅ 新增：收集所有映射并按类分组
    Map<String, List<LineMapping>> mappingsByClass = new HashMap<>();
    for (PackageModel pm : packageModels) {
        for (LineMapping mapping : pm.getAllLineMappings()) {
            mappingsByClass.computeIfAbsent(
                mapping.getJavaClass(), k -> new ArrayList<>()
            ).add(mapping);
        }
    }

    // ✅ 新增：注入SMAP到编译后的字节码
    if (!mappingsByClass.isEmpty()) {
        Map<String, byte[]> originalBytecodes = new HashMap<>();

        // 从trgMfs中提取所有编译后的.class
        for (String resource : resultCompilation.getErrors().length == 0
                ? resources : new String[0]) {
            String className = resource.replace('/', '.')
                .replace(".java", "");
            byte[] bytecode = trgMfs.getBytes(
                resource.replace(".java", ".class"));
            if (bytecode != null) {
                originalBytecodes.put(className, bytecode);
            }
        }

        // 批量注入SMAP
        Map<String, byte[]> modifiedBytecodes =
            SmapInjector.injectBatch(originalBytecodes, mappingsByClass);

        // 写回trgMfs
        for (Map.Entry<String, byte[]> entry : modifiedBytecodes.entrySet()) {
            String className = entry.getKey();
            byte[] bytecode = entry.getValue();
            String classFile = className.replace('.', '/') + ".class";
            trgMfs.write(classFile, bytecode);
        }
    }

    // ... 原有加载逻辑 ...
    return InternalTypeResolver.loadClasses(resultAccumulator, classLoader, trgMfs);
}
```

#### 调用点修改

```java
// 文件: drools-model/drools-model-compiler/src/main/java/org/drools/modelcompiler/CanonicalKieModule.java

public void afterKieBaseCreationComplete(...) {
    // ... 原有逻辑 ...

    // 编译时传入packageModels
    JavaParserCompiler.compileAll(
        resultCollector,
        classLoader,
        generatedClasses,
        packageModels  // ✅ 传入所有PackageModel
    );
}
```

---

## 5. 完整代码示例

### 5.1 LineMapping完整实现

```java
package org.drools.model.codegen.execmodel.debug;

public class LineMapping {
    private final String drlFile;
    private final String drlFileName;
    private final int drlStartLine;
    private final int drlEndLine;

    private final String javaClass;
    private final String javaFileName;
    private final String javaMethod;
    private final int javaStartLine;

    private final String ruleName;

    private LineMapping(Builder builder) {
        this.drlFile = builder.drlFile;
        this.drlFileName = builder.drlFileName;
        this.drlStartLine = builder.drlStartLine;
        this.drlEndLine = builder.drlEndLine;
        this.javaClass = builder.javaClass;
        this.javaFileName = builder.javaFileName;
        this.javaMethod = builder.javaMethod;
        this.javaStartLine = builder.javaStartLine;
        this.ruleName = builder.ruleName;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private String drlFile;
        private String drlFileName;
        private int drlStartLine;
        private int drlEndLine;

        private String javaClass;
        private String javaFileName;
        private String javaMethod;
        private int javaStartLine;

        private String ruleName;

        public Builder drlFile(String drlFile) {
            this.drlFile = drlFile;
            return this;
        }

        public Builder drlFileName(String drlFileName) {
            this.drlFileName = drlFileName;
            return this;
        }

        public Builder drlStartLine(int line) {
            this.drlStartLine = line;
            return this;
        }

        public Builder drlEndLine(int line) {
            this.drlEndLine = line;
            return this;
        }

        public Builder javaClass(String className) {
            this.javaClass = className;
            return this;
        }

        public Builder javaFileName(String fileName) {
            this.javaFileName = fileName;
            return this;
        }

        public Builder javaMethod(String methodName) {
            this.javaMethod = methodName;
            return this;
        }

        public Builder javaStartLine(int line) {
            this.javaStartLine = line;
            return this;
        }

        public Builder ruleName(String name) {
            this.ruleName = name;
            return this;
        }

        public String getJavaMethod() {
            return javaMethod;
        }

        public LineMapping build() {
            return new LineMapping(this);
        }
    }

    // Getters
    public String getDrlFile() { return drlFile; }
    public String getDrlFileName() { return drlFileName; }
    public int getDrlStartLine() { return drlStartLine; }
    public int getDrlEndLine() { return drlEndLine; }
    public String getJavaClass() { return javaClass; }
    public String getJavaFileName() { return javaFileName; }
    public String getJavaMethod() { return javaMethod; }
    public int getJavaStartLine() { return javaStartLine; }
    public String getRuleName() { return ruleName; }

    @Override
    public String toString() {
        return String.format("LineMapping[%s:%d-%d → %s.%s:%d]",
            drlFileName, drlStartLine, drlEndLine,
            javaClass, javaMethod, javaStartLine);
    }
}
```

### 5.2 测试用例

```java
package org.drools.model.codegen.execmodel.debug;

import org.junit.Test;
import static org.junit.Assert.*;

public class SmapGeneratorTest {

    @Test
    public void testSimpleSmap() {
        List<LineMapping> mappings = Arrays.asList(
            LineMapping.builder()
                .drlFile("/project/rules/order.drl")
                .drlFileName("order.drl")
                .drlStartLine(42)
                .drlEndLine(67)
                .javaClass("com.example.RulesXXXRuleMethods0")
                .javaFileName("RulesXXXRuleMethods0.java")
                .javaMethod("rule_OrderTimeoutCheck")
                .javaStartLine(120)
                .build()
        );

        String smap = SmapGenerator.generate("RulesXXXRuleMethods0.java", mappings);

        assertTrue(smap.contains("SMAP"));
        assertTrue(smap.contains("RulesXXXRuleMethods0.java"));
        assertTrue(smap.contains("DRL"));
        assertTrue(smap.contains("order.drl"));
        assertTrue(smap.contains("/project/rules/order.drl"));
        assertTrue(smap.contains("42#1,26:120"));  // 42起始，26行(42-67)，对应Java 120
    }

    @Test
    public void testMultipleFileSmap() {
        List<LineMapping> mappings = Arrays.asList(
            LineMapping.builder()
                .drlFile("/project/rules/order.drl")
                .drlFileName("order.drl")
                .drlStartLine(10)
                .drlEndLine(20)
                .javaStartLine(100)
                .build(),
            LineMapping.builder()
                .drlFile("/project/rules/customer.drl")
                .drlFileName("customer.drl")
                .drlStartLine(5)
                .drlEndLine(15)
                .javaStartLine(200)
                .build()
        );

        String smap = SmapGenerator.generate("RulesXXX.java", mappings);

        assertTrue(smap.contains("+ 1 order.drl"));
        assertTrue(smap.contains("+ 2 customer.drl"));
        assertTrue(smap.contains("10#1,11:100"));
        assertTrue(smap.contains("5#2,11:200"));
    }
}

public class SmapInjectorTest {

    @Test
    public void testInjectSmap() throws Exception {
        // 创建简单的测试类
        ClassWriter cw = new ClassWriter(0);
        cw.visit(V1_8, ACC_PUBLIC, "TestClass", null, "java/lang/Object", null);
        cw.visitSource("TestClass.java", null);  // 原始没有SMAP
        byte[] originalBytes = cw.toByteArray();

        // 注入SMAP
        String smap = "SMAP\nTestClass.java\nDRL\n*S DRL\n*F\n+ 1 test.drl\n*L\n1:1\n*E\n";
        byte[] modifiedBytes = SmapInjector.inject(originalBytes, smap);

        // 验证SMAP被注入
        ClassReader cr = new ClassReader(modifiedBytes);
        AtomicReference<String> extractedSmap = new AtomicReference<>();

        cr.accept(new ClassVisitor(ASM9) {
            @Override
            public void visitSource(String source, String debug) {
                extractedSmap.set(debug);
            }
        }, 0);

        assertEquals(smap, extractedSmap.get());
    }
}
```

---

## 6. 实施计划

### 6.1 阶段划分

#### 阶段1: 基础设施（1-2周）

**任务**：
- [ ] 创建debug包结构
- [ ] 实现LineMapping类
- [ ] 实现SmapGenerator
- [ ] 实现SmapInjector
- [ ] 实现JavaLineNumberExtractor
- [ ] 单元测试（测试覆盖率>90%）

**交付物**：
- `org.drools.model.codegen.execmodel.debug`包
- 完整的单元测试套件

#### 阶段2: 编译流程集成（2-3周）

**任务**：
- [ ] 修改ModelGenerator.processRule
- [ ] 修改PackageModel添加映射存储
- [ ] 修改generateRulesInUnit
- [ ] 集成JavaLineNumberExtractor
- [ ] 修改JavaParserCompiler.compileAll
- [ ] 集成测试

**交付物**：
- 完整的编译时映射收集
- SMAP注入功能

#### 阶段3: 验证与优化（1-2周）

**任务**：
- [ ] 端到端测试（编译DRL → 生成.class → 验证SMAP）
- [ ] IDE调试验证（IntelliJ IDEA、Eclipse）
- [ ] 性能测试（确保编译时间增加<5%）
- [ ] 边界情况测试（extends规则、模板、决策表）
- [ ] 文档编写

**交付物**：
- 完整的集成测试
- 性能基准报告
- 用户文档

### 6.2 时间表

| 阶段 | 周数 | 里程碑 |
|------|------|--------|
| 阶段1 | 1-2 | 基础设施完成，单元测试通过 |
| 阶段2 | 2-3 | 集成完成，能生成带SMAP的.class |
| 阶段3 | 1-2 | 验证完成，可发布 |
| **总计** | **4-7周** | **可生产发布** |

---

## 7. 验证方法

### 7.1 验证SMAP是否正确注入

```bash
# 使用javap查看.class文件
javap -verbose RulesXXXRuleMethods0.class | grep -A 20 SourceDebugExtension

# 或使用ASM工具
java -cp asm-9.5.jar:asm-util-9.5.jar \
  org.objectweb.asm.util.TraceClassVisitor \
  RulesXXXRuleMethods0.class
```

**预期输出**：
```
SourceDebugExtension:
SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 1 order.drl
  /project/rules/order.drl
*L
42#1,26:120
*E
```

### 7.2 IDE调试验证

#### IntelliJ IDEA测试步骤

1. **打开DRL文件** `order.drl`
2. **在第42行设置断点** (规则开始处)
3. **启动调试器**
4. **预期行为**：
   - ✅ 断点成功设置（不显示红色错误）
   - ✅ 运行到断点时，IDE暂停在`order.drl:42`
   - ✅ 调用栈显示DRL文件名和行号
   - ✅ 可以单步执行DRL规则

#### Eclipse测试步骤

类似IDEA，验证Eclipse的JDI调试器能正确识别SMAP。

### 7.3 编程方式验证

```java
import com.sun.jdi.*;

public class SmapVerifier {
    public static void verifySmap(VirtualMachine vm, String className)
            throws Exception {

        ReferenceType type = vm.classesByName(className).get(0);

        // 读取SMAP
        String smap = type.sourceDebugExtension();
        System.out.println("SMAP for " + className + ":");
        System.out.println(smap);

        // 验证映射
        List<Location> locations = type.allLineLocations();
        for (Location loc : locations) {
            int javaLine = loc.lineNumber();
            String sourceName = loc.sourceName();  // 应该返回DRL文件名
            int sourceLine = loc.lineNumber();     // 应该是DRL行号

            System.out.println(String.format(
                "Java line %d → Source %s:%d",
                javaLine, sourceName, sourceLine
            ));
        }
    }
}
```

---

## 8. 潜在挑战与解决方案

### 8.1 挑战1: Java行号获取不准确

**问题**：JavaParser重解析可能因为格式化问题导致行号偏移

**解决方案**：
- **方案A**: 在生成AST时就记录位置信息
  ```java
  ruleMethod.setBegin(new Position(lineNumber, 1));
  ```
- **方案B**: 使用ASM从编译后的.class读取LineNumberTable作为ground truth
- **验证**: 两种方法交叉验证，不一致时发出警告

### 8.2 挑战2: 多文件规则包含

**问题**：一个Java类可能包含来自多个DRL文件的规则（如RuleUnit）

**解决方案**：
- SMAP天然支持多文件映射（*F段可定义多个文件）
- SmapGenerator已支持多文件场景
- 按Java类分组时，一个类的SMAP会包含所有相关DRL文件

### 8.3 挑战3: 规则模板和决策表

**问题**：模板/决策表生成的DRL，用户期望映射到模板文件而非中间DRL

**选项**：
1. **映射到生成的DRL**（简单，但用户看不到源模板）
2. **映射到模板文件**（需要额外的模板→DRL行号映射）
3. **两层SMAP**（高级，支持stratum切换）

**推荐**：
- 阶段1：映射到生成的DRL
- 阶段2+：考虑两层SMAP或额外映射

### 8.4 挑战4: 性能影响

**关注点**：
- JavaParser重解析开销
- ASM字节码修改开销

**优化策略**：
- 并行处理：`parallelStream()`处理多个类
- 缓存：相同Java源码的解析结果缓存
- 条件开启：通过系统属性控制是否生成SMAP
  ```java
  boolean enableSmap = Boolean.getBoolean("drools.debug.smap.enabled");
  ```

---

## 9. 配置选项

### 9.1 系统属性

```java
// 启用/禁用SMAP生成（默认启用）
-Ddrools.debug.smap.enabled=true

// SMAP stratum名称（默认DRL）
-Ddrools.debug.smap.stratum=DRL

// 行号提取方式（javaparser|asm|both）
-Ddrools.debug.smap.lineNumberExtractor=javaparser

// 输出SMAP到文件用于调试
-Ddrools.debug.smap.outputDir=/tmp/smap-debug
```

### 9.2 编程API

```java
// CanonicalKieModuleConfiguration
KieModuleModel kieModule = ...;
kieModule.setProperty("drools.debug.smap.enabled", "true");
```

---

## 10. 文档与培训

### 10.1 开发者文档

- **SMAP技术原理**：JSR-45规范、SMAP格式
- **实施细节**：架构、数据流、关键类
- **扩展指南**：如何支持新的规则类型

### 10.2 用户文档

- **启用DRL调试**：如何确认SMAP已启用
- **IDE配置**：IntelliJ IDEA、Eclipse设置
- **调试教程**：断点、单步、查看变量
- **故障排查**：常见问题和解决方案

---

## 11. 下一步行动

### 立即开始（本周）

1. ✅ **Review本方案**：团队评审，确认技术路线
2. ✅ **创建分支**：`feature/jsr45-smap-support`
3. ✅ **搭建基础**：创建debug包，实现LineMapping
4. ✅ **第一个POC**：手动创建SMAP，验证IDE识别

### 短期目标（2周内）

1. ✅ 完成SmapGenerator和SmapInjector
2. ✅ 单元测试覆盖率>90%
3. ✅ 简单集成测试（单个DRL文件）

### 中期目标（1个月内）

1. ✅ 完整的编译流程集成
2. ✅ 端到端测试通过
3. ✅ IDE验证成功（IDEA + Eclipse）

### 长期目标（2-3个月内）

1. ✅ 生产就绪
2. ✅ 性能优化完成
3. ✅ 文档齐全
4. ✅ 发布到Drools主干

---

## 附录A: JSR-45规范参考

- [JSR-45官方规范](https://jcp.org/en/jsr/detail?id=45)
- [SMAP格式规范](https://docs.oracle.com/javase/8/docs/technotes/guides/jpda/sourcemap.html)
- [JDI API文档](https://docs.oracle.com/en/java/javase/11/docs/api/jdk.jdi/module-summary.html)

## 附录B: 参考实现

- **Groovy**: [GroovyClassLoader](https://github.com/apache/groovy/blob/master/src/main/java/org/codehaus/groovy/control/CompilationUnit.java)
- **Kotlin**: [KotlinCodegenFacade](https://github.com/JetBrains/kotlin/tree/master/compiler/backend/src/org/jetbrains/kotlin/codegen)
- **JSP**: [Jasper JSP编译器](https://tomcat.apache.org/tomcat-9.0-doc/jasper-howto.html)

---

**文档版本**: 1.0
**创建日期**: 2025-12-06
**作者**: Claude Code (AI Assistant)
**状态**: 待实施
