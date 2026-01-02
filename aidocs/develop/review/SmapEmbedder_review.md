SmapEmbedder - SMAP 嵌入器

这个类负责将 SMAP 字符串嵌入到编译好的字节码中。

⏺ Read(drools-model/drools-model-codegen
/src/main/java/org/drools/model/co
degen/execmodel/debug/SmapEmbedder
.java)
⎿  Read 214 lines

⏺ 很好！我们来详细看 SmapEmbedder 这个类。

SmapEmbedder - SMAP 嵌入器

核心职责

将 SMAP 字符串嵌入到编译好的 .class 文件的 SourceDebugExtension 属性中。

技术背景

Java 字节码中有一个特殊属性：SourceDebugExtension
- 用于存储非 Java 源语言的调试信息
- IDE 调试器会读取这个属性来映射行号
- 通过 ASM 库操作字节码

  ---
1. 核心 API

主入口：embedSmap()（第 59-83 行）

/**
* Embed SMAP into all classes in the MemoryFileSystem.
*
* @param trgMfs MemoryFileSystem containing compiled .class files
* @param smapMap Map of className -> SMAP content                            
  */
  public static void embedSmap(MemoryFileSystem trgMfs, Map<String, String> smapMap) {                                  
  if (trgMfs == null || smapMap == null || smapMap.isEmpty()) {             
  return;  // 早期返回
  }

  logger.info("Embedding SMAP into {} classes", smapMap.size());

  for (Map.Entry<String, String> entry : smapMap.entrySet()) {
  String className = entry.getKey();
  String smapContent = entry.getValue();

       if (smapContent == null || smapContent.isEmpty()) {
           continue;  // 跳过空 SMAP
       }

       try {
           embedSmapIntoClass(trgMfs, className, smapContent);
       } catch (Exception e) {
           logger.error("Failed to embed SMAP into class: {}", className, e);
           // ✅ 非致命错误，继续处理 其他类                                  
       }
  }
  }

调用示例：
// Stage 4: 在编译完成后
MemoryFileSystem mfs = ...;  // 内存文件系统，包含编译好的 .class

Map<String, String> smapMap = new HashMap<>();
smapMap.put("com.example.RulesXXXRuleMethods0", smap1);                       
smapMap.put("com.example.LambdaConsequenceXXXX", smap2);

SmapEmbedder.embedSmap(mfs, smapMap);
// 现在 .class 文件已包含 SMAP

  ---
2. 嵌入流程

步骤 1：从 MemoryFileSystem 读取字节码（第 92-112 行）

private static void embedSmapIntoClass(MemoryFileSystem trgMfs,               
String className,                      
String smapContent) {                  
// 1. 构造类文件路径
PortablePath classPath = PortablePath.of(className.replace('.', '/') + ".class");                                 
// 例如："com.example.Rules" → "com/example/Rules.class"

      // 2. 从内存文件系统读取字节码
      byte[] originalBytecode = trgMfs.getMap().get(classPath);
      if (originalBytecode == null) {
          logger.warn("Class file not found: {}", className);                   
          return;  // 文件不存在，跳过
      }

      // 3. 嵌入 SMAP
      byte[] modifiedBytecode = embedSmapIntoClass(originalBytecode, smapContent, className);

      // 4. 写回内存文件系统
      trgMfs.write(classPath, modifiedBytecode);
}

关键点：
- ✅ 使用 MemoryFileSystem（内存文件系 统），不涉及磁盘 I/O
- ✅ 路径转换：com.example.Rules → com/example/Rules.class

步骤 2：使用 ASM 嵌入 SMAP（第 122-132 行）

private static byte[] embedSmapIntoClass(byte[] originalBytecode,
String smapContent,
String className) {
// 1. 读取原始字节码
ClassReader cr = new ClassReader(originalBytecode);

      // 2. 创建字节码写入器
      ClassWriter cw = new ClassWriter(cr, 0);

      // 3. 创建自定义 ClassVisitor（注 入 SMAP）                               
      ClassVisitor cv = new SmapInjectingClassVisitor(cw, smapContent, className);

      // 4. 访问字节码，触发 SMAP 注入
      cr.accept(cv, 0);

      // 5. 返回修改后的字节码
      return cw.toByteArray();
}

ASM 工作流程：
ClassReader (读取字节码)
↓
SmapInjectingClassVisitor (修改字节码)
↓
ClassWriter (写入字节码)

  ---
3. 核心：SmapInjectingClassVisitor

