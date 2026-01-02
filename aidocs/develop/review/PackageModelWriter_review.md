PackageModelWriter.java 详细审查

这个类是SMAP生成的核心，负责在Stage 3 将DRL行号信息转换为JSR-45 SMAP格式。

方法1：generateSmapForRules() - 主入口（第100-127行）

public Map<String, String> generateSmapForRules() {                           
// 1. 检查是否启用SMAP
if (!packageModel.getConfiguration().isSmapEnabled()) {
return Collections.emptyMap();
}

      Map<String, String> smapMap = new HashMap<>();

      // 2. 获取所有编译单元（主规则类 + 附加规则类）                           
      PackageModel.RuleSourceResult ruleSourceResult = packageModel.getRulesSource();
      Collection<CompilationUnit> allUnits = new java.util.ArrayList<>();
      allUnits.add(ruleSourceResult.getMainRuleClass());
      allUnits.addAll(ruleSourceResult.getModelClasses());

      // 3. 为每个编译单元生成SMAP
      for (CompilationUnit cu : allUnits) {
          String smap = generateSmapForCompilationUnit(cu);
          if (smap != null) {
              String fullClassName = extractFullClassName(cu);
              if (fullClassName != null) {
                  smapMap.put(fullClassName, smap);
              }
          }
      }

      return smapMap;
}

✅ 正确的地方

1. 开关检查（第102行）
   - ✅ 通过配置控制SMAP生成
   - ✅ 未启用时返回空Map，不影响编译
2. 处理所有编译单元（第108-112行）
   - ✅ 包含主规则类（RulesXXX.java）
   - ✅ 包含附加规则类（如RuleUnit相关类）
   - ✅ 确保所有规则类都有SMAP
3. 返回格式正确（第121行）
   - ✅ 返回 Map<完全限定类名, SMAP内容>
   - ✅ 符合SmapEmbedder的期望格式

⚠️ 潜在问题

问题1：缺少ArrayList导入（第197行）

List<com.github.javaparser.ast.stmt.Statement> userStatements = new ArrayList<>();

- ⚠️ 第197行使用了 ArrayList 但没有import
- ⚠️ 应该在文件头部添加：import java.util.ArrayList;

让我检查一下imports：

⏺ Read(drools-model/drools-model-codegen
/src/main/java/org/drools/model/co
degen/execmodel/PackageModelWriter
.java)
⎿  Read 35 lines

⏺ ❌ 编译错误：缺少ArrayList导入

// 第19-25行的imports中没有ArrayList
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;  // 只导入了List接口
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

// 但第197行使用了ArrayList
List<com.github.javaparser.ast.stmt.Statement> userStatements = new ArrayList<>();

必须修复：需要添加 import java.util.ArrayList;

  ---
方法2：generateSmapForCompilationUnit() - 为单个编译单元生成SMAP（第132-178行 ）

private String generateSmapForCompilationUnit(CompilationUnit cu) {           
// 1. 提取类信息
Optional<ClassOrInterfaceDeclaration> classOpt = cu.findFirst(ClassOrInterfaceDeclaration.class);
if (!classOpt.isPresent()) {
return null;
}

      String simpleClassName = classOpt.get().getNameAsString();
      String outputFileName = simpleClassName + ".java";

      // 2. 创建SMAP生成器
      DroolsSmapGenerator smapGen = new DroolsSmapGenerator(outputFileName);

      // 3. 注册所有DRL文件并构建fileId 映射                                    
      Map<String, Integer> fileIdMap = new HashMap<>();                         
      Map<String, RHSLineInfo> allLineInfo = packageModel.getAllRHSLineInfo();

      for (RHSLineInfo lineInfo : allLineInfo.values()) {
          String drlFilePath = lineInfo.getDrlFilePath();
          if (!fileIdMap.containsKey(drlFilePath)) {
              int fileId = smapGen.addInputFile(lineInfo.getDrlFileName(), drlFilePath);
              fileIdMap.put(drlFilePath, fileId);
          }
      }

      // 4. 如果没有DRL文件，跳过SMAP生 成                                      
      if (fileIdMap.isEmpty()) {
          return null;
      }

      // 5. 生成语句级映射
      boolean hasMappings = false;
      for (MethodDeclaration method : cu.findAll(MethodDeclaration.class)) {
          String methodName = method.getNameAsString();
          RHSLineInfo lineInfo = packageModel.getRHSLineInfo(methodName);

          if (lineInfo != null && method.getRange().isPresent() && method.getBody().isPresent()) {
              Integer fileId = fileIdMap.get(lineInfo.getDrlFilePath());
              if (fileId != null) {
                  hasMappings |= generateStatementLevelMappings(method, lineInfo, fileId, smapGen);
              }
          }
      }

      // 6. 只在有映射时生成SMAP
      return hasMappings ? smapGen.generate() : null;
}

