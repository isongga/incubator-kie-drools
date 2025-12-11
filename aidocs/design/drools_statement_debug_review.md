# Review: drools_statement_debug_design_v2.md

## Overall
JSR-45 对齐的方向正确，但存在若干规范误用和落地风险，尤其是多文件、行号漂移、synthetic 判定及 Lambda 行号缺失等。建议在进入实现前先修正 SMAP 规范细节和数据流设计。

## 主要问题与风险
- **SMAP 规范误用（阻断级）**：文档将 SMAP 头部第二行和 `visitSource(sourceFile, smap)` 的 `sourceFile` 设置为 DRL；按 JSR-45，这里应是生成的 Java 文件名，DRL 需在 `*F`/`*L` 中声明，否则调试器可能无法定位源或 stacktrace 异常。
- **多 DRL/多类映射不足**：`DroolsSmapGenerator` 绑定单个 `inputDrlFile`，与多 DRL、多函数/查询同包生成的场景不符，也无法为同一生成类挂多个 FileID；与“跨文件函数调用”需求矛盾。
- **行号漂移风险**：依赖手工维护的 `currentJavaLineNumber/markSynthetic` 计数器。`PackageModelWriter/RuleGenerator` 的模板一旦改动缩进/插入辅助代码，映射将错位。缺少基于 JavaParser Range 或实际 LineNumberTable 的校准与 fail-fast。
- **SMAP 嵌入覆盖不当**：直接覆盖 `visitSource`，未保留原 `SourceFile`/已有 `SourceDebugExtension`。可能导致 stacktrace 源文件缺失或与 IDE 调试信息冲突，应保留/合并策略。
- **LHS 行号链路不完整**：仅 RHSLineInfo 明确，PredicateInformation 增加行号但未说明如何贯通到模式/约束生成（accumulate/ooPath/eval）。左侧仍无法语句级断点，偏离目标。
- **Lambda 行号缺失**：只在 CreatedClass 挂 DRL 区间，未定义如何获取 Lambda 体的精确 DRL Range，也未处理同一行多 Lambda 的映射；实际可能全部落在 RHS 起始行。
- **synthetic 判定脆弱**：基于名字/模式匹配（`drools.*`、双下划线），容易误伤用户变量或漏掉新增框架代码。应在生成点显式标记。
- **容量/性能未量化**：大规则包下 SMAP 文本可能超出 Class 属性长度限制；无分片或降级策略。
- **测试缺口**：缺少“生成 Java 行号表与 SMAP 一致性”自动校验，也缺少对模板改动后行号漂移的回归守护。

## 建议与改进
1. **修正 SMAP/visitSource 规范**：`visitSource(<generated Java file>, smap)`；DRL 文件通过 `*F/+id path` 声明，`*L` 挂输入行号；必要时提供兼容模式以不破坏 stacktrace。
2. **支持多输入文件与独立 SMAP**：为每个生成类输出独立 SMAP（类似 Groovy/JSP），允许注册多个 DRL 文件及路径；确保生成类名稳定（避免随机后缀破坏映射）。
3. **真实行号采集与校验**：在 JavaParser AST 上读取 `Range` 或在生成后用 LineNumberTable 反推，拒绝仅靠计数器；不一致时 fail-fast/报警。
4. **显式 synthetic 标记**：在代码生成模板处直接调用 `markSynthetic`，维护可扩展的框架代码枚举，不用后置模式匹配。
5. **LHS/RHS 全链路行号**：为 Pattern/Constraint/accumulate/ooPath 建立统一行号载体并贯穿 Model→Java 生成；RHS 使用独立结构，但两侧都要可调试。
6. **Lambda 行号精度**：创建外化 Lambda 时绑定精确 DRL Range（含列号），后处理生成独立 SMAP；同一行多 Lambda 可结合 vendor 扩展元数据区分。
7. **容量/性能防护**：生成时统计 SourceDebugExtension 长度，超阈值警告或降级（rule-level granularity）；性能测试覆盖行数/文件数维度。
8. **测试增强**：加入 SMAP 与 LineNumberTable 对齐检查、模板改动回归、JPDA/headless 断点验证；IDE 手测外补充自动化脚本。

## 需要澄清的点
- 多 DRL/多 stratum 时的生成策略：是否共享 SMAP 还是每类独立？FileID 路径格式？  
- 语句级调试覆盖范围：query/function/ruleflow-group/dialect mvel/java 混合、CEP temporal、accumulate/exists/not 是否在本期支持？  
- KJAR/远程调试场景：是否需要持久化 SMAP 或与类重定义/hot reload 结合的策略？
