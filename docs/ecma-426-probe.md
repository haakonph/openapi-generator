# ECMA-426 generator inventory and rendering experiment

The [inventory](ecma-426-inventory.tsv) records 286 successful runs across all 173 built-in generator names at `5c6bd027`. Each generator ran once without an explicit library and once per advertised library. An explicit library may match the default. All runs used [the same small OpenAPI document](../modules/openapi-generator/src/test/resources/sourcemap/pets.yaml).

## Reproduce the inventory

From the repository root, run

```sh
./mvnw -pl modules/openapi-generator -am test \
  -Dtest=GeneratorInventoryTest,RenderingProbeTest \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -DsourceMap.inventory=true -Djacoco.skip=true
diff -u docs/ecma-426-inventory.tsv modules/openapi-generator/target/source-map-inventory.tsv
```

Without the inventory flag the tests still check CLI discovery against the production service registry and run the rendering probes. The flag adds full generation in temporary directories. The test fails on missing providers, duplicate names, generation errors or empty output. It supplies the required serialization, date and Spring settings for four Kotlin variants. Review differences before updating the snapshot. Fixture paths are relative to the generator module.

## What the columns measure

- **Engine and file types.** The configured engine and observed extensions or extensionless filenames include supporting files and copied assets. Of 286 runs, 285 used Mustache and one used Handlebars (`gdscript`).
- **Outside processor.** These files existed on disk without a corresponding write through the observed `TemplateProcessor`. The `openapi` and `scala-cask` generators wrote JSON, and `n8n` produced two TypeScript files. The `java-dubbo` exception was an ignore file. This check cannot detect an overwrite of an already recorded path.
- **Serialized spec in bundle.** For 42 generator names at least one template received a string under `openapi-json` or `openapi-yaml`. This measures availability. A template may ignore the value. Direct writes are tracked separately.
- **File hook and final hook.** The columns name the class that overrides `postProcessFile` (129 generator names) or `postProcess` (21 names), including inherited overrides. A dash means the base implementation. The experiment leaves optional external formatters disabled. An override alone says nothing about whether a file changed.

These observations cover one input and the listed options. Other inputs, security schemes, custom templates and external formatters can activate additional paths. Successful generation does not establish source map coverage or compilation of the output.

## Rendering results and recommendation

[RenderingProbeTest](../modules/openapi-generator/src/test/java/org/openapitools/codegen/sourcemap/RenderingProbeTest.java) takes real Java and TypeScript Fetch model names through small, deliberately instrumented partials in both engines. The two `pet-id` properties become identical `petId` strings in different loops. The tests check context identity, half-open UTF-16 offsets for names and escaped text, and byte equality with uninstrumented rendering. The YAML probe uses the generator's serializer and bundled template.

| Engine or output | Observed behavior | Next implementation step |
| --- | --- | --- |
| JMustache | A section lambda can access the active context and render an escaped fragment. The outer writer gives the correct start offset in this fixture. | Track expression boundaries in the adapter and test nested lambdas, indentation and buffered fragments. |
| Handlebars | A block helper exposes the context and escaped output. Buffering caused multiple expressions to see offset zero in the outer writer. Counting literal and dynamic fragments in evaluation order fixed this fixture. | Track spans locally in each buffer and rebase them when appending. Test helpers that reorder, repeat or discard fragments. |
| OpenAPI YAML | The whole serialized document appears as one expression. | Join a structural index of serialized keys and values to source origins before inserting the text. |

Neither adapter currently exposes a general callback for every expression in an unchanged template. The test wrappers establish feasibility for these examples only. They emit no marker text. Production tracing still needs a transparent hook or template instrumentation with byte-equivalence tests against stock templates.

Proceed with the source location index. Before rolling out rendering support, test transparent tracing on stock Java and TypeScript Fetch templates, add coverage for direct writes, and validate spans after post-processing. Keep source map emission disabled until those checks pass.
