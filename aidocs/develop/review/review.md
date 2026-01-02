好的！我给您规划一个符合代码执行流程的 review 顺序，分为 5 个层次，从数据结构 到整体集成。

📋 代码 Review 顺序清单

🔹 第一层：数据结构（先理解"存什么"）

从最基础的数据结构开始，理解我们要传递什么信息：

1. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/RHSLineInfo.java ⭐ 新增   
   - 📝 作用：存储规则 RHS 的行号范围（DRL文件路径、起始行、结束行）
   - 🎯 Review 重点：字段定义、toAbsoluteLine() 方法
   - ⏱️ 预计时间：5分钟
2. drools-model/drools-canonical-model/src/main/java/org/drools/model/functions/PredicateInformation.java ✏️ 修改     
   - 📝 作用：扩展了 drlLineNumber 字段（用于约束映射）
   - 🎯 Review 重点：新增字段、构造函数修改
   - ⏱️ 预计时间：3分钟
3. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModel.java ✏️ 修改       
   - 📝 作用：添加 rhsLineInfoMap 注册 表，存储所有规则的行号信息
   - 🎯 Review 重点：registerRHSLineInfo(), getRHSLineInfo(), getAllRHSLineInfo() 方法                                 
   - ⏱️ 预计时间：5分钟

  ---
🔹 第二层：核心工具类（理解"怎么生成和嵌入SMAP"）

核心算法实现，独立于编译流程：

4. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/DroolsSmapGenerator.java ⭐ 新增 ⭐⭐ 核心
   - 📝 作用：生成符合 JSR-45 规范的 SMAP 字符串
   - 🎯 Review 重点：
    - 构造函数（outputJavaFileName）
    - addInputFile() - 注册输入DRL文件
    - addLineMapping() - 添加行映射
    - beginUserCode() / beginFrameworkCode() - 代码分类
    - generate() - 生成最终SMAP
      - ⏱️ 预计时间：20分钟
      - 💡 提示：这是最复杂的类，建议重点 理解 SMAP 格式生成逻辑
5. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/debug/SmapEmbedder.java ⭐ 新增  
   - 📝 作用：使用 ASM 将 SMAP 嵌入字节码的 SourceDebugExtension 属性
   - 🎯 Review 重点：embedSMAP() 方法的 ASM 操作
   - ⏱️ 预计时间：10分钟

  ---
🔹 第三层：编译流程（按执行顺序 Stage 1-4）

按照 DRL 编译的实际执行顺序：

6. drools-compiler/src/main/java/org/drools/compiler/builder/impl/KnowledgeBuilderConfigurationImpl.java ✏️ 修改      
   - 📝 作用：添加 SMAP 开关配置（smapEnabled 字段）                           
   - 🎯 Review 重点：配置项定义和 getter/setter
   - ⏱️ 预计时间：3分钟
7. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/generator/ModelGenerator.java ✏️ 修改 - Stage 2
   - 📝 作用：从 RuleDescr 提取行号，创建 RHSLineInfo 并注册到 PackageModel
   - 🎯 Review 重点：
    - 找到 toExecModel() 或类似方法
    - 看行号提取逻辑：ruleDescr.getLine(), getEndLine()
    - 看注册调用：packageModel.registerRHSLineInfo()                          
      - ⏱️ 预计时间：10分钟
8. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/PackageModelWriter.java ✏️ 修改 - Stage 3 ⭐⭐ 核心
   - 📝 作用：生成 Java 代码 + 生成 SMAP
   - 🎯 Review 重点：
    - generateSmapForRules() - SMAP 生成入口
    - generateSmapForCompilationUnit() - 为每个类生成SMAP
    - generateStatementLevelMappings() - 语句级映射
    - isUserCodeStatement() - 框架代码检测
      - ⏱️ 预计时间：20分钟
      - 💡 提示：这里调用了 DroolsSmapGenerator，是 SMAP 生成的主战场
9. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/JavaParserCompiler.java ✏️ 修改 - Stage 4
   - 📝 作用：编译 Java 源码 + 嵌入 SMAP 到字节码
   - 🎯 Review 重点：
    - 找到编译逻辑
    - 看 SMAP 嵌入调用：SmapEmbedder.embedSMAP()
    - 看如何传递 SMAP 数据（从 PackageModelWriter 获取）
      - ⏱️ 预计时间：10分钟

  ---
