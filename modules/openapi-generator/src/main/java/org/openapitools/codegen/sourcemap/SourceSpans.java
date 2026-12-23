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
import org.openapitools.codegen.api.TemplatingEngineAdapter.Trace;
import org.openapitools.codegen.sourcemap.SourceIndex.Entry;
import org.openapitools.codegen.sourcemap.SourceOrigins.Location;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Collect only expressions that resolve to an unambiguous source. */
public final class SourceSpans implements Trace {
    // Match structural OpenAPI positions, never name/operationId fields in arbitrary payloads.
    private static final String PATH_ITEM = "/(?:paths/~1[^/]*|webhooks/[^/]+|components/pathItems/[^/]+)";
    private static final String OPERATION = PATH_ITEM + "/(?:get|put|post|delete|options|head|patch|trace|query)";
    private static final Pattern IDENTIFIER = Pattern.compile(
            OPERATION + "/operationId|(?:" + PATH_ITEM + "|" + OPERATION + ")/parameters/[0-9]+/name"
                    + "|/(?:components/)?parameters/[^/]+/name|/tags/[0-9]+/name");

    public static final class Span {
        public final int start;
        public final int end;
        public final Location location;

        public Span(int start, int end, Location location) {
            this.start = start;
            this.end = end;
            this.location = location;
        }
    }

    private final SourceOrigins origins;
    public final List<Span> spans = new ArrayList<>();
    private final List<int[]> documents = new ArrayList<>();

    public SourceSpans(SourceOrigins origins) {
        this.origins = origins;
    }

    @Override
    public void expression(Object context, String field, Object owner, int start, int end) {
        if ("openapi-yaml".equals(field) || "openapi-json".equals(field)) {
            documents.add(new int[]{start, end});
            return;
        }
        Location location = origins.resolve(context, field, owner instanceof CodegenModel ? (CodegenModel) owner : null);
        if (location != null) {
            spans.add(new Span(start, end, location));
        }
    }

    public void finish(String text) throws IOException {
        for (int[] document : documents) {
            serialized(text.substring(document[0], document[1]), document[0]);
        }
    }

    public void serialized(String text, int offset) throws IOException {
        SourceIndex output = new SourceIndex(Path.of("output"), text);
        for (Entry item : output.entries().values()) {
            Entry source = origins.index.get(item.pointer);
            if (source == null && item.pointer.startsWith("/components/schemas/")) {
                int separator = item.pointer.indexOf('/', "/components/schemas/".length());
                if (separator > 0) {
                    source = origins.index.definition(origins.index.get(item.pointer.substring(0, separator)));
                    for (String token : item.pointer.substring(separator + 1).split("/", -1)) {
                        source = origins.index.get(source, token.replace("~1", "/").replace("~0", "~"));
                    }
                }
            }
            if (source == null) {
                continue;
            }
            if (item.key >= 0 && source.key >= 0) {
                int start = item.key;
                boolean quoted = text.charAt(start) == '"' || text.charAt(start) == '\'';
                if (quoted) {
                    start++;
                }
                if (text.startsWith(item.name, start) && !item.name.isEmpty()) {
                    spans.add(new Span(start + offset, start + offset + item.name.length(), new Location(source, true)));
                }
            }
            if (item.scalar != null && item.scalar.equals(source.scalar)
                    && (item.pointer.endsWith("/$ref") || IDENTIFIER.matcher(item.pointer).matches())) {
                spans.add(new Span(item.value + offset, item.end + offset, new Location(source, false)));
            }
        }
    }

    /** Map UTF-16 offsets across whitespace-only changes in rendered text. */
    public static int[] whitespaceOffsets(String original, String actual) throws IOException {
        int[] positions = new int[original.length()];
        int j = 0;
        for (int i = 0; i < original.length(); i++) {
            if (Character.isWhitespace(original.charAt(i))) {
                positions[i] = -1;
                continue;
            }
            while (j < actual.length() && Character.isWhitespace(actual.charAt(j))) {
                j++;
            }
            if (j == actual.length() || actual.charAt(j) != original.charAt(i)) {
                throw new IOException("Formatter changed tokens");
            }
            positions[i] = j++;
        }
        if (!actual.substring(j).isBlank()) {
            throw new IOException("Formatter added tokens");
        }
        return positions;
    }
}
