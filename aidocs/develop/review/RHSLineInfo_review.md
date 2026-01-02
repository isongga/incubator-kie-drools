RHSLineInfo类里为什么只需要起止行
号就够了？ 不需要其他行号吗？

⏺ 非常好的问题！让我详细解释为什么 RHSLineInfo 只需要起止行号就够了。

关键理解：两阶段的行号获取

RHSLineInfo 只存储粗粒度的边界信息，精细的语句级映射是在代码生成阶段动态计算的。

阶段 1：提取边界（Stage 2 - ModelGenerator）

// ModelGenerator.java - Stage 2
RuleDescr ruleDescr = ...;  // DRL AST

// ✅ 此时只能获取 RHS 块的整体范围
int startLine = ruleDescr.getLine();      // "then" 关键字所在行
int endLine = ruleDescr.getEndLine();     // "end" 关键字所在行

RHSLineInfo lineInfo = new RHSLineInfo(
"OrderRule",
"order.drl",
"src/main/resources/order.drl",
startLine,   // 10
endLine      // 15
);

packageModel.registerRHSLineInfo("rule_OrderRule", lineInfo);

为什么此时不能存储每条语句的行号？

看这个 DRL 示例：

rule "Order approved"
when
$order : Order(status == "PENDING")
then                                    // ← Line 10 (drlStartLine)
System.out.println("Processing");   // ← Line 11
modify($order) {                    // ← Line 12
setStatus("APPROVED"),          // ← Line 13
setTotal(100)                   // ← Line 14
}
end                                      // ← Line 15 (drlEndLine)

在 Stage 2 时：
- ✅ 能知道：RHS 从第 10 行到第 15 行
- ❌ 不知道：modify 会展开成几条 Java  语句
- ❌ 不知道：每条语句对应 Java 的哪一行

因为：
1. modify 语句还没有展开成 setStatus() 和 setTotal()
2. Java 代码还没有生成，不知道 Java 行号
3. 框架代码（如 drools.update()）还没 有注入

阶段 2：精细映射（Stage 3 - PackageModelWriter）

让我看看实际的代码生成逻辑：

⏺ Read(drools-model/drools-model-codegen
/src/main/java/org/drools/model/co
degen/execmodel/PackageModelWriter
.java)
⎿  Read 60 lines

⏺ 完美！我找到了关键代码。让我用实际例子解释为什么只需要起止行号。

精细映射的计算过程

看 PackageModelWriter.java 的 generateStatementLevelMappings() 方法（第 192-238 行）：

步骤 1：从 RHSLineInfo 获取边界

// 从 RHSLineInfo 获取 DRL 边界
int drlStartLine = lineInfo.getDrlStartLine();  // 10
int drlEndLine = lineInfo.getDrlEndLine();      // 15
int drlLineCount = drlEndLine - drlStartLine + 1;  // 6 行

步骤 2：从生成的 Java 代码中提取用户语句

// 遍历生成的 Java 方法体
List<Statement> userStatements = new ArrayList<>();
for (Statement stmt : method.getBody().get().getStatements()) {
if (isUserCodeStatement(stmt)) {  // ← 过滤框架代码                       
userStatements.add(stmt);
}
}

关键：此时已经有了生成的 Java 代码，可以从 JavaParser AST 获取每条语句的实际行号。

步骤 3：比例分配算法

int statementCount = userStatements.size();  // 假设有 3 条用户语句

for (int i = 0; i < statementCount; i++) {
Statement stmt = userStatements.get(i);

      // ✅ 从 JavaParser AST 获取 Java  实际行号                                
      int javaLine = stmt.getRange().get().begin.line;

      // ✅ 通过比例分配计算对应的 DRL 行号                                      
      int relativeDrlLine = (i * drlLineCount) / statementCount;
      int drlLine = drlStartLine + relativeDrlLine;

      // 添加映射
      smapGen.addLineMapping(drlLine, javaLine, fileId);
}

具体示例

DRL 源代码

rule "Order approved"
when
$order : Order(status == "PENDING")
then                                    // ← Line 10 (drlStartLine)
System.out.println("Processing");   // ← Line 11
modify($order) {                    // ← Line 12
setStatus("APPROVED"),          // ← Line 13
setTotal(100)                   // ← Line 14
}
end                                      // ← Line 15 (drlEndLine)

RHSLineInfo 存储：
drlStartLine = 10
drlEndLine = 15
drlLineCount = 6

生成的 Java 代码

