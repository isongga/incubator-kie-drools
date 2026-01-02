这是 DroolsSmapGenerator 的核心 实现。让我详细讲解它的设计和工作流程。

1. 核心职责

DroolsSmapGenerator 是 SMAP 字符串的生成器，负责：

1. ✅ 管理多个输入 DRL 文件
2. ✅ 收集行号映射
3. ✅ 生成符合 JSR-45 规范的 SMAP 字符 串
4. ✅ 监控 SMAP 大小（防止超过 64KB 限 制）

2. 关键数据结构

字段详解（第 62-71 行）

public class DroolsSmapGenerator {
// === 输出文件信息 ===
private final String outputFileName;      // 输出 Java 类名（SMAP line 2）
private final String stratumName;         // 语言层标识（默认 "DRL"）

      // === 输入文件管理 ===
      private final Map<String, Integer> inputFileMap;  // DRL路径 -> InputFileID                                       
      private int nextInputFileId = 0;                  // 下一个可用的 InputFileID                                     
      private String defaultInputFile;                  // 第一个注册的文件（默 认）                                    

      // === 映射数据 ===
      private final List<LineMapping> lineMappings;     // 所有行号映射

      // === 大小监控 ===
      private int estimatedSmapSize = 0;                // 估算的 SMAP 大小
}

核心内部类：LineMapping（第 286-298 行）

private static class LineMapping {
final int inputFileId;    // 输入 文件 ID（哪个 DRL 文件）                
final int inputLine;      // DRL  行号                                    
final int outputLine;     // Java 行号                                    
final int lineCount;      // 连续 行数（范围映射）                        
}

示例：
new LineMapping(0, 10, 50, 1)
// 表示：DRL 文件 0 的第 10 行 → Java 第 50 行（1 行）

new LineMapping(0, 12, 55, 3)
// 表示：DRL 文件 0 的第 12-14 行 → Java 第 55-57 行（3 行）

  ---
3. 核心 API 流程

步骤 1：初始化

// 创建实例，指定输出 Java 类名
DroolsSmapGenerator smapGen = new DroolsSmapGenerator("RulesXXXRuleMethods0.java");

关键：
- 一个 DroolsSmapGenerator 实例 = 一个 .class 文件的 SMAP
- outputFileName 会出现在 SMAP 的第 2 行

步骤 2：注册输入文件（第 105-127 行）

/**
* 注册输入 DRL 文件，返回 InputFileID
  */
  public int addInputFile(String fileName, String filePath) {                   
  String key = filePath != null ? filePath : fileName;

  if (!inputFileMap.containsKey(key)) {
  int fileId = nextInputFileId++;  // 分配 FileID：0, 1, 2...
  inputFileMap.put(key, fileId);

       // 第一个文件成为默认文件
       if (defaultInputFile == null) {
           defaultInputFile = key;
       }
  }

  return inputFileMap.get(key);
  }

示例：
int fileId0 = smapGen.addInputFile("order.drl", "src/main/resources/order.drl");
// 返回 0（第一个文件，成为默认）

int fileId1 = smapGen.addInputFile("utils.drl", "src/main/resources/utils.drl");
// 返回 1

int fileId0Again = smapGen.addInputFile("order.drl", "src/main/resources/order.drl");                                 
// 返回 0（已存在，不重复添加）

输出到 SMAP：
*F
+ 0 order.drl
  src/main/resources/order.drl
+ 1 utils.drl
  src/main/resources/utils.drl

步骤 3：添加行号映射（第 136-185 行）

方法 1：单行映射

/**
* 添加单行映射
  */
  public void addLineMapping(int drlLine, int javaLine, int inputFileId) {      
  addRangeMapping(drlLine, javaLine, 1, inputFileId);  // lineCount = 1
  }

示例：
smapGen.addLineMapping(10, 50, 0);  // DRL:10 → Java:50（文件0）              
smapGen.addLineMapping(11, 51, 0);  // DRL:11 → Java:51（文件0）              
smapGen.addLineMapping(25, 60, 1);  // DRL:25 → Java:60（文件1）

方法 2：范围映射

