/*
 * Copyright 2018 OpenAPI-Generator Contributors (https://openapi-generator.tech)
 * Copyright 2018 SmartBear Software
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.openapitools.codegen.sourcemap;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.commons.io.FileUtils;
import org.openapitools.codegen.ClientOptInput;
import org.openapitools.codegen.DefaultGenerator;
import org.openapitools.codegen.api.TemplatingExecutor;
import org.openapitools.codegen.config.CodegenConfigurator;
import org.openapitools.codegen.config.GlobalSettings;
import org.openapitools.codegen.templating.MustacheEngineAdapter;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.testng.Assert.*;

public class SourceMapsTest {
    private Path temp;
    private Path spec;
    private Path model;

    @BeforeMethod
    public void setup() throws IOException {
        temp = Files.createTempDirectory("oas-map");
        spec = Files.copy(Path.of("src/test/resources/sourcemap/pets.yaml"), temp.resolve("spec with space.yaml"));
        model = temp.resolve("client/models/Pet.ts");
    }

    @AfterMethod
    public void cleanup() throws IOException {
        GlobalSettings.reset();
        FileUtils.deleteDirectory(temp.toFile());
    }

    private List<File> run(boolean maps, boolean skip, boolean dry) {
        CodegenConfigurator setup = new CodegenConfigurator().setGeneratorName("typescript-fetch")
                .setInputSpec(spec.toString()).setSourceMap(maps).setSkipOverwrite(skip)
                .setEnableMinimalUpdate(!skip).setOutputDir(temp.resolve("client").toString());
        return new DefaultGenerator(dry).opts(setup.toClientOptInput()).generate();
    }

    @Test
    public void traceStockTemplatesWithoutChangingGeneratedText() throws IOException {
        for (String generator : List.of("java", "typescript-fetch", "openapi-yaml")) {
            Path dir = temp.resolve(generator);
            CodegenConfigurator setup = new CodegenConfigurator().setGeneratorName(generator)
                    .setInputSpec(spec.toString()).setOutputDir(dir.toString())
                    .addAdditionalProperty("hideGenerationTimestamp", true);
            new DefaultGenerator().opts(setup.toClientOptInput()).generate();
            String file = "java".equals(generator) ? "src/main/java/org/openapitools/client/model/Pet.java"
                    : "typescript-fetch".equals(generator) ? "models/Pet.ts" : "openapi/openapi.yaml";
            Path output = dir.resolve(file);
            byte[] baseline = Files.readAllBytes(output);
            new DefaultGenerator().opts(setup.setSourceMap(true).toClientOptInput()).generate();
            assertEquals(Files.readAllBytes(output), baseline, generator);
            JsonNode map = MapEncoder.JSON.readTree(Path.of(output + ".map").toFile());
            assertTrue(map.path("names").toString().contains("pet-id"), generator);
            assertFalse(map.path("mappings").asText().isEmpty(), generator);
        }
    }

    @Test
    public void traceCopiedParametersAndInlineEnumsInStockTemplates() throws IOException {
        Files.writeString(spec, Files.readString(spec)
                .replace("operationId: listPets", "operationId: listPets\n      parameters:\n"
                        + "        - {name: page-size, in: query, schema: {type: integer}}")
                .replace("        pet-id:", "        status: {type: string, enum: [active, disabled]}\n        pet-id:"));
        for (String generator : List.of("java", "typescript-fetch")) {
            ClientOptInput input = new CodegenConfigurator().setGeneratorName(generator).setSourceMap(true)
                    .setInputSpec(spec.toString()).setOutputDir(temp.resolve(generator).toString()).toClientOptInput();
            List<String> pointers = new ArrayList<>();
            input.getConfig().setTemplatingEngine(new MustacheEngineAdapter() {
                @Override
                public String compileTemplateWithTrace(TemplatingExecutor executor, Map<String, Object> bundle,
                                                       String template, Trace trace) throws IOException {
                    String text = super.compileTemplateWithTrace(executor, bundle, template, trace);
                    for (SourceSpans.Span span : ((SourceSpans) trace).spans) {
                        String token = text.substring(span.start, span.end);
                        if (token.equalsIgnoreCase("active") || token.equals("page-size") || token.equals("pageSize")) {
                            pointers.add(token.toLowerCase(java.util.Locale.ROOT) + ":" + span.location.entry.pointer);
                        }
                    }
                    return text;
                }
            });
            new DefaultGenerator().opts(input).generate();
            for (String token : List.of("page-size", "pagesize")) {
                assertTrue(pointers.contains(token + ":/paths/~1pets/get/parameters/0/name"), generator + pointers);
            }
            for (String owner : List.of("Owner", "Pet")) {
                assertTrue(pointers.contains("active:/components/schemas/" + owner + "/properties/status/enum/0"),
                        generator + pointers);
            }
        }
    }

    @Test
    public void serializedExamplesAndExtensionsDoNotSupplyIdentifierValues() throws IOException {
        String text = "info:\n  x-example: {name: PrivateName, operationId: PrivateOperation}\n"
                + "paths:\n  /pets:\n    get:\n      operationId: listPets\n"
                + "      parameters: [{name: limit, in: query, example: {name: PrivateExample}}]\n";
        SourceIndex index = new SourceIndex(spec, text);
        SourceSpans trace = new SourceSpans(new SourceOrigins(index, new io.swagger.v3.oas.models.OpenAPI()));
        trace.serialized(text, 0);
        JsonNode names = MapEncoder.JSON.readTree(new MapEncoder().encode(model, text, trace.spans)).get("names");
        assertTrue(names.toString().contains("listPets"));
        assertTrue(names.toString().contains("limit"));
        assertFalse(names.toString().contains("Private"));
    }

    @Test
    public void trackExternalPropertyAndRefreshMapAlone() throws IOException {
        Path external = temp.resolve("pet.yaml");
        Files.writeString(external, "type: object\nproperties:\n  pet-id: {type: string}\n");
        String input = Files.readString(spec);
        Files.writeString(spec, input.substring(0, input.indexOf("    Pet:"))
                + "    Pet:\n      $ref: './pet.yaml'\n" + input.substring(input.indexOf("    Owner:")));
        Path map = Path.of(model + ".map");
        run(false, false, false);
        byte[] before = Files.readAllBytes(model);
        assertFalse(Files.exists(map));
        assertTrue(run(true, false, false).contains(map.toFile()));
        assertEquals(Files.readAllBytes(model), before);
        JsonNode first = MapEncoder.JSON.readTree(map.toFile());
        assertEquals(first.path("version").asInt(), 3);
        assertTrue(first.path("sources").toString().contains("../../pet.yaml"));
        assertTrue(first.path("names").toString().contains("pet-id"));
        assertFalse(first.has("sourcesContent"));
        assertTrue(Files.readString(temp.resolve("client/.openapi-generator/FILES")).contains("models/Pet.ts.map"));
        Files.writeString(external, "\n" + Files.readString(external));
        run(true, false, false);
        assertEquals(Files.readAllBytes(model), before);
        assertNotEquals(MapEncoder.JSON.readTree(map.toFile()).path("mappings"), first.path("mappings"));
    }

    @Test
    public void respectSkipDryRunIgnoreAndMapOwnership() throws IOException {
        Path map = Path.of(model + ".map");
        run(true, false, true);
        assertFalse(Files.exists(map));
        run(false, false, false);
        run(true, true, false);
        assertFalse(Files.exists(map));
        Files.writeString(temp.resolve("client/.openapi-generator-ignore"), "*.map\n**/*.map\n");
        run(true, false, false);
        assertFalse(Files.exists(map));
        Files.writeString(temp.resolve("client/.openapi-generator-ignore"), "");
        Files.writeString(map, "{}");
        run(true, false, false);
        assertEquals(Files.readString(map), "{}");
    }

    @Test
    public void encodeMultilineAndEndSegments() throws IOException {
        SourceIndex index = new SourceIndex(spec, "x: 1");
        SourceOrigins.Location origin = new SourceOrigins.Location(index.get("/x"), true);
        SourceSpans.Span span = new SourceSpans.Span(2, 6, origin);
        String text = "😀X\r\nY!";
        byte[] bytes = new MapEncoder().encode(model, text, new java.util.ArrayList<>(List.of(span)));
        JsonNode map = MapEncoder.JSON.readTree(bytes);
        assertEquals(map.path("mappings").asText(), "EAAAA;AAAAA,C");
        assertEquals(map.path("sources").get(0).asText(), "../../spec%20with%20space.yaml");
        assertEquals(SourceMaps.alignWhitespace(" a", "\n  a",
                List.of(new SourceSpans.Span(1, 2, origin))).get(0).start, 3);
        assertThrows(IOException.class, () -> SourceMaps.alignWhitespace("a", "b", List.of()));
    }
}