这是真正执行 SMAP 注入的地方（第 165-212 行）。

关键方法 1：visitSource()（第 178-187 行）

@Override
public void visitSource(String source, String debug) {                        
this.sourceFile = source;
this.sourceVisited = true;

      // ✅ 关键：用 SMAP 替换原有的 debug 扩展                                  
      logger.trace("Injecting SMAP into source for class: {} (source file: {})",
                  className, source);
      super.visitSource(source, smapContent);  // ← 传入 SMAP
}

工作原理：
- 字节码中原本有：visitSource("RulesXXX.java", null)
- 修改后：visitSource("RulesXXX.java", "<SMAP内容>")

字节码结果：
SourceFile: "RulesXXX.java"
SourceDebugExtension: "SMAP\nRulesXXX.java\nDRL\n*S DRL\n..."

关键方法 2：visitEnd()（第 189-202 行 ）

@Override
public void visitEnd() {
// 如果字节码中没有 visitSource， 手动添加                                
if (!sourceVisited) {
String simpleClassName = extractSimpleClassName(className);
String sourceFileName = simpleClassName + ".java";

          logger.debug("No source attribute found, adding with SMAP for class: {}",                                     
                     className);
          super.visitSource(sourceFileName, smapContent);  // ← 添加 SMAP
      }
      super.visitEnd();
}

为什么需要这个？

有些编译器生成的字节码可能没有 SourceFile 属性，这种情况下需要手动添加。

示例：
// 如果字节码中没有 SourceFile 属性
// visitEnd() 会补充：
visitSource("RulesXXX.java", "<SMAP内 容>")

  ---
4. 验证工具：hasSourceDebugExtension()

用于测试，验证 SMAP 是否成功嵌入（第 141-160 行）。

public static boolean hasSourceDebugExtension(byte[] bytecode) {              
if (bytecode == null || bytecode.length == 0) {
return false;
}

      ClassReader cr = new ClassReader(bytecode);
      boolean[] found = {false};  // ←  使用数组实现闭包                        

      ClassVisitor cv = new ClassVisitor(Opcodes.ASM9) {
          @Override
          public void visitSource(String source, String debug) {                
              if (debug != null && debug.startsWith("SMAP")) {
                  found[0] = true;  // ← 找到 SMAP                              
              }
          }
      };

      cr.accept(cv, 0);
      return found[0];
}

使用示例：
// 在单元测试中验证
byte[] bytecode = trgMfs.getMap().get(classPath);
assertTrue(SmapEmbedder.hasSourceDebugExtension(bytecode));

  ---
5. 关键设计点

5.1 错误处理策略（第 78-81 行）

try {
embedSmapIntoClass(trgMfs, className, smapContent);
} catch (Exception e) {
logger.error("Failed to embed SMAP into class: {}", className, e);        
// ✅ 非致命错误，继续处理其他类
}

设计理念：
- ❌ 不抛出异常中断整个编译流程
- ✅ 记录错误日志，继续处理其他类
- ✅ 即使某些类的 SMAP 嵌入失败，不影响其他类

5.2 路径转换（第 95 行）

PortablePath classPath = PortablePath.of(className.replace('.', '/') + ".class");

转换规则：
输入：com.example.RulesXXX
输出：com/example/RulesXXX.class

跨平台兼容：使用 PortablePath 而不是直接用 / 或 \。

5.3 保留原有 SourceFile（第 186 行）

super.visitSource(source, smapContent);
// ← source 保持不变，只替换 debug 扩 展

关键：
- ✅ SourceFile 属性保持原样（如 "RulesXXX.java"）
- ✅ 只修改 SourceDebugExtension 属性
- ✅ 确保栈跟踪（stack trace）正常显示

如果不保留 SourceFile：
Exception in thread "main" java.lang.RuntimeException
at ???.rule_OrderRule(???.java:100)  // ❌ 文件名丢失

保留后：
Exception in thread "main" java.lang.RuntimeException
at RulesXXX.rule_OrderRule(RulesXXX.java:100)  // ✅ 文件名正确

  ---
6. 数据流示意图