✅ 正确的地方

1. 文件注册逻辑（第145-155行）
   - ✅ 使用fileIdMap避免重复注册同一个DRL文件
   - ✅ 支持多个DRL文件（跨文件规则）
   - ✅ 使用drlFilePath作为去重key
2. 方法名匹配（第165-166行）
   String methodName = method.getNameAsString();
   RHSLineInfo lineInfo = packageModel.getRHSLineInfo(methodName);
   - ✅ 通过方法名（如 rule_OrderRule） 查找行号信息
   - ✅ 与ModelGenerator注册时的key一致
3. 空检查完整（第168行）
   - ✅ 检查 lineInfo != null
   - ✅ 检查 method.getRange().isPresent()
   - ✅ 检查 method.getBody().isPresent()
   - ✅ 检查 fileId != null

⚠️ 潜在问题

问题1：可能遗漏非规则方法的SMAP映射

// 第164行：遍历所有方法
for (MethodDeclaration method : cu.findAll(MethodDeclaration.class)) {
String methodName = method.getNameAsString();
RHSLineInfo lineInfo = packageModel.getRHSLineInfo(methodName);

      if (lineInfo != null ...) {  // 只 处理有lineInfo的方法                    
          ...
      }
}

- ⚠️ 如果CompilationUnit中包含工具方法（非规则方法），这些方法不会有SMAP映射
- ✅ 但这是正确的行为，因为工具方法不来自DRL，不需要映射
- ✅ 通过 lineInfo != null 检查过滤

问题2：遍历了所有RHSLineInfo但可能不在当前CompilationUnit中

// 第147行：遍历所有RHSLineInfo（包括 其他CompilationUnit的）                 
Map<String, RHSLineInfo> allLineInfo = packageModel.getAllRHSLineInfo();

for (RHSLineInfo lineInfo : allLineInfo.values()) {
String drlFilePath = lineInfo.getDrlFilePath();
if (!fileIdMap.containsKey(drlFilePath)) {
int fileId = smapGen.addInputFile(...);  // 可能注册了用不到的DRL文件
fileIdMap.put(drlFilePath, fileId);
}
}

- ⚠️ 会注册所有DRL文件，即使当前CompilationUnit不包含这些文件的规则
- ⚠️ 这会导致SMAP的FileSection包含多余的文件声明
- 💡 优化方案：先遍历方法找出需要的DRL文件，再注册

优化后的代码：
// 先收集当前CompilationUnit需要的DRL 文件                                    
Set<String> neededDrlFiles = new HashSet<>();
for (MethodDeclaration method : cu.findAll(MethodDeclaration.class)) {
RHSLineInfo lineInfo = packageModel.getRHSLineInfo(method.getNameAsString());
if (lineInfo != null) {
neededDrlFiles.add(lineInfo.getDrlFilePath());
}
}

// 只注册需要的DRL文件
Map<String, Integer> fileIdMap = new HashMap<>();
for (String drlFilePath : neededDrlFiles) {
RHSLineInfo lineInfo = packageModel.getAllRHSLineInfo().values().stream()
.filter(info -> info.getDrlFilePath().equals(drlFilePath))
.findFirst().orElse(null);
if (lineInfo != null) {
int fileId = smapGen.addInputFile(lineInfo.getDrlFileName(), drlFilePath);
fileIdMap.put(drlFilePath, fileId);
}
}

  ---
方法3：generateStatementLevelMappings() - 语句级映射（第192-238行）

这是核心算法，使用比例分配策略将Java语句映射到DRL行。