/**
* 添加范围映射（连续多行）
  */
  public void addRangeMapping(int drlStartLine, int javaStartLine,              
  int lineCount, int inputFileId) {                  
  lineMappings.add(new LineMapping(inputFileId, drlStartLine, javaStartLine, lineCount));

  // 大小监控
  estimatedSmapSize += 20;  // 每条 映射约 20 字节                          
  if (estimatedSmapSize > MAX_SMAP_SIZE) {
  throw new SmapSizeExceededException("SMAP too large!");
  }
  }

示例：
smapGen.addRangeMapping(12, 55, 3, 0);
// DRL 第 12-14 行（3行）→ Java 第 55-57 行

输出到 SMAP：
*L
12,3:55   # DRL:12-14 → Java:55-57（3 行）

步骤 4：生成 SMAP（第 192-269 行）

public String generate() {
if (defaultInputFile == null || lineMappings.isEmpty()) {
return null;  // 没有输入文件 或映射，不生成 SMAP                     
}

      StringBuilder smap = new StringBuilder();

      // 1. Header
      smap.append("SMAP\n");
      smap.append(outputFileName).append("\n");  // 输出 Java 类名
      smap.append(stratumName).append("\n");     // "DRL"                       

      // 2. Stratum section
      smap.append("*S ").append(stratumName).append("\n");

      // 3. File section (*F) - 输入文件列表                                    
      smap.append("*F\n");
      for (Map.Entry<String, Integer> entry : inputFileMap.entrySet()) {
          String filePath = entry.getKey();
          int fileId = entry.getValue();
          String fileName = extractFileName(filePath);  // 从路径提取文件名

          smap.append("+ ").append(fileId)
              .append(" ").append(fileName).append("\n")
              .append(filePath).append("\n");                                   
      }

      // 4. Line section (*L) - 行号映射
      smap.append("*L\n");

      // ✅ 关键：按 outputLine 排序（JSR-45 要求输出行号递增）                  
      lineMappings.sort(Comparator.comparingInt(lm -> lm.outputLine));

      int defaultFileId = inputFileMap.get(defaultInputFile);

      for (LineMapping lm : lineMappings) {
          smap.append(lm.inputLine);  // DRL 行号                               

          // 如果不是默认文件，添加 #FileID                                     
          if (lm.inputFileId != defaultFileId) {
              smap.append("#").append(lm.inputFileId);
          }

          // 如果是范围映射，添加 ,LineCount                                    
          if (lm.lineCount > 1) {
              smap.append(",").append(lm.lineCount);
          }

          smap.append(":").append(lm.outputLine).append("\n");
      }

      // 5. End marker
      smap.append("*E\n");

      return smap.toString();
}

  ---
4. 完整示例

输入

DroolsSmapGenerator smapGen = new DroolsSmapGenerator("RulesXXXRuleMethods0.java");

// 注册 2 个 DRL 文件
int orderFileId = smapGen.addInputFile("order.drl", "src/main/resources/order.drl");  // 0                            
int utilsFileId = smapGen.addInputFile("utils.drl", "src/main/resources/utils.drl");  // 1

// 添加映射（故意乱序添加）
smapGen.addLineMapping(15, 60, orderFileId);  // order.drl:15 → Java:60
smapGen.addLineMapping(10, 50, orderFileId);  // order.drl:10 → Java:50
smapGen.addLineMapping(25, 55, utilsFileId);  // utils.drl:25 → Java:55
smapGen.addRangeMapping(12, 70, 3, orderFileId);  // order.drl:12-14 → Java:70-72

// 生成 SMAP
String smap = smapGen.generate();

输出 SMAP

SMAP
RulesXXXRuleMethods0.java
DRL
*S DRL
*F
+ 0 order.drl
  src/main/resources/order.drl
+ 1 utils.drl
  src/main/resources/utils.drl
  *L
  10:50
  25#1:55
  15:60
  12,3:70
  *E

注意：
1. ✅ 输出行号已排序：50, 55, 60, 70（generate() 中自动排序）
2. ✅ 25#1:55 使用了 #1 指定文件 ID（因为不是默认文件 0）
3. ✅ 12,3:70 表示范围映射（3 行）

  ---
5. 关键设计点

5.1 自动排序（第 229 行）

lineMappings.sort(Comparator.comparingInt(lm -> lm.outputLine));