┌─────────────────────────────────────────┐
│  MemoryFileSystem                        │
│  ┌───────────────────────────────────┐  │
│  │ com/example/RulesXXX.class        │  │
│  │ (original bytecode)               │  │
│  └───────────────────────────────────┘  │
└────────────────┬────────────────────────┘
│ embedSmap()
▼
┌─────────────────────────────────────────┐
│  ClassReader                             │
│  (read original bytecode)                │
└────────────────┬────────────────────────┘
│
▼
┌─────────────────────────────────────────┐
│  SmapInjectingClassVisitor               │
│                                          │
│  visitSource(source, debug) {            │
│    super.visitSource(source, SMAP);  ←─┐ │
│  }                                     │ │
└────────────────┬───────────────────────┘ │
│                          │
▼                          │
┌─────────────────────────────────────────┐│
│  ClassWriter                             ││
│  (write modified bytecode with SMAP)     ││
└────────────────┬────────────────────────┘│
│                          │
▼                          │
┌─────────────────────────────────────────┐│
│  MemoryFileSystem                        ││
│  ┌───────────────────────────────────┐  ││
│  │ com/example/RulesXXX.class        │  ││
│  │ (modified bytecode + SMAP)        │  ││
│  │                                   │  ││
│  │ SourceFile: RulesXXX.java         │  ││
│  │ SourceDebugExtension: SMAP\n...   │←─┘│
│  └───────────────────────────────────┘  │
└─────────────────────────────────────────┘

  ---
7. Review 要点

✅ 检查 1：ASM 版本兼容性

ClassVisitor cv = new ClassVisitor(Opcodes.ASM9) { ... }

问题：ASM9 对应 Java 17+，确保与项目 Java 版本兼容。

验证：检查 pom.xml 中的 ASM 依赖版本。

✅ 检查 2：空值处理

if (trgMfs == null || smapMap == null || smapMap.isEmpty()) {
return;  // ✅ 早期返回
}

if (smapContent == null || smapContent.isEmpty()) {
continue;  // ✅ 跳过空 SMAP
}

if (originalBytecode == null) {
logger.warn(...);
return;  // ✅ 文件不存在
}

完善的防御性编程。

✅ 检查 3：字符编码

// ❓ SMAP 是否需要指定编码？
super.visitSource(source, smapContent);

ASM 内部处理：ASM 的 visitSource() 方 法会将字符串转换为 UTF-8 字节码。

验证：测试中文 DRL 文件路径是否正常工 作。

✅ 检查 4：内部类处理（第 204-211 行）

private String extractSimpleClassName(String fullClassName) {                 
int lastDot = fullClassName.lastIndexOf('.');
String simpleClass = lastDot >= 0 ? fullClassName.substring(lastDot + 1) : fullClassName;

      // 移除内部类标记
      int dollarIndex = simpleClass.indexOf('$');
      return dollarIndex >= 0 ? simpleClass.substring(0, dollarIndex) : simpleClass;
}

场景：Lambda 外化类（如 LambdaConsequenceXXXX$1）

转换：
com.example.RulesXXX$LambdaConsequence1
↓
RulesXXX.java

问题：Lambda 外化类应该映射到 .drl 文 件，而不是 .java 文件！

可能的 bug：如果 visitSource 没有被调 用，visitEnd() 会生成错误的 SourceFile。

✅ 检查 5：并发安全

public static void embedSmap(MemoryFileSystem trgMfs, Map<String, String> smapMap) {                                  
// ❓ 是否需要同步？
}

分析：
- MemoryFileSystem 的 write() 方法是否线程安全？
- 如果并发编译，需要确保线程安全

  ---
8. 使用场景

集成到编译流程

// JavaParserCompiler.java 的伪代码

// Stage 3: 生成 Java 代码 + SMAP
Map<String, String> smapMap = packageModelWriter.generateSmapForRules();

// Stage 4a: 编译 Java 代码
MemoryFileSystem mfs = compileJavaToMemory(javaSources);

// Stage 4b: 嵌入 SMAP
SmapEmbedder.embedSmap(mfs, smapMap);

// Stage 4c: 加载类
ClassLoader loader = new ProjectClassLoader(mfs);

  ---
总结

SmapEmbedder 的核心价值：

1. 🎯 简单的 API：一个方法调用完成所有类的 SMAP 嵌入
2. 🔧 基于 ASM：底层使用成熟的 ASM 库 ，可靠性高
3. 🛡️ 错误隔离：单个类失败不影响其他 类
4. ✅ 保留原有属性：不破坏 SourceFile  等其他调试信息
5. 🧪 可测试：提供 hasSourceDebugExtension() 验证方法

潜在改进点：
1. 📍 Lambda 外化类的 SourceFile 可能 不正确
2. 📍 需要验证并发安全性
3. 📍 考虑添加字符编码测试