private boolean generateStatementLevelMappings(MethodDeclaration method, RHSLineInfo lineInfo,                        
int fileId, DroolsSmapGenerator smapGen) {                            
BlockStmt body = method.getBody().get();

      // 1. 收集用户代码语句（过滤框架代码）                                    
      List<Statement> userStatements = new ArrayList<>();  // ❌ 缺少ArrayList导 入                                      
      for (Statement stmt : body.getStatements()) {
          if (isUserCodeStatement(stmt)) {
              userStatements.add(stmt);
          }
      }

      if (userStatements.isEmpty()) {
          return false;
      }

      // 2. 计算DRL行范围
      int drlStartLine = lineInfo.getDrlStartLine();
      int drlEndLine = lineInfo.getDrlEndLine();
      int drlLineCount = Math.max(1, drlEndLine - drlStartLine + 1);

      // 3. 比例分配：将userStatements分布到DRL行范围                           
      int statementCount = userStatements.size();
      boolean hasMappings = false;

      for (int i = 0; i < statementCount; i++) {
          Statement stmt = userStatements.get(i);
          if (!stmt.getRange().isPresent()) {
              continue;
          }

          int javaLine = stmt.getRange().get().begin.line;

          // 比例公式：drlLine = drlStartLine + (i * drlLineCount / statementCount)                                     
          int relativeDrlLine = (i * drlLineCount) / statementCount;
          int drlLine = drlStartLine + relativeDrlLine;

          // 确保不超过结束行
          drlLine = Math.min(drlLine, drlEndLine);

          smapGen.addLineMapping(drlLine, javaLine, fileId);
          hasMappings = true;
      }

      return hasMappings;
}

✅ 正确的地方

1. 框架代码过滤（第196-202行）
   - ✅ 只映射用户代码，不映射Drools注入的框架代码
   - ✅ 通过 isUserCodeStatement() 过滤
2. 比例分配算法（第226-228行）
   int relativeDrlLine = (i * drlLineCount) / statementCount;
   int drlLine = drlStartLine + relativeDrlLine;
   - ✅ 数学正确：将N个语句均匀分布到M个DRL行
   - ✅ 使用整数除法，靠前的语句会偏向起始行
3. 边界保护（第231行）
   drlLine = Math.min(drlLine, drlEndLine);
   - ✅ 防止计算出的drlLine超过drlEndLine

⚠️ 潜在问题

问题1：比例分配的精度问题

对于以下DRL：
rule "test"
when
$p : Person()
then           // Line 4 (drlStartLine)
modify($p) {
setName("A"),
setAge(20)
}
end            // Line 8 (drlEndLine)

生成的Java代码（假设过滤后有3条用户语 句）：
void rule_test(...) {
// 框架代码被过滤
person.setName("A");     // Java line 50, userStatements[0]               
person.setAge(20);       // Java line 51, userStatements[1]               
droolsContext.update();  // 框架代码，被过滤                              
}

映射计算：
- drlLineCount = 8 - 4 + 1 = 5
- statementCount = 2
- userStatements[0]: relativeDrlLine = (0 * 5) / 2 = 0 → drlLine = 4
- userStatements[1]: relativeDrlLine = (1 * 5) / 2 = 2 → drlLine = 6

问题：
- ⚠️ setName("A") 映射到 line 4（then 行），但实际应该是 line 5（modify行）
- ⚠️ setAge(20) 映射到 line 6，但实际 应该是 line 6（setAge行）
- ⚠️ Line 7（}）没有映射

问题根源：drlStartLine 是 "then" 关键 字行，不是第一条用户语句行

建议修复：
// 如果drlStartLine指向"then"关键字， 应该+1指向第一条语句                    
int drlStartLine = lineInfo.getDrlStartLine() + 1;  // 跳过"then"行

但这需要确认 getConsequenceLine() 的语义。我之前验证过它确实是 "then" 行。

问题2：空语句检查在循环内部（第219-221行）

for (int i = 0; i < statementCount; i++) {
Statement stmt = userStatements.get(i);
if (!stmt.getRange().isPresent()) {
continue;  // 跳过这个语句，但i继续增加                               
}
int javaLine = stmt.getRange().get().begin.line;
int relativeDrlLine = (i * drlLineCount) / statementCount;
...
}

- ⚠️ 如果某个语句没有Range，continue  会跳过它
- ⚠️ 但 i 仍然增加，导致后续语句的比例计算偏移
- ⚠️ 例如：3个语句，第2个没有Range，则第3个语句的 i=2，但实际只映射了2个语句

建议修复：
int mappedCount = 0;  // 实际映射的语 句计数                                  
for (int i = 0; i < statementCount; i++) {
Statement stmt = userStatements.get(i);
if (!stmt.getRange().isPresent()) {
continue;
}

      int javaLine = stmt.getRange().get().begin.line;
      int relativeDrlLine = (mappedCount * drlLineCount) / statementCount;
      int drlLine = drlStartLine + relativeDrlLine;
      drlLine = Math.min(drlLine, drlEndLine);

      smapGen.addLineMapping(drlLine, javaLine, fileId);
      mappedCount++;
      hasMappings = true;
}

  ---
方法4：isUserCodeStatement() - 框架代 码过滤（第253-277行）

