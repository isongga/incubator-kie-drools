让我们来分析 PackageModel 这个类。

PackageModel 是什么？

从类的结构来看，PackageModel 是整个 DRL 包（package）的模型容器，它存储了编译 过程中的所有元数据。

核心职责

public class PackageModel {
// 包名
private final String name;

      // 各种元数据
      private final Set<String> imports;                    // 导入的类
      private final Map<String, Type> globals;              // 全局变量
      private final List<MethodDeclaration> functions;      // 函数声明
      private final Map<String, QueryDefWithType> queries;  // 查询定义
      private final Set<Class<?>> domainClasses;           // 领域类

      // ... 还有很多其他信息
}

类比：如果把 Drools 编译过程比作建房子，PackageModel 就是施工图纸的总档案，存 储了所有需要的设计信息。

  ---
我的修改：添加 RHS 行号注册表

1. 新增字段（第 176-177 行）

// JSR-45 debugging support: RHS line number mappings                         
private final Map<String, org.drools.model.codegen.execmodel.debug.RHSLineInfo> rhsLineInfoMap
= new ConcurrentHashMap<>();

含义：
- Key: ruleId（规则的唯一标识，如 "rule_OrderRule"）
- Value: RHSLineInfo（该规则 RHS 的行 号信息）
- 线程安全：用 ConcurrentHashMap，因为编译可能并行处理

2. 新增方法（第 240-267 行）

方法 1: 注册行号信息

/**
* Register RHS line information for a rule (JSR-45 debugging support).
*
* @param ruleId Unique rule identifier (e.g., "rule_OrderRule")
* @param lineInfo Line number information for RHS                            
  */
  public void registerRHSLineInfo(String ruleId, RHSLineInfo lineInfo) {        
  rhsLineInfoMap.put(ruleId, lineInfo);
  }

何时调用：在 Stage 2（ModelGenerator）提取规则行号后调用。

示例：
// ModelGenerator.java
RHSLineInfo lineInfo = new RHSLineInfo(
"OrderRule",              // 规则 名                                      
"order.drl",              // DRL  文件路径                                
10,                       // RHS  起始行（then 关键字所在行）             
15                        // RHS  结束行（end 关键字所在行）              
);

packageModel.registerRHSLineInfo("rule_OrderRule", lineInfo);

方法 2: 查询行号信息

/**
* Get RHS line info for a rule (JSR-45 debugging support).
*
* @param ruleId Unique rule identifier
* @return RHS line information, or null if not found                         
  */
  public RHSLineInfo getRHSLineInfo(String ruleId) {                            
  return rhsLineInfoMap.get(ruleId);
  }

何时调用：在 Stage 3（PackageModelWriter）生成代码时查询。

示例：
// PackageModelWriter.java
for (Rule rule : packageModel.getRules()) {
String ruleId = "rule_" + rule.getName();
RHSLineInfo lineInfo = packageModel.getRHSLineInfo(ruleId);  // ← 查询

      if (lineInfo != null) {
          // 使用 lineInfo 生成 SMAP 映 射                                      
          smapGen.addMapping(
              lineInfo.getDrlStartLine(),  // DRL 起始行
              javaLine,                     // Java 行号
              1
          );
      }
}

方法 3: 获取所有行号信息

/**
* Get all RHS line info (JSR-45 debugging support).
*
* @return Map of ruleId -> RHSLineInfo                                       
  */
  public Map<String, RHSLineInfo> getAllRHSLineInfo() {                         
  return Collections.unmodifiableMap(rhsLineInfoMap);
  }

何时调用：在 PackageModelWriter 需要为所有规则生成 SMAP 时。

示例：
// PackageModelWriter.java
Map<String, RHSLineInfo> allLineInfo = packageModel.getAllRHSLineInfo();

for (RHSLineInfo lineInfo : allLineInfo.values()) {
System.out.println("Rule: " + lineInfo.getRuleName() +
", File: " + lineInfo.getDrlFilePath() +
", Lines: " + lineInfo.getDrlStartLine() + "-" + lineInfo.getDrlEndLine());
}

  ---
为什么需要这个注册表？

问题：行号信息的断层

回顾 DRL 编译的 4 个阶段：

Stage 1: DRL → PackageDescr
✅ RuleDescr.getLine() = 10, getEndLine() = 15

Stage 2: PackageDescr → Canonical Model
❌ Rule 对象没有行号字段！

Stage 3: Canonical Model → Java Source
❌ 无法知道规则对应 DRL 第几行

PackageModel 充当了"桥梁"，连接 Stage 2 和 Stage 3：

