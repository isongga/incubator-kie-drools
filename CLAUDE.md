# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Drools is a business rule management system with:
- **Rule Engine**: Forward-chaining and backward-chaining inference based rules engine
- **DMN Engine**: Decision Model and Notation support
- **CEP**: Complex Event Processing capabilities

Documentation: https://drools.org/learn/documentation.html
Contributing: https://github.com/kiegroup/droolsjbpm-build-bootstrap/blob/main/README.md

## Build Commands

```bash
# Full build
make build
# or: mvn clean install

# Quick build (skip non-essential steps)
make build-quickly
# or: mvn clean install -Dquickly

# Full test suite
make test
# or: mvn clean verify

# Unit tests only
make quick-test
# or: mvn clean verify -DquickTests

# Clean
make clean
# or: mvn clean

# Dependency tree
make tree
# or: mvn dependency:tree
```

## Testing

### Locale-Specific Tests
Some tests require `en_US` locale. On non-US machines, use:
```bash
make test -Ptest-en
# or: make test -DTestEn
```

### Running Single Test
```bash
# Run specific test class
mvn test -Dtest=YourTestClass

# Run specific test method
mvn test -Dtest=YourTestClass#testMethod

# For integration tests
mvn verify -Dit.test=YourIT
```

## Architecture Overview

### DRL Compilation Pipeline (Executable Model)

Drools 8 uses an "executable model" approach that transforms rules through multiple stages:

```
DRL Source
    ↓
PackageDescr (AST)
    ↓
Canonical Model (org.drools.model.Rule)
    ↓
Generated Java Source
    ↓
In-memory Compilation (.class bytecode)
    ↓
ProjectClassLoader (runtime execution)
```

### Key Components

