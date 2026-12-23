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

import org.openapitools.codegen.ClientOptInput;
import org.openapitools.codegen.CodegenModel;
import org.openapitools.codegen.CodegenProperty;
import org.openapitools.codegen.config.CodegenConfigurator;
import org.openapitools.codegen.config.GlobalSettings;
import org.testng.annotations.Test;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNull;

public class SourceOriginsTest {
    @Test
    public void sharedPropertyUsesOwningDeclaration() {
        try {
            ClientOptInput input = new CodegenConfigurator().setInputSpec("src/test/resources/sourcemap/pets.yaml")
                    .setGeneratorName("java").setSourceMap(true).toClientOptInput();
            SourceOrigins origins = new SourceOrigins(input.getSourceIndex(), input.getOpenAPI());
            CodegenProperty field = new CodegenProperty();
            field.baseName = "pet-id";
            assertNull(origins.resolve(field, "name", null));
            for (String name : new String[]{"Pet", "Owner"}) {
                CodegenModel owner = new CodegenModel();
                owner.name = name;
                origins.model(name, null, owner);
                assertEquals(origins.resolve(field, "name", owner).entry.pointer,
                        "/components/schemas/" + name + "/properties/pet-id");
            }
        } finally {
            GlobalSettings.reset();
        }
    }
}
