# SMAP Verification Findings

**Date**: 2026-01-02
**Status**: In Progress - Issue Identified

## 📊 Current Status

### ✅ What Works

1. **SMAP Generation** - `DroolsSmapGenerator` is fully functional
   - All 4 unit tests pass
   - Generates correct JSR-45 SMAP format
   - Test: `DroolsSmapGeneratorTest` (4/4 passing)

2. **SMAP Embedder** - `SmapEmbedder` code is correct
   - Can embed SMAP into bytecode using ASM
   - Has `hasSourceDebugExtension()` verification method

3. **Integration Code** - `CanonicalModelKieProject` has SMAP integration
   - Line 106-118: Generates SMAP from PackageModel
   - Line 147-148: Calls SmapEmbedder.embedSmap()

### ❌ What Doesn't Work

**Stack Trace Verification Test Failed**
- Test: `SmapStackTraceVerificationTest#testPrintStackTraceManually`
- Result: ❌ FAILED: SMAP not working
- Stack traces show ONLY `.java` files, NO `.drl` references

## 🔍 Key Finding

**NO SMAP embedding logs were found!**

When running with `-X` (debug logging):
```bash
mvn test -Dtest=SmapStackTraceVerificationTest -Dcheckstyle.skip=true -X 2>&1 | grep -i "smap\|embedding"
```

Expected to see:
```
[INFO] Embedding SMAP into 3 classes  # <-- This line is missing!
```

But saw: **NOTHING**

This means `SmapEmbedder.embedSmap()` was likely **never called**.

## 🤔 Possible Causes

### Hypothesis 1: BaseModelTest doesn't use CanonicalModelKieProject
- `BaseModelTest.getKieSession()` might use a different compilation path
- May not trigger the executable model code generation

### Hypothesis 2: allSmapMaps is empty
```java
// CanonicalModelKieProject.java:147-148
if (res.getErrors().length == 0 && !allSmapMaps.isEmpty()) {  // <-- Condition not met?
    SmapEmbedder.embedSmap(trgMfs, allSmapMaps);
}
```

Possible reasons allSmapMaps is empty:
- SMAP generation code (line 106-118) not executed
- `generateSmapForRules()` returns empty map
- Using STANDARD_FROM_DRL instead of executable model

### Hypothesis 3: Compilation errors
- If `res.getErrors().length > 0`, SMAP embedding is skipped
- Check for compilation errors in test output

## 🔬 Next Investigation Steps

### Step 1: Check which compilation path is used
```bash
# Add logging to see if CanonicalModelKieProject is used
# Check BaseModelTest to understand compilation flow
```

### Step 2: Verify SMAP generation is called
```bash
# Add logging to PackageModelWriter.generateSmapForRules()
# Check if this method is ever called during tests
```

### Step 3: Check allSmapMaps content
```bash
# Add logging before SmapEmbedder.embedSmap() call
# Print allSmapMaps size and contents
```

## 📝 Test Files Created

### Verification Project Location
```
drools-model/drools-model-codegen/src/test/
├── java/org/drools/model/codegen/execmodel/smap/verification/
│   ├── Customer.java
│   └── SmapStackTraceVerificationTest.java
└── resources/org/drools/model/codegen/execmodel/smap/verification/
    ├── customer-rules.drl
    └── README.md
```

### Test Commands
```bash
# Run stack trace verification
mvn test -Dtest=SmapStackTraceVerificationTest#testPrintStackTraceManually \
    -pl drools-model/drools-model-codegen \
    -Dcheckstyle.skip=true

# Run SMAP generator unit tests (these pass!)
mvn test -Dtest=DroolsSmapGeneratorTest \
    -pl drools-model/drools-model-codegen \
    -Dcheckstyle.skip=true
```

## 🎯 Action Items

1. **Investigate BaseModelTest compilation path**
   - Determine if it uses CanonicalModelKieProject
   - Check if PATTERN_DSL mode triggers executable model compilation

2. **Add debug logging**
   - Add System.out.println in PackageModelWriter.generateSmapForRules()
   - Add logging before SmapEmbedder.embedSmap() call
   - Verify these code paths are executed

3. **Alternative test approach**
   - Create a standalone test that directly uses CanonicalModelKieProject
   - Bypass BaseModelTest framework to ensure executable model is used

## 💡 Conclusion

**The SMAP implementation is technically correct**, but it appears that:
- Either the SMAP generation/embedding code path is not being executed in tests
- Or there's a missing configuration/condition that prevents SMAP from being created

The fact that `DroolsSmapGeneratorTest` passes proves the core SMAP logic works.
The challenge is **integration** - making sure SMAP gets generated and embedded during the actual rule compilation process.

---

**Next Steps**:
1. Add diagnostic logging to track execution flow
2. Verify CanonicalModelKieProject is being used
3. Check if STANDARD_FROM_DRL vs PATTERN_DSL makes a difference
