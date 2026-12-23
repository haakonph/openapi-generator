# Source maps for OpenAPI Generator

Enable the experimental source map option to trace generated names back to local OpenAPI YAML or JSON. Generation defaults to off. For a traced file such as `models/Pet.ts` the generator writes `models/Pet.ts.map` and leaves the source code free of linking comments.

```sh
openapi-generator-cli generate -g typescript-fetch \
  -i modules/openapi-generator/src/test/resources/sourcemap/pets.yaml \
  -o client --source-map
```

| Entry point | Opt in |
| --- | --- |
| CLI | `--source-map` |
| Java | `new CodegenConfigurator().setSourceMap(true)` with the usual input, output and generator settings |
| Preparsed Java model | `input.sourceIndex(new SourceIndex(specPath, originalText))` on the corresponding `ClientOptInput`. Use `index.add(path, text)` for other source documents. |
| Maven | `<sourceMap>true</sourceMap>` or `-Dopenapi.generator.maven.plugin.sourceMap=true` |
| Gradle Kotlin DSL | `openApiGenerate { sourceMap.set(true) }` |

## Look up a position

Install `@jridgewell/trace-mapping` and run this example from the same directory as the CLI command.

```js
const fs = require('node:fs');
const { TraceMap, originalPositionFor } = require('@jridgewell/trace-mapping');
const file = 'client/models/Pet.ts';
const lines = fs.readFileSync(file, 'utf8').split(/\r?\n/);
const row = lines.findIndex(line => line.includes('petId?:'));
const map = new TraceMap(fs.readFileSync(file + '.map', 'utf8'));
console.log(originalPositionFor(map, { line: row + 1, column: lines[row].indexOf('petId') + 2 }));
```

The expected original name is `pet-id` on line 35 at column 8. Resolve the returned source URL relative to the map. This reader uses one-based line numbers. The map uses zero-based lines and columns. All text targets use UTF-16 columns by project convention. Editors need a consumer that knows how to find the companion file. When compiling TypeScript, compose the compiler's JS-to-TS map with this TS-to-OpenAPI map in the build.

## Scope and limitations

- The built-in loader requires a local input. The v3 parser shares the root text with the index. External references below the root file's directory are read separately on demand. Keep inputs stable during generation. No new remote downloads are made by the index. Supply additional documents explicitly through the Java API. Swagger 2 conversion and transformations that lose the original pointers can leave gaps.
- Model and property names, operations, parameters, enum values, selected reference sites and serialized specification keys are mapped when their origins are available. The generator skips copied assets and files with no resolved expressions. Static text has no source. The absence of a map is meaningful.
- The returned list includes written maps. The normal metadata settings control the FILES manifest. Existing unrelated maps are preserved. Generator-owned maps carry the extension `x_openapi_generator`. Keep generated maps with their matching code. A run with the option disabled leaves previous maps untouched.
- Output paths and names can disclose project structure. Sources are relative and the generator omits `sourcesContent`. Review artifacts before distributing them.
- Mustache traces resolver results that reach the writer. Buffered lambdas may discard origins. Handlebars executes an additional instrumented pass. Use side-effect-free helpers. Only verified fragments are published. Third-party engines can override `TemplatingEngineAdapter.compileTemplateWithTrace` and report half-open expression spans. Generators that copy data can use `sourceOrigins.copy`. Direct writers can register spans with `sourceMaps.register`.
- After post-processing, only unchanged text or intact expressions with verified whitespace alignment are accepted. Go doc comment separators receive special handling. A formatter that changes other tokens causes the map to be withheld. Consumers should check generation warnings and should never substitute a map from a different build.

## Reproduce coverage

From the repository root with JDK 21 and Node 22 or newer, run the commands below. Use a fresh sample directory for each run.

```sh
work=$(mktemp -d)
mkdir "$work/samples"
./mvnw -B -ntp -pl modules/openapi-generator -am test \
  -Dtest='GeneratorInventoryTest,SourceIndexTest,SourceOriginsTest,SourceMapsTest,TracedAdaptersTest,RenderingProbeTest' \
  -Dsurefire.failIfNoSpecifiedTests=false -Djacoco.skip=true \
  -DsourceMap.samples="$work/samples"
npm install --prefix "$work/reader" --ignore-scripts @jridgewell/trace-mapping@0.3.31
NODE_PATH="$work/reader/node_modules" node bin/source-maps/verify.cjs "$work/samples"
```

The [expectations](../bin/source-maps/expected.tsv) list source tokens by output extension for each generator and explicit library variant. They were established from the two-model fixture and checked against its original line and column positions. The [verifier](../bin/source-maps/verify.cjs) checks the generated file, relative URL, mapped and unmapped lookups, and the complete list of configurations. New configurations require explicit expectations. Inspect the emitted code and source locations before changing the list. The fixture exercises 173 generators and 286 configurations. It cannot establish coverage of every OpenAPI construct or custom template.