🔹 第四层：Lambda 处理（特殊场景）

Lambda 外化的独立 SMAP 支持：

10. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/util/lambdareplace/CreatedClass.java ✏️ 修改                           
    - 📝 作用：扩展 Lambda 类信息，添加 DRL 上下文（文件名、行号、SMAP数据）
    - 🎯 Review 重点：新增字段 drlFileName, drlStartLine, drlEndLine, smapData  
    - ⏱️ 预计时间：5分钟
11. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/util/lambdareplace/MaterializedLambda.java ✏️ 修改                     
    - 📝 作用：Lambda 基类，可能添加了 SMAP 相关字段
    - 🎯 Review 重点：看是否添加了 SMAP 相关方法
    - ⏱️ 预计时间：5分钟
12. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/util/lambdareplace/MaterializedLambdaConsequence.java ✏️ 修改          
    - 📝 作用：Consequence 类型的 Lambda，可能添加了行号传递
    - 🎯 Review 重点：构造函数、上下文传递
    - ⏱️ 预计时间：5分钟
13. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/util/lambdareplace/ExecModelLambdaPostProcessor.java ✏️ 修改           
    - 📝 作用：Lambda 后处理器，为外化的 Lambda 类生成独立 SMAP
    - 🎯 Review 重点：
    - 如何读取 CreatedClass 的 DRL  上下文
    - 如何为 Lambda 创建独立的 DroolsSmapGenerator
    - 如何嵌入 Lambda 的 SMAP
      - ⏱️ 预计时间：15分钟

  ---
🔹 第五层：整体集成（大局观）

最后看整体协调器，理解所有组件如何协作：

14. drools-model/drools-model-codegen/src/main/java/org/drools/model/codegen/execmodel/CanonicalModelKieProject.java ✏️ 修改
    - 📝 作用：整体编译协调器，串联所有 阶段
    - 🎯 Review 重点：
    - 如何传递配置（SMAP 开关）
    - 如何协调 Stage 2-4 的执行
    - 错误处理
      - ⏱️ 预计时间：10分钟
15. drools-model/drools-model-codegen/pom.xml ✏️ 修改                         
    - 📝 作用：添加 ASM 依赖（用于字节码操作）
    - 🎯 Review 重点：依赖版本是否合适
    - ⏱️ 预计时间：2分钟

  ---
🎯 推荐 Review 策略

策略 A：快速理解（1小时）

如果时间紧张，只看核心路径：
1. RHSLineInfo (5min)
2. DroolsSmapGenerator (20min)
3. PackageModelWriter (20min)
4. JavaParserCompiler (10min)
5. SmapEmbedder (10min)

策略 B：完整理解（2.5小时）

按照上面的完整顺序，逐层深入。

策略 C：问题导向

如果有具体疑问，可以跳到相关类：
- SMAP 格式不对？ → 看 DroolsSmapGenerator
- 断点位置不准？ → 看 PackageModelWriter.generateStatementLevelMappings()
- Lambda 调试不工作？ → 看 ExecModelLambdaPostProcessor
- 框架代码没过滤？ → 看 PackageModelWriter.isUserCodeStatement()

  ---
📊 Review 检查清单

每个文件 review 时，建议检查：

- 代码风格：是否符合 Drools 代码规范
- 错误处理：边界情况处理是否完善
- 性能：是否有不必要的对象创建或循环
- 线程安全：是否需要考虑并发问题
- 测试覆盖：是否有对应的单元测试
- 文档：关键方法是否有 Javadoc

  ---
🔍 关键问题清单

Review 时重点关注：

1. SMAP 格式正确性：生成的 SMAP 是否符合 JSR-45 规范？
2. 输出行号递增：DroolsSmapGenerator.generate() 是否正确排序？
3. 框架代码过滤：isUserCodeStatement() 的模式匹配是否完善？
4. Lambda 上下文传递：CreatedClass 的 上下文是否正确传递给后续阶段？
5. 错误提示：行号漂移检测的错误信息是 否足够清晰？