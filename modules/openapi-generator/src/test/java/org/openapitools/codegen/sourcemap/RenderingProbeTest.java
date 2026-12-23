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

import com.github.jknack.handlebars.Handlebars;
import com.github.jknack.handlebars.io.AbstractTemplateLoader;
import com.github.jknack.handlebars.io.StringTemplateSource;
import com.github.jknack.handlebars.io.TemplateSource;
import com.samskivert.mustache.Mustache;
import org.openapitools.codegen.ClientOptInput;
import org.openapitools.codegen.CodegenProperty;
import org.openapitools.codegen.DefaultCodegen;
import org.openapitools.codegen.config.CodegenConfigurator;
import org.openapitools.codegen.config.GlobalSettings;
import org.openapitools.codegen.languages.OpenAPIYamlGenerator;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertSame;

public class RenderingProbeTest {
    private static final String LOOPS = "{{#pets}}{{>field}}{{/pets}}|{{#owners}}{{>field}}{{/owners}}";
    private static final String FIELD = "{{name}}";
    private static final String LABEL = "{{label}}";
    private static final String ESCAPED = "petId:A&amp;B";

    @AfterMethod
    public void reset() {
        GlobalSettings.reset();
    }

    @Test
    public void javaNames() throws IOException {
        checkNames("java");
    }

    @Test
    public void typeScriptNames() throws IOException {
        checkNames("typescript-fetch");
    }

    private void checkNames(String generator) throws IOException {
        ClientOptInput input = new CodegenConfigurator().setGeneratorName(generator)
                .setInputSpec(GeneratorInventoryTest.SPEC).toClientOptInput();
        DefaultCodegen config = (DefaultCodegen) input.getConfig();
        config.setOpenAPI(input.getOpenAPI());
        config.processOpts();
        Map<String, Object> data = new HashMap<>();
        List<Map<String, Object>> contexts = new ArrayList<>();
        for (String model : List.of("Pet", "Owner")) {
            CodegenProperty property = config.fromModel(model,
                    input.getOpenAPI().getComponents().getSchemas().get(model)).vars.get(0);
            assertEquals(property.baseName, "pet-id");
            assertEquals(property.name, "petId");
            Map<String, Object> context = Map.of("name", property.name, "label", "A&B", "model", model);
            contexts.add(context);
            data.put(model.equals("Pet") ? "pets" : "owners", List.of(context));
        }

        for (boolean handlebars : List.of(false, true)) {
            Probe plain = new Probe(false);
            Probe traced = new Probe(true);
            String baseline = plain.render(handlebars, data);
            String result = traced.render(handlebars, data);
            assertEquals(result.getBytes(StandardCharsets.UTF_8), baseline.getBytes(StandardCharsets.UTF_8));
            assertEquals(result, ESCAPED + "|" + ESCAPED);
            assertEquals(traced.spans, List.of("0:5:petId", "6:13:A&amp;B", "14:19:petId", "20:27:A&amp;B"), "handlebars=" + handlebars);
            assertEquals(traced.origins.size(), 4);
            for (int i = 0; i < 4; i++) {
                assertSame(traced.origins.get(i), contexts.get(i / 2));
            }
        }
    }

    @Test
    public void yamlIsOneExpression() throws IOException {
        ClientOptInput input = new CodegenConfigurator().setGeneratorName("openapi-yaml")
                .setInputSpec(GeneratorInventoryTest.SPEC).toClientOptInput();
        Map<String, Object> data = new HashMap<>();
        data.put("openAPI", input.getOpenAPI());
        ((OpenAPIYamlGenerator) input.getConfig()).generateYAMLSpecFile(data);
        String expression = Files.readString(Path.of("src/main/resources/openapi-yaml/openapi.mustache"));
        assertEquals(expression, "{{{openapi-yaml}}}");
        String baseline = Mustache.compiler().compile(expression).execute(data);
        Probe probe = new Probe(true);
        probe.mustache(data, probe.wrap(expression), "{{>field}}");
        assertEquals(probe.out.toString().getBytes(StandardCharsets.UTF_8), baseline.getBytes(StandardCharsets.UTF_8));
        assertEquals(probe.spans, List.of("0:" + baseline.length() + ":" + data.get("openapi-yaml")));
        assertEquals(probe.origins.size(), 1);
        assertEquals(baseline, data.get("openapi-yaml"));
    }

    // Test-only sections associate UTF-16 spans with the active context
    // and the text after escaping, without modifying the emitted bytes.
    private static class Probe {
        final StringWriter out = new StringWriter();
        final List<Object> origins = new ArrayList<>();
        final List<String> spans = new ArrayList<>();
        final boolean enabled;
        int cursor;

        Probe(boolean enabled) {
            this.enabled = enabled;
        }

        String wrap(String expression) {
            return enabled ? "{{#trace}}" + expression + "{{/trace}}" : expression;
        }

        void capture(Object context, String text) {
            int start = cursor;
            cursor += text.length();
            origins.add(context);
            spans.add(start + ":" + (start + text.length()) + ":" + text);
        }

        // Handlebars buffers sections before writing them. Count literal fragments
        // at evaluation time too, so offsets do not depend on outer writer flushes.
        String literal(String text, boolean handlebars) {
            return enabled && handlebars ? "{{#literal}}" + text + "{{/literal}}" : text;
        }

        String render(boolean handlebars, Map<String, Object> data) throws IOException {
            String partial = wrap(FIELD) + literal(":", handlebars) + wrap(LABEL);
            if (handlebars) {
                Handlebars engine = new Handlebars(new AbstractTemplateLoader() {
                    @Override
                    public TemplateSource sourceAt(String location) {
                        return new StringTemplateSource(location, partial);
                    }
                });
                engine.registerHelper("literal", (value, options) -> {
                    String text = options.fn().toString();
                    cursor += text.length();
                    return new Handlebars.SafeString(text);
                });
                engine.registerHelper("trace", (value, options) -> {
                    String text = options.fn().toString();
                    capture(options.context.model(), text);
                    return new Handlebars.SafeString(text);
                });
                engine.compileInline(LOOPS.replace("|", literal("|", true))).apply(data, out);
            } else {
                mustache(data, partial, LOOPS);
            }
            return out.toString();
        }

        void mustache(Map<String, Object> data, String partial, String template) throws IOException {
            Map<String, Object> root = new HashMap<>(data);
            root.put("trace", (Mustache.Lambda) (fragment, writer) -> {
                String text = fragment.execute();
                cursor = out.getBuffer().length();
                capture(fragment.context(), text);
                writer.write(text);
            });
            Mustache.compiler().withLoader(name -> new StringReader(partial))
                    .compile(template).execute(root, out);
        }
    }
}
