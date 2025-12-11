# Drools 8：规则到 JVM 字节码的流水线

## 总览
- Drools 8 的默认“可执行模型”路径是 **DRL → `PackageDescr` → Canonical Model → 生成的 Java 源码 → 内存编译成 `.class` → 加载到 `ProjectClassLoader`**，整个流程由 `CanonicalModelKieProject` 驱动。
- 编译走普通的 Java 编译器（`org.kie.memorycompiler.JavaCompiler`，JDK 或 Eclipse 实现），当前代码路径里没有使用 ByteBuddy 动态织入。

## 关键阶段与源码位置
1) **解析与包注册**  
   - 入口：`drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/CanonicalModelKieProject.java` 的 `createKnowledgeBuilder` 为每个 KieBase 创建 `ModelBuilderImpl`。  
   - 解析：`ModelBuilderImpl` 继承自 `KnowledgeBuilderImpl`，在 `doSecondBuildStep` 中串联编译阶段（`ModelMainCompilationPhase`）。初始阶段负责把 DRL 解析成 `PackageDescr`，注册 import/global、accumulate function 等。

2) **规则描述转 Canonical Model**  
   - 阶段：`ModelMainCompilationPhase` 顺序执行 `AccumulateFunctionCompilationPhase`、`FunctionCompilationPhase`、`GlobalCompilationPhase`、`RuleValidator` 等。  
   - 核心：`ModelGeneratorPhase` 调用 `ModelGenerator.generateModel`（`drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/ModelGenerator.java`），将 `RuleDescr`/`PatternDescr` 访问成 `org.drools.model.Rule` 所需的 JavaParser AST。  
   - `RuleContext` 与 `DRLIdGenerator` 给每个约束分配 `exprId`，`AbstractExpressionBuilder#indexConstraint` 将约束文本与规则名/文件名登记到 `PackageModel` 的 `PredicateInformation` 表，用于后续异常信息和（潜在的）调试映射。

3) **生成 Java 源码**  
   - `SourceCodeGenerationPhase` 触发 `PackageSources.dumpSources`。`PackageModelWriter` 负责把 Canonical Model 渲染成 CompilationUnit：  
     - 规则主体：`RuleWriter`（可外部化 lambda，`ExecModelLambdaPostProcessor` 会把 lambda 换成 `MaterializedLambda*` 类并带上 `predicateInformation()`）。  
     - 声明类型、accumulate 类、RuleUnit 辅助类等由对应的 writer 生成。  
   - 生成物打包为 `GeneratedFile` 列表（含 main 规则类、每条规则类、一系列 lambda 类、域模型 metadata 等）。

4) **内存编译为字节码**  
   - `CanonicalModelKieProject.writeProjectOutput` 将上述源码写入 `MemoryFileSystem`（`ModelWriter`），并生成聚合入口 `ProjectModel` 源码（`ModelSourceClass`）。  
   - 编译：`JavaParserCompiler.getCompiler().compile(...)`（`drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/JavaParserCompiler.java`）调用 `org.kie.memorycompiler.JavaCompiler` 把 `srcMfs` 编译到 `trgMfs`。`ProjectClassLoader` 可选择把生成的字节码持久化到自身缓存。

5) **运行时装配与执行**  
   - `CanonicalKieModule`（`drools-model/drools-model-compiler/src/main/java/org/drools/modelcompiler/CanonicalKieModule.java`）加载编译好的 `ProjectModel`，拿到 `Model` 列表并构建 `InternalKnowledgeBase`。  
   - 规则执行时的约束实现大多是生成的 `LambdaConstraint`/`MaterializedLambdaPredicate`，其中可通过 `PredicateInformation` 回看规则名和来源文件。

## 规则级别调试的可行性
- **不改源码即可做的事**：使用 `AgendaEventListener` / `RuleRuntimeEventListener` 监听匹配、激活和执行事件，能得到规则名、包名和 Fact 上下文，但拿不到 DRL 源文件行号。`PredicateInformation` 目前仅携带规则名与文件名，异常时会使用它改善报错信息。
- **需要源码改动的部分**：生成的 Java 源码在构造 AST 时基本丢失 DRL 行号，只有 `exprId → (规则名, 文件名, 约束文本)` 这层映射。若要做到“命中规则或约束时精确回跳到 DRL 行”，需要把位置信息贯穿到生成物里：
  1. 在 `AbstractExpressionBuilder#indexConstraint` 侧取得 `RuleDescr`/`BaseDescr` 的行列信息，并扩展 `PredicateInformation` 或新增结构保存它。  
  2. 在 `ExecModelLambdaPostProcessor` / `MaterializedLambdaPredicate` 生成的 lambda 类中，把上述位置信息序列化（如增加字段或在 `predicateInformation()` 返回值里带行列）。  
  3. 运行时在 `LambdaConstraint` 里暴露这些信息，或在事件监听器中读取 `PredicateInformation` 以映射回 DRL。

## 关于“在生成的 bytebuddy code 上加锚点”
- 当前流水线并不产生 ByteBuddy 字节码，而是生成 Java 源再由内存编译器产出 `.class`。如果想用 Java Agent/ByteBuddy 织入锚点，目标应是这些生成的类（如 `LambdaPredicateXXXX`、规则类、`ProjectModel`），可在加载时基于类名/`predicateInformation()` 里暴露的 `exprId` 进行增强。
- 更稳妥的方式是直接修改上述代码生成点，内嵌你需要的锚点或调试回调，而不是事后再去 patch 编译产物。
