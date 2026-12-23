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

import java.nio.file.Path;
import org.testng.annotations.Test;

import static org.testng.Assert.*;

public class SourceIndexTest {
    @Test
    public void positionsAndAliases() throws Exception {
        String text = "a: &alias\r\n  x/y~: 😀\r\nb: *alias\r\n";
        SourceIndex index = new SourceIndex(Path.of("root.yaml"), text);
        SourceIndex.Entry entry = index.get("/b/x~1y~0");
        assertEquals(entry.key, text.indexOf("x/y"));
        assertEquals(entry.line(entry.key), 1);
        assertEquals(entry.column(entry.value), 8);
        assertEquals(entry.end - entry.value, 2);
        String json = "{\"😀\":0,\"k\":[\"hello\"]}";
        index = new SourceIndex(Path.of("root.json"), json);
        assertEquals(index.get("/k").key, json.indexOf("\"k\""));
        assertEquals(index.get("/k/0").value, json.indexOf("\"hello\""));
    }

    @Test
    public void externalAndCyclicReferences() throws Exception {
        SourceIndex index = new SourceIndex(Path.of("api.yaml"), "a: {$ref: 'pet.yaml#/Pet'}\nb: {$ref: '#/b'}");
        index.add(Path.of("pet.yaml"), "Pet: {type: string}");
        assertEquals(index.definition(index.get("/a")).name, "Pet");
        assertNull(index.definition(index.get("/b")));
    }
}
