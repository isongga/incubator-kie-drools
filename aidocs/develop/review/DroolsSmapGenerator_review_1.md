jsr45的smap规范中的*L部分还有中表
示方式，例如：160,3:300,2
DroolsSmapGenerator中好像没有支持？

⏺ 非常敏锐的观察！您说得对，当前的 DroolsSmapGenerator 确实没有完全支持 JSR-45 SMAP 的完整格式。

让我详细解释一下：

JSR-45 *L 节的完整格式

根据 JSR-45 规范，*L 节的完整格式是：

InputStartLine # LineFileID , RepeatCount : OutputStartLine , OutputLineIncrement

各字段含义：
- InputStartLine: 输入行号（DRL）
- LineFileID: 输入文件 ID（可选，默认 0）
- RepeatCount: 重复次数（可选，默认 1 ）
- OutputStartLine: 输出行号（Java）
- OutputLineIncrement: 输出行号增量（ 可选，默认 1）⚠️

示例：160,3:300,2 的含义

160,3:300,2

解释：
- 输入行：160, 161, 162（3 行）
- 输出行：300, 302, 304（起始 300，增 量 2）

等价于：
160:300
161:302
162:304

映射关系：
DRL Line 160 → Java Line 300
DRL Line 161 → Java Line 302
DRL Line 162 → Java Line 304

  ---
当前实现的局限

当前支持的格式（第 233-248 行）

for (LineMapping lm : lineMappings) {
smap.append(lm.inputLine);           // InputLine

      if (lm.inputFileId != defaultFileId) {
          smap.append("#").append(lm.inputFileId);  // #FileID
      }

      if (lm.lineCount > 1) {
          smap.append(",").append(lm.lineCount);    // ,RepeatCount
      }

      smap.append(":").append(lm.outputLine).append("\n");  // :OutputLine
      // ❌ 缺少 OutputLineIncrement
}

支持的格式：
- ✅ 10:50 - 单行映射
- ✅ 10#1:50 - 指定文件 ID
- ✅ 10,3:50 - 范围映射（连续）

不支持的格式：
- ❌ 10,3:50,2 - 带输出增量的范围映射

  ---
为什么需要 OutputLineIncrement？

场景 1：框架代码间隔插入

DRL 源代码：
then
System.out.println("A");  // Line 10
System.out.println("B");  // Line 11
System.out.println("C");  // Line 12

生成的 Java 代码（框架代码间隔插入）：
System.out.println("A");     // Java Line 100 ← DRL:10                        
drools.checkInterrupt();     // Java Line 101 (框架代码)                      
System.out.println("B");     // Java Line 102 ← DRL:11                        
drools.checkInterrupt();     // Java Line 103 (框架代码)                      
System.out.println("C");     // Java Line 104 ← DRL:12

当前实现的映射：
10:100
11:102
12:104

使用 OutputLineIncrement 的优化：
10,3:100,2

好处：
- ✅ 减少 SMAP 大小（3 行 → 1 行）
- ✅ 更符合 JSR-45 规范

场景 2：修改语句的展开

DRL 源代码：
modify($customer) {       // Line 10
setAge(18),           // Line 11
setStatus("ADULT"),   // Line 12
setDiscount(0.1)      // Line 13
}

生成的 Java 代码（假设框架代码间隔插入）：
InternalFactHandle __fh = ...;          // Line 120 (框架)
BitMask __mask = ...;                   // Line 121 (框架)

$customer.setAge(18);                   // Line 122 ← DRL:11
drools.trackModification(__fh);         // Line 123 (框架)

$customer.setStatus("ADULT");           // Line 124 ← DRL:12
drools.trackModification(__fh);         // Line 125 (框架)

$customer.setDiscount(0.1);             // Line 126 ← DRL:13
drools.trackModification(__fh);         // Line 127 (框架)

drools.update(__fh, __mask, ...);      // Line 128 (框架)

使用 OutputLineIncrement：
11,3:122,2

  ---
如何扩展支持 OutputLineIncrement