private boolean isUserCodeStatement(Statement stmt) {                         
String stmtStr = stmt.toString();

      // 1. Framework code patterns
      if (stmtStr.contains("BitMask") ||
          stmtStr.contains("InternalFactHandle") ||                             
          stmtStr.contains("AllSetButLastBitMask")) {                           
          return false;
      }

      // 2. drools.update/insert/delete are framework calls                     
      if (stmtStr.contains("drools.update(") ||                                 
          stmtStr.contains("drools.insert(") ||                                 
          stmtStr.contains("drools.delete(")) {                                 
          return false;
      }

      // 3. Variables with __ prefix are framework-generated                    
      if (stmtStr.matches(".*\\b__\\w+.*")) {                                   
          return false;
      }

      // 4. Assume everything else is user code                                 
      return true;
}

✅ 正确的地方

1. 过滤模式准确
   - ✅ BitMask: Drools用于优化的位掩码
   - ✅ InternalFactHandle: Drools内部的Fact引用
   - ✅ drools.update/insert/delete: modify块展开后的框架调用
   - ✅ __ 前缀：临时变量
2. 默认策略合理（第275行）
   - ✅ 未匹配到框架模式的都视为用户代码
   - ✅ 保守策略，宁可多映射也不漏掉用户代码

⚠️ 潜在问题

问题1：字符串匹配不精确

if (stmtStr.contains("BitMask")) {
return false;
}

- ⚠️ 如果用户代码中有变量名包含 "BitMask"（如 String myBitMask = "..."），会被错误过滤
- 💡 但这种情况极少，可以接受

问题2：正则表达式效率（第271行）

if (stmtStr.matches(".*\\b__\\w+.*")) {
return false;
}

- ⚠️ matches() 需要匹配整个字符串，.* 在大字符串上效率较低
- 💡 优化：使用 Pattern.compile() 并复用，或使用 contains() 检查

建议优化：
// 类级别预编译正则
private static final Pattern DOUBLE_UNDERSCORE_PATTERN = Pattern.compile("\\b__\\w+");

private boolean isUserCodeStatement(Statement stmt) {                         
String stmtStr = stmt.toString();

      // ... 其他检查 ...

      // 优化后的正则检查
      if (DOUBLE_UNDERSCORE_PATTERN.matcher(stmtStr).find()) {
          return false;
      }

      return true;
}

问题3：可能遗漏的框架代码模式

当前只过滤了3类，可能还有其他框架代码 ：
- ⚠️ 规则单元的字段访问（如 unitVar.getValue()）
- ⚠️ 其他Drools内部API调用

但这需要根据实际生成的代码来验证。

  ---
方法5：extractFullClassName() - 提取类名（第282-294行）

private String extractFullClassName(CompilationUnit cu) {                     
Optional<ClassOrInterfaceDeclaration> classOpt = cu.findFirst(ClassOrInterfaceDeclaration.class);
if (!classOpt.isPresent()) {
return null;
}

      String simpleClassName = classOpt.get().getNameAsString();
      String packageName = cu.getPackageDeclaration()
              .map(pd -> pd.getNameAsString())
              .orElse("");

      return packageName.isEmpty() ? simpleClassName : packageName + "." + simpleClassName;
}

✅ 完全正确

- ✅ 正确提取包名和类名
- ✅ 处理了无包名的情况（默认包）
- ✅ 返回完全限定名（如 com.example.Rules1234）

  ---
PackageModelWriter 总体评价

❌ 必须修复的问题

1. 编译错误：缺少 import java.util.ArrayList;

⚠️ 建议修复的问题

2. 比例分配的起始行问题：drlStartLine 是 "then" 行，应该+1指向第一条语句
3. 空Range处理问题：跳过无Range的语句 时，比例计算会偏移

💡 可选优化

4. DRL文件注册优化：只注册当前CompilationUnit需要的DRL文件
5. 正则表达式优化：预编译 __ 模式，使 用 find() 代替 matches()
6. 框架代码过滤完善：可能需要根据实际 代码补充更多过滤模式

✅ 设计优点

- ✅ 清晰的职责分离（每个方法负责一个子任务）
- ✅ 良好的注释和JavaDoc
- ✅ 支持多DRL文件映射
- ✅ 框架代码过滤机制

  ---
你想让我帮你修复这些问题吗？尤其是第1 个编译错误和第2、3个影响映射准确性的问题？

────────────────────────────────────────

问题2保持当前设计，问题1，3的修复方案：@aidocs/develop/curried-twirling-quail.md