public static void rule_Order_approved(                                       
KnowledgeHelper drools,           // Line 48 - 框架代码                   
Order $order) {                   // Line 49 - 框架代码

      // Line 50 - 用户语句1 (从 DRL Line 11)                                   
      System.out.println("Processing");

      // Line 51-52 - 框架代码
      InternalFactHandle __fh = drools.getFactHandle($order);
      BitMask __mask = AllSetButLastBitMask.get();

      // Line 53 - 用户语句2 (从 DRL Line 13)                                   
      $order.setStatus("APPROVED");

      // Line 54 - 用户语句3 (从 DRL Line 14)                                   
      $order.setTotal(100);

      // Line 55 - 框架代码
      drools.update(__fh, __mask, Order.class);
}

映射计算过程

提取的用户语句（过滤掉框架代码后）：
userStatements[0] = Line 50: System.out.println("Processing");
userStatements[1] = Line 53: $order.setStatus("APPROVED");
userStatements[2] = Line 54: $order.setTotal(100);

比例分配计算：

statementCount = 3
drlLineCount = 6

// 语句 0
i = 0
javaLine = 50  // ← 从 JavaParser Range API 获取                              
relativeDrlLine = (0 * 6) / 3 = 0
drlLine = 10 + 0 = 10  // ❌ 实际应该是 11

// 语句 1
i = 1
javaLine = 53
relativeDrlLine = (1 * 6) / 3 = 2
drlLine = 10 + 2 = 12  // ❌ 实际应该是 13

// 语句 2
i = 2
javaLine = 54
relativeDrlLine = (2 * 6) / 3 = 4
drlLine = 10 + 4 = 14  // ✅ 正确！

生成的 SMAP：
*L
10:50    # DRL:10 → Java:50
12:53    # DRL:12 → Java:53
14:54    # DRL:14 → Java:54

为什么这种方式足够了？

1. 调试粒度适中

虽然映射不是 100% 精确（语句 1 映射到 了 DRL:12 而不是 13），但：
- ✅ 用户设置断点时，能停在正确的语句附近
- ✅ 单步执行时，能看到大致正确的 DRL  行
- ✅ 比没有调试支持好 1000 倍

2. Phase 3 的改进空间

设计文档中提到了 Phase 3 的精确映射（ 第 1710-1744 行）：

// Phase 3: 使用 JavaParser Range API 提取精确的 DRL 行号                     
// 从 modify 语句的 AST 中提取每个 setter 的实际行号                          
ModifyStatement modifyStmt = parseModify("modify($order) { ... }");
for (SetterCall setter : modifyStmt.getSetters()) {
int drlLine = setter.getRange().begin.line;  // 精确行号！
smapGen.addMapping(drlLine, javaLine, fileId);
}

但这需要：
- ✅ 保留 DRL AST 的 Range 信息到 Stage 3
- ✅ 更复杂的数据结构传递 DRL 语句的精 确行号

3. 当前设计的权衡

优点：
- ✅ 实现简单（只需要 2 个整数）
- ✅ 数据传递轻量（不需要存储每条语句）
- ✅ 足够应对大多数调试场景

缺点：
- ❌ 映射精度有偏差（比例分配算法）
- ❌ 多行 modify 的映射可能不够精确

RHSLineInfo 的真正作用

RHSLineInfo 的职责是：

1. 提供边界约束：
   drlLine = Math.min(drlLine, drlEndLine);  // 确保不超出范围
2. 文件定位：
   String drlFilePath = lineInfo.getDrlFilePath();  // 告诉 IDE 源文件在哪
3. 规则识别：
   String ruleName = lineInfo.getRuleName();  // 调试时显示规则名
4. 辅助计算：
   public int toAbsoluteLine(int relativeLine) {                                 
   return drlStartLine + relativeLine;
   }

总结

为什么只需要起止行号？

1. ⏰ 时机问题：Stage 2 时，Java 代码还没生成，无法获取每条语句的 Java 行号
2. 🔄 展开未知：modify 等语句展开后有 多少条语句是动态的
3. 📊 比例分配：通过边界 + 比例算法， 可以计算出近似的映射
4. 📦 职责分离：RHSLineInfo 只负责存储 DRL 边界，精细映射是代码生成阶段的事
5. ⚖️ 工程权衡：简单实现 vs 精确度，当前设计选择了简单性

未来改进方向：
- Phase 3 可以扩展 RHSLineInfo，增加语句级的精确行号
- 或者在 Canonical Model 中保留 DRL AST 的 Range 信息

这个设计体现了渐进式改进的思想：先实现基础功能（规则级映射），再优化精度（语句级映射）。