修改 LineMapping 类

private static class LineMapping {
final int inputFileId;
final int inputLine;
final int outputLine;
final int lineCount;
final int outputLineIncrement;  // ← 新增字段

      LineMapping(int inputFileId, int inputLine, int outputLine,
                  int lineCount, int outputLineIncrement) {
          this.inputFileId = inputFileId;
          this.inputLine = inputLine;
          this.outputLine = outputLine;
          this.lineCount = lineCount;
          this.outputLineIncrement = outputLineIncrement;
      }
}

添加新的 API

/**
* Add a range mapping with custom output line increment.
*
* @param drlStartLine DRL start line number
* @param javaStartLine Java start line number
* @param lineCount Number of lines to map
* @param outputLineIncrement Increment between consecutive Java lines
* @param inputFileId Input DRL file ID                                       
  */
  public void addRangeMappingWithIncrement(int drlStartLine, int javaStartLine,
  int lineCount, int outputLineIncrement,                                      
  int inputFileId) {                   
  lineMappings.add(new LineMapping(inputFileId, drlStartLine, javaStartLine,
  lineCount, outputLineIncrement));
  }

修改 generate() 方法

for (LineMapping lm : lineMappings) {
smap.append(lm.inputLine);

      if (lm.inputFileId != defaultFileId) {
          smap.append("#").append(lm.inputFileId);
      }

      if (lm.lineCount > 1) {
          smap.append(",").append(lm.lineCount);
      }

      smap.append(":").append(lm.outputLine);

      // ✅ 新增：输出增量
      if (lm.outputLineIncrement > 1) {
          smap.append(",").append(lm.outputLineIncrement);
      }

      smap.append("\n");
}

  ---
是否需要立即实现？

当前实现的替代方案

不使用 OutputLineIncrement，可以通过多次调用 addLineMapping() 实现：

// 场景：DRL 10-12 → Java 100, 102, 104                                       
// 方式 1：多次调用（当前实现）
smapGen.addLineMapping(10, 100, fileId);
smapGen.addLineMapping(11, 102, fileId);
smapGen.addLineMapping(12, 104, fileId);

// 方式 2：使用 OutputLineIncrement（ 需要扩展）                              
smapGen.addRangeMappingWithIncrement(10, 100, 3, 2, fileId);

生成的 SMAP：
# 方式 1（当前实现）
10:100
11:102
12:104

# 方式 2（扩展后）
10,3:100,2

对比：
- 方式 1：3 行，约 21 字节
- 方式 2：1 行，约 11 字节

节省空间：如果有很多这样的映射，可以显著减少 SMAP 大小。

优先级评估

| 维度       | 评估      | 说明                     |
  |------------|-----------|--------------------------|
| 功能正确性 | 🟢 不影响 | 多次调用可 以达到相同效果 |
| SMAP 大小  | 🟡 有影响 | 可能会增加 SMAP 大小     |
| 实现复杂度 | 🟢 简单   | 只需要小改 动             |
| 调试体验   | 🟢 无差异 | IDE 读取 SMAP 结果相同   |

建议：
- 📍 当前阶段：可以不实现，用多次调用 替代
- 📍 优化阶段（Phase 5）：如果遇到 SMAP 大小问题，再添加此特性

  ---
总结

您的观察完全正确：
1. ✅ JSR-45 规范确实支持 OutputLineIncrement
2. ✅ 当前的 DroolsSmapGenerator 未实现此特性
3. ✅ 可以通过多次调用 addLineMapping() 达到相同效果
4. ✅ 未来可以扩展支持，以优化 SMAP 大 小

当前的权衡：
- ✅ 实现简单，易于理解和测试
- ✅ 功能完整（能生成正确的 SMAP）
- ⚠️ SMAP 可能稍大（但通常不是问题）

如果需要扩展，可以按照上面的方案修改，工作量很小（约 20 行代码）。

这是一个很好的优化点，感谢您的细致观察！要不要我帮您写一个支持 OutputLineIncrement 的扩展版本？