**drools-model/drools-model-codegen/**
- `CanonicalModelKieProject`: Orchestrates the executable model compilation
- `ModelBuilderImpl`: Manages build phases and compilation pipeline
- `ModelGenerator`: Converts `RuleDescr`/`PatternDescr` → Canonical Model
- `PackageModelWriter`: Generates Java source from Canonical Model
- `JavaParserCompiler`: In-memory compilation using JDK or Eclipse compiler

**Compilation Phases (in order)**:
1. `AccumulateFunctionCompilationPhase`
2. `FunctionCompilationPhase`
3. `GlobalCompilationPhase`
4. `RuleValidator`
5. `ModelGeneratorPhase` - Core transformation to Canonical Model
6. `SourceCodeGenerationPhase` - Java source generation
7. In-memory bytecode compilation via `org.kie.memorycompiler.JavaCompiler`

**Runtime Assembly**:
- `CanonicalKieModule`: Loads compiled `ProjectModel`
- Constructs `InternalKnowledgeBase` from Model list
- Rules execute as generated `LambdaConstraint`/`MaterializedLambdaPredicate` instances

### Module Organization

**Core Modules**:
- `kie-api`: Public API layer
- `drools-core`: Core engine implementation
- `drools-base`: Base classes and utilities
- `drools-compiler`: DRL compilation infrastructure
- `drools-kiesession`: KieSession implementation

**DRL Processing**:
- `drools-drl-parser`: DRL syntax parsing
- `drools-drl-ast`: Abstract syntax tree for DRL
- `drools-drl-extensions`: DRL language extensions

**Executable Model**:
- `drools-model`: Canonical model and code generation
  - `drools-model-compiler`: Model compilation orchestration
  - `drools-model-codegen`: Code generation from model
  - `drools-mvel-parser`: MVEL expression parsing

**Engines**:
- `drools-engine`: Modern engine implementation
- `drools-engine-classic`: Legacy engine implementation

**Decision Support**:
- `kie-dmn`: DMN (Decision Model and Notation) implementation
- `kie-pmml-trusty`: PMML (Predictive Model Markup Language) support
- `drools-decisiontables`: Decision table support

**Extensions**:
- `drools-ruleunits`: Rule Units API and implementation
- `drools-templates`: Template-based rule generation
- `drools-drl-quarkus-extension`: Quarkus integration
- `drools-reliability`: Reliability and fault tolerance features

### Debug Mapping Architecture

The codebase includes detailed documentation (in Chinese) about DRL-to-bytecode debugging:

**Key Mapping Structures**:
- `DRLIdGenerator` + `exprId`: Unique IDs for each constraint expression
- `PredicateInformation`: Maps `exprId` → (rule name, file name, constraint text)
- `PackageModel.allConstraintsMap`: Registry of all constraint mappings

**For Rule-Level Debugging**:
- `RuleDescr.getLine()/getEndLine()`: DRL source line numbers
- `RuleDescr.getResource()`: DRL source file path
- Generated method names follow pattern: `rule_<ruleId>`

See `RULE_COMPILATION_FLOW.md` and `drl_debug_plan.md` for implementation details.

## Development Workflow

### Building Specific Module
```bash
cd <module-name>
mvn clean install
```

### Cross-Project PR Testing
```bash
# Build upstream projects from same branch
make build-upstream

# Build with specific PR link
make build-pr pr_link=<github-pr-url>
```

### Maven Profiles
- `default`: Standard build with all main modules
- `fullProfile`: Includes docs and distribution (`-Pfull`)
- `productized`: Productized build subset (`-Dproductized`)
- `test-en`: Execute tests with en_US locale (`-Ptest-en` or `-DTestEn`)
- `rewrite`: Code migration/refactoring (`-Prewrite`)

## Important Files

- `pom.xml`: Maven parent POM (version 8.44.2.Final)
- `Makefile`: Build automation scripts
- `.ci/pull-request-config.yaml`: Build chain configuration

## Documentation Guidelines

### AI-Generated Documentation Location

**All AI-generated documentation MUST be placed in the `aidocs/` directory.**

#### Directory Structure

```
aidocs/
├── design/          - Design documents and architectural plans
│   └── drools_statement_debug_design.md
└── research/        - Research documents and analysis
    ├── comparison/  - Comparative analysis (e.g., comparing with other engines)
    ├── draft/       - Draft documents and work-in-progress
    ├── jsr45/       - JSR-45 specification research and SMAP implementation
    ├── senario/     - Scenario analysis and mapping strategies
    └── sourcecode/  - Source code analysis and compilation flow documentation
```

#### Document Categories

**Design Documents** (`aidocs/design/`):
- Architectural designs
- Implementation proposals
- System design specifications
- Feature design documents

**Research Documents** (`aidocs/research/`):
- **JSR-45 Research** (`jsr45/`): SMAP specification, implementation guides, comparisons with JSP/Groovy
- **Scenario Analysis** (`senario/`): Detailed scenario breakdowns, mapping classifications, implementation details
- **Comparisons** (`comparison/`): Feature comparisons with other rule engines or systems
- **Source Code Analysis** (`sourcecode/`): Code flow documentation, compilation pipeline analysis
- **Drafts** (`draft/`): Work-in-progress documents, initial plans, evaluations

#### Key Documents

**Design**:
- `drools_statement_debug_design.md`: Complete design for statement-level debugging (v1.0)
- `drools_statement_debug_design_v2.md`: **Optimized JSR-45 compliant design (v2.0)** - Enhanced with:
  - Complete JSR-45 specification compliance requirements
  - M1-M5 mapping classification with implementation details
  - DroolsSmapGenerator, SmapEmbedder, RHSLineInfo class designs
  - Multi-file DRL mapping strategy
  - Lambda externalization complete solution with independent SMAP
  - Framework code detection algorithm
  - Detailed comparison with JSP/Groovy implementations
  - 5-phase implementation plan (14-18 weeks)
  - Comprehensive testing and validation strategy

**JSR-45 Research**:
- `jsr45_smap_specification_guide.md`: Complete JSR-45 SMAP specification guide
- `jsp_groovy_drl_jsr45_comparison.md`: How JSP and Groovy handle SMAP
- `jsr45_smap_implementation_plan.md`: Implementation roadmap for Drools
- `why_no_smap_analysis.md`: Analysis of why Drools doesn't currently use SMAP
- `drools_jsr45_roadmap_investigation.md`: Investigation into JSR-45 adoption

**Scenario Analysis**:
- `drl_line_mapping_complete_classification.md`: Complete classification of line mapping types (M1-M5)
- `drl_line_mapping_implementation_details.md`: Detailed implementation for each mapping scenario
- `modify_multiline_mapping_examples.md`: How to handle multiline modify statements

**Source Code**:
- `RULE_COMPILATION_FLOW.md`: DRL compilation pipeline details

**Drafts**:
- `drl_debug_plan.md`: Initial debugging plan
- `drl_debug_plan_evaluation.md`: Evaluation of the debug plan
- `codex_review.md`: Review of existing debugging infrastructure

### Documentation Naming Conventions

- Use lowercase with underscores: `feature_name_description.md`
- Include date in document header: `**文档日期**: 2025-12-11`
- Use descriptive names that reflect content
- Prefix with category when ambiguous: `jsr45_`, `drl_`, `drools_`

### Document Structure Best Practices

1. **Header Section**:
   - Document title
   - Date, version, status
   - Purpose/目的
   - Author (optional)

2. **Table of Contents**: For documents >100 lines

3. **Executive Summary**: For major design documents

4. **Main Content**:
   - Clear section hierarchy
   - Code examples with syntax highlighting
   - Diagrams in markdown format
   - References to related documents

5. **Appendix/References**: For external links and related documents
