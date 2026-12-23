# ECMA-426 source maps in OpenAPI Generator

A developer should be able to click a generated name and reach its exact location in the original OpenAPI document. This should work across all built-in generators, including documentation generators, server stubs and generators that emit new specifications. This plan is based on [haakonph/openapi-generator on master](https://github.com/haakonph/openapi-generator/tree/master).

## Expected behavior

With the proposed `--source-map` flag, a file such as `Pet.java` gets a companion `Pet.java.map`. With the flag off, files, metadata and the generation process stay unchanged. With the flag on, the generated code remains byte-for-byte identical under otherwise identical conditions. A consumer can locate the map by appending `.map` to the filename.

Start with this test. Have `api.yaml` reference `models/pet.yaml`, which declares a property named `pet-id`. Generate the field as `petId` and use an independent source map reader to look up a position inside the name. The result must point to the `pet-id` key in `models/pet.yaml` at the correct line and column. Repeat the property name in another model to catch implementations that rely on text matching alone.

| Generated text | Expected source location |
|---|---|
| Model name | Schema key in the defining file. For an unnamed external root, use the original key that supplied the name when available. |
| Field or parameter name | Property key or the value of the parameter’s `name` |
| Method name | Value of `operationId`, falling back to the HTTP method key under the correct path |
| Reference to a type | Local `$ref` value. The declaration itself points to the definition. |
| Generated inline model | Original inline schema before assignment of a synthetic name |
| Literal template text and synthetic code with no clear origin | Leave unmapped. A lookup must never inherit the previous field’s location. |

## Implementation in six pull requests

### 1. Inventory generators and assess template engine risks

Discover implementations the same way the CLI does and compare them with the [service registry](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/resources/META-INF/services/org.openapitools.codegen.CodegenConfig), which contained 173 unique class entries at review time. Report by generator name. Record the template engine, library variant, file types, direct writes, serialization and post-processing. Give each generator a runnable project example or a minimal test specification.

Prototype with Java, TypeScript Fetch, a Handlebars test and OpenAPI YAML. Demonstrate that identical names in different loops remain distinguishable through partials, escaping and renaming. Verify byte equality. Check whether the engines expose both the active context and emitted text for each expression. If needed, prototype a small hook in expression evaluation before expanding coverage. Avoid searching the finished code or inserting hidden markers.

### 2. Capture positions before parsing changes the documents

[CodegenConfigurator](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/config/CodegenConfigurator.java#L730) enables reference resolution during loading. Capture the raw contents at load time, including external references. Share a document buffer between the parser and the location index. Check whether the parser’s loader can be extended. If needed, introduce a document provider shared by both. Preserve existing network, authentication and relative URI resolution rules.

Index the start of each key and value by document URI and RFC 6901 JSON Pointer. Use YAML events and JSON tokens with position information. Convert offsets against the original text. Test CRLF, emoji, YAML aliases, slash and tilde escaping, and circular references. Keep use sites separate from definitions. Let Java callers supplying a parsed OpenAPI model provide the index through `ClientOptInput`. Report missing source text clearly.

### 3. Preserve origins through code generation

Keep a per-run table of objects, fields and usage contexts. Shared schema objects may have multiple use sites, so identity alone is insufficient. Keep tracking data out of serializable `vendorExtensions`.

Carry origins through [normalization and flattening](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/DefaultGenerator.java#L272), renaming, copying and generator-specific transformations. Integrate with [DefaultCodegen](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/DefaultCodegen.java#L3533) in `fromModel`, `fromProperty`, `fromOperation` and `fromParameter`. Cover responses, request bodies, enum values and webhooks. Provide a common helper for overrides to copy origins. When combining sources, select a unique declaration if one exists. Otherwise record the coverage gap.

### 4. Measure positions during rendering

[TemplateManager.write](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/TemplateManager.java#L184) currently receives completed text. Extend [TemplatingEngineAdapter](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator-core/src/main/java/org/openapitools/codegen/api/TemplatingEngineAdapter.java) with a backward-compatible default method that can return text and spans. Existing third-party engines can return text and report that tracking is unavailable.

Implement tracking in [Mustache](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/templating/MustacheEngineAdapter.java#L107) and [Handlebars](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/templating/HandlebarsEngineAdapter.java#L105). Associate the current object and field name with the start and end of the actual output after escaping and indentation. Handle partials, lambdas, helpers and multiline text. Pair a counting Writer with information about the expression being rendered.

[OpenAPI YAML](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/languages/OpenAPIYamlGenerator.java#L131) passes the whole document as a single value. Index the serialized result by structure, join it to the origin table and shift spans when inserting the document. Apply the same approach to JSON. Provide a common method for generators that write directly to register files and spans.

### 5. Write and validate maps against the final files

Follow [ECMA-426](https://tc39.es/ecma426/). Emit regular v3 maps with `version: 3`, `file`, `sources`, `names` and Base64 VLQ-encoded `mappings`. Store original names in `names`. Sort by generated position. Start a segment on each affected line and emit an unmapped segment wherever literal text resumes. Test adjacent columns and line boundaries.

Use zero-based lines and UTF-16 code units internally for text. Document this as a project convention for text languages beyond JavaScript and CSS. Exclude binaries and unchanged static copies. Use URLs relative to the map or configured logical source identifiers. Omit `sourcesContent` by default and strip secrets, absolute local paths and credentials. Avoid adding generic comments to source files. Automatic discovery in IDEs and browsers requires separate integration. For compiled TypeScript, compose any JavaScript map with the TypeScript map during the build.

Collect candidates in [DefaultGenerator](https://github.com/haakonph/openapi-generator/blob/master/modules/openapi-generator/src/main/java/org/openapitools/codegen/DefaultGenerator.java#L1408). Finalize after both `postProcessFile` and `config.postProcess()`. Adjust the order of `FILES` generation when enabled and include maps in the returned file list and any enabled metadata. When a formatter changes output, compose its map with the original map or use a verifiable formatter-specific adapter. If accurate mapping is impossible, report the gap and prevent stale maps. Only clean up previous generator-owned maps for rewritten files.

Respect dry runs, ignore rules, skip-overwrite, minimal-update and partial generation. Check for collisions with existing maps before writing. Test minimal-update explicitly because source positions can move while generated code stays identical.

### 6. Roll out to every generator

Expose the same switch through the CLI, Java API, Maven and Gradle. Document map lookup, exclusions and third-party engine integration. Start with Java, Spring, TypeScript Fetch, Python, Go with formatting, Markdown, OpenAPI JSON and YAML. Expand by shared engine and output method, then resolve remaining generator-specific gaps.

## Acceptance criteria

- CI discovers new generators automatically. Every registered generator has a runnable test with explicit expected mappings for its file types. An empty map alone cannot pass.
- An independent consumer such as `@jridgewell/trace-mapping` queries actual positions in final files. Test both successful lookups and unmapped literal text. Verify the line numbering convention at the reader API boundary.
- Report expected and correct lookups, incorrect results, missing results and reasons for file exclusions per generator. All expected lookups must match. Keep generators with unresolved gaps open in the matrix.
- Run a representative subset on each PR and the full matrix in parallel in CI before release. Compare generated content with the feature on and off, measure runtime and memory on large specifications, and test concurrent runs.
- Move a key in an external YAML file while keeping the generated code unchanged. Verify that the map points to the new line. In another test, change code after rendering and verify that no incorrect map is published.

**First decision point.** At the end of PR 1, use the inventory and prototype to estimate the remaining engine work and the number of generators requiring special handling.