Stage 2 (ModelGenerator):
RuleDescr.getLine() → 创建 RHSLineInfo → packageModel.registerRHSLineInfo()

Stage 3 (PackageModelWriter):
packageModel.getRHSLineInfo() → 获取行号 → 生成 SMAP

数据流示意图

┌─────────────────────────────────────────────┐
│  Stage 2: ModelGenerator                    │
│                                              │
│  RuleDescr ruleDescr;                        │
│  int startLine = ruleDescr.getLine();       │ ← 从 AST 提取
│  int endLine = ruleDescr.getEndLine();      │
│                                              │
│  RHSLineInfo info = new RHSLineInfo(...);   │
│                                              │
│  packageModel.registerRHSLineInfo(          │ ← 存入 PackageModel
│      "rule_OrderRule", info                 │
│  );                                          │
└─────────────────────────────────────────────┘
↓
[ PackageModel ]
rhsLineInfoMap
↓
┌─────────────────────────────────────────────┐
│  Stage 3: PackageModelWriter                │
│                                              │
│  RHSLineInfo info = packageModel            │ ← 从 PackageModel 读取
│      .getRHSLineInfo("rule_OrderRule");     │
│                                              │
│  if (info != null) {                        │
│      smapGen.addMapping(                    │ ← 用于生成 SMAP
│          info.getDrlStartLine(),            │
│          javaLine, 1                        │
│      );                                     │
│  }                                           │
└─────────────────────────────────────────────┘

  ---
PackageModel 的其他关键功能

1. 约束信息注册（第 1044-1057 行）

// LHS 约束的行号映射
private final Map<String, PredicateInformation> allConstraintsMap = new ConcurrentHashMap<>();

public void indexConstraint(String exprId, String constraint, String ruleName, String ruleFileName) {                 
allConstraintsMap.compute(exprId, (key, info) -> {
if (info == null) {
return new PredicateInformation(constraint, ruleName, ruleFileName);
} else {
info.addRuleNames(ruleName, ruleFileName);
return info;
}
});
}

对比：
- allConstraintsMap → 存储 LHS 约束的 信息（when 条件）
- rhsLineInfoMap → 存储 RHS 行号的信息（then 动作）

2. Lambda 类注册（第 236-238 行）

private final Map<String, CreatedClass> lambdaClasses = new ConcurrentHashMap<>();

public Map<String, CreatedClass> getLambdaClasses() {                         
return lambdaClasses;
}

用途：管理外化的 Lambda 类，后续需要为这些类生成独立 SMAP。

  ---
Review 要点

Review 这个文件时，重点检查：

✅ 1. 字段命名是否清晰

// ✅ 好的命名
private final Map<String, RHSLineInfo> rhsLineInfoMap;

// ❌ 不好的命名
private final Map<String, RHSLineInfo> lineInfos;  // 不够具体

✅ 2. 线程安全

// ✅ 使用 ConcurrentHashMap，支持并发 编译                                    
private final Map<String, RHSLineInfo> rhsLineInfoMap = new ConcurrentHashMap<>();

为什么需要线程安全？看第 783 行：
ruleMethodsInUnit.parallelStream().forEach(...)  // 并行处理规则

✅ 3. 返回值是否防御性复制

// ✅ 返回不可修改的视图，防止外部修改
public Map<String, RHSLineInfo> getAllRHSLineInfo() {                         
return Collections.unmodifiableMap(rhsLineInfoMap);
}

✅ 4. Javadoc 注释

/**
* Register RHS line information for a rule (JSR-45 debugging support).
*
* @param ruleId Unique rule identifier (e.g., "rule_OrderRule")
* @param lineInfo Line number information for RHS                            
  */

注释清晰说明了参数含义和示例。

✅ 5. 是否有空指针风险

public RHSLineInfo getRHSLineInfo(String ruleId) {                            
return rhsLineInfoMap.get(ruleId);  // ✅ 可能返回 null，调用方需要检查
}

调用方正确处理了 null：
RHSLineInfo lineInfo = packageModel.getRHSLineInfo(ruleId);
if (lineInfo != null) {  // ✅ 检查 null                                       
// ...
}

  ---
总结

PackageModel 的角色：
- 📦 容器：存储编译过程中的所有元数据
- 🌉 桥梁：连接编译的不同阶段（传递行 号信息）
- 🗂️ 注册中心：管理规则、约束、Lambda 类等信息

我的修改：
- ➕ 添加 rhsLineInfoMap 字段（存储 RHS 行号）
- ➕ 添加 3 个方法（注册、查询、获取所 有）
- 🎯 目的：让 Stage 3 能获取到 Stage 1 的行号信息

修改量：非常小，只有 25 行左右，逻辑简单清晰。