为什么？ JSR-45 规范要求 *L 节中的输出行号必须严格递增。

好处：调用方不需要关心添加顺序，可以乱序添加映射。

5.2 默认文件优化（第 237-240 行）

// 如果是默认文件，省略 #FileID
if (lm.inputFileId != defaultFileId) {
smap.append("#").append(lm.inputFileId);
}

优化效果：
# 默认文件（FileID=0）
10:50      # ✅ 简洁
11:51

# 非默认文件（FileID=1）
25#1:55    # ❌ 必须指定

减少 SMAP 大小，提高可读性。

5.3 大小监控（第 169-181 行）

estimatedSmapSize += 20;  // 每条映射 约 20 字节

if (estimatedSmapSize > MAX_SMAP_SIZE) {
throw new SmapSizeExceededException("SMAP too large!");
}

为什么？ Java 类属性的最大大小是 65535 字节，SMAP 不能超过这个限制。

建议：
- 如果规则很多，考虑规则级映射（粗粒度）
- 或者拆分 package

  ---
6. Review 要点

✅ 检查 1：文件管理

// ✅ 使用 LinkedHashMap 保持插入顺序
private final Map<String, Integer> inputFileMap = new LinkedHashMap<>();

为什么？ SMAP 的 *F 节需要按 FileID 顺序输出。

✅ 检查 2：排序正确性

// ✅ 按输出行号排序
lineMappings.sort(Comparator.comparingInt(lm -> lm.outputLine));

测试场景：乱序添加映射，生成的 SMAP 是否正确排序？

✅ 检查 3：空值处理

if (defaultInputFile == null) {
return null;  // ✅ 返回 null 而不 是空字符串                              
}

调用方需要检查 null：
String smap = smapGen.generate();
if (smap != null) {
// 嵌入 SMAP
}

✅ 检查 4：路径提取

private String extractFileName(String filePath) {                             
int lastSlash = Math.max(filePath.lastIndexOf('/'), filePath.lastIndexOf('\\'));                                  
return lastSlash >= 0 ? filePath.substring(lastSlash + 1) : filePath;
}

兼容性：同时支持 Unix（/）和 Windows（\）路径。

  ---
7. 对比设计文档

简化的地方

设计文档中有更复杂的特性（v2 版本）， 但当前实现是简化版：

| 特性       | 设计文档 v2             | 当前实现 | 备注              |
  |------------|-------------------------|----------|-------------------|
| 行号预测   | ✅ predictedJavaLine    | ❌ 无    | 简化了验证逻辑    |
| 代码分类   | ✅ CodeCategory         | ❌ 无    | 调用方自行判断    |
| 行号验证   | ✅ validateActualLine() | ❌ 无    | 无漂移检测        |
| 多输出文件 | ❌ 移除了               | ✅ 正确  | 一个实例=一个输出 |

当前实现的优点：
- ✅ 简单清晰
- ✅ 职责单一（只负责生成 SMAP 字符串）
- ✅ 易于测试

  ---
8. 使用示例

单文件场景

DroolsSmapGenerator gen = new DroolsSmapGenerator("Rules.java");
gen.addInputFile("order.drl", "order.drl");                                   
gen.addLineMapping(10, 50);  // 使用默认文件                                  
gen.addLineMapping(11, 51);
String smap = gen.generate();

多文件场景

DroolsSmapGenerator gen = new DroolsSmapGenerator("Rules.java");

int file0 = gen.addInputFile("order.drl", "order.drl");                       
int file1 = gen.addInputFile("utils.drl", "utils.drl");

gen.addLineMapping(10, 50, file0);  // order.drl                              
gen.addLineMapping(25, 55, file1);  // utils.drl

String smap = gen.generate();

  ---
总结

DroolsSmapGenerator 的核心价值：

1. 🎯 封装 JSR-45 格式细节：调用方不需要了解 SMAP 语法
2. 🗂️ 管理多文件映射：自动分配 FileID，处理默认文件
3. 📏 自动排序和优化：确保输出行号递增，优化文件引用
4. 🛡️ 大小监控：防止超过 Java 类属性 限制
5. 🧪 易于测试：纯数据转换，无副作