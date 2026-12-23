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

import org.openapitools.codegen.CodegenModel;
import org.openapitools.codegen.CodegenProperty;
import org.openapitools.codegen.api.TemplatingEngineAdapter;
import org.openapitools.codegen.api.TemplatingExecutor;
import org.openapitools.codegen.templating.HandlebarsEngineAdapter;
import org.openapitools.codegen.templating.MustacheEngineAdapter;
import org.testng.annotations.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.testng.Assert.assertEquals;

public class TracedAdaptersTest {
    @Test
    public void nestedModelSectionPreservesOuterPropertyOwner() throws Exception {
        List<CodegenModel> models = new ArrayList<>();
        for (String name : List.of("Owner", "Pet")) {
            CodegenModel model = new CodegenModel();
            model.classname = name;
            CodegenProperty field = new CodegenProperty();
            field.name = "petId";
            model.vars.add(field);
            models.add(model);
        }
        TemplatingExecutor executor = new TemplatingExecutor() {
            @Override
            public String getFullTemplateContents(String name) {
                return "{{#models}}{{#vars}}{{#models}}{{classname}}{{/models}}{{name}}{{/vars}}{{/models}}";
            }

            @Override
            public Path getFullTemplatePath(String name) {
                return Path.of(name);
            }
        };
        List<Object> owners = new ArrayList<>();
        new MustacheEngineAdapter().compileTemplateWithTrace(executor, Map.of("models", models), "test.mustache",
                (context, key, owner, start, end) -> {
                    if ("name".equals(key)) {
                        owners.add(owner);
                    }
                });
        assertEquals(owners, models);
    }

    @Test
    public void trackUnmodifiedPartialAndEscaping() throws Exception {
        for (TemplatingEngineAdapter engine : List.of(new MustacheEngineAdapter(), new HandlebarsEngineAdapter())) {
            TemplatingExecutor executor = new TemplatingExecutor() {
                @Override
                public String getFullTemplateContents(String name) {
                    return name.contains("field") ? "({{name}})" : "{{#rows}}{{>field}}{{/rows}}";
                }

                @Override
                public Path getFullTemplatePath(String name) {
                    return Path.of(name);
                }
            };
            Map<String, Object> data = Map.of("rows", List.of(Map.of("id", 1, "name", "a&b"),
                    Map.of("id", 2, "name", "a&b")));
            List<String> spans = new ArrayList<>();
            String text = engine.compileTemplateWithTrace(executor, data, "test.mustache",
                    (context, key, owner, start, end) -> spans.add(((Map<?, ?>) context).get("id")
                            + ":" + key + ":" + start + ":" + end));
            assertEquals(text, engine.compileTemplate(executor, data, "test.mustache"));
            assertEquals(text, "(a&amp;b)(a&amp;b)");
            assertEquals(spans, List.of("1:name:1:8", "2:name:10:17"), engine.getIdentifier());
        }
    }
}
