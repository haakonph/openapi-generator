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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.openapitools.codegen.sourcemap.SourceOrigins.Location;
import org.openapitools.codegen.sourcemap.SourceSpans.Span;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** ECMA-426 regular maps. Columns are UTF-16 code units for all text targets. */
final class MapEncoder {
    static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    private final Map<String, Integer> sources = new LinkedHashMap<>();
    private final Map<String, Integer> names = new LinkedHashMap<>();
    private final StringBuilder mappings = new StringBuilder();
    private int previousColumn;
    private int previousSource;
    private int previousLine;
    private int previousOriginalColumn;
    private int previousName;
    private boolean first = true;

    private void vlq(int delta) {
        long value = (Math.abs((long) delta) << 1) | (delta < 0 ? 1 : 0);
        do {
            int digit = (int) (value & 31);
            value >>>= 5;
            mappings.append(BASE64.charAt(value == 0 ? digit : digit | 32));
        } while (value != 0);
    }

    private void segment(Path file, int column, Location location) throws IOException {
        if (!first) {
            mappings.append(',');
        }
        first = false;
        vlq(column - previousColumn);
        previousColumn = column;
        if (location == null) {
            return;
        }
        String relative = file.getParent().relativize(location.entry.file).toString().replace('\\', '/');
        String url;
        try {
            url = new URI(null, null, relative, null).toASCIIString();
        } catch (URISyntaxException e) {
            throw new IOException("Invalid source path", e);
        }
        int source = sources.computeIfAbsent(url, ignored -> sources.size());
        int line = location.entry.line(location.offset);
        int originalColumn = location.entry.column(location.offset);
        vlq(source - previousSource);
        vlq(line - previousLine);
        vlq(originalColumn - previousOriginalColumn);
        previousSource = source;
        previousLine = line;
        previousOriginalColumn = originalColumn;
        // Avoid embedding reference URLs, credentials, paths or arbitrary document values.
        if (location.name != null && location.name.matches("[\\p{L}\\p{N}_.$-]{1,256}")) {
            int name = names.computeIfAbsent(location.name, ignored -> names.size());
            vlq(name - previousName);
            previousName = name;
        }
    }

    byte[] encode(Path file, String text, List<Span> spans) throws IOException {
        spans.sort(Comparator.comparingInt(span -> span.start));
        int next = 0;
        int lineStart = 0;
        Span active = null;
        for (int i = 0; i < text.length(); i++) {
            boolean ended = active != null && active.end == i;
            if (ended) {
                active = null;
            }
            boolean begins = next < spans.size() && spans.get(next).start == i;
            if (begins) {
                Span span = spans.get(next++);
                if (active != null || span.end <= i || span.end > text.length()) {
                    throw new IOException("Invalid source span");
                }
                active = span;
            }
            char ch = text.charAt(i);
            if (ch == '\r' || ch == '\n' || ch == '\u2028' || ch == '\u2029') {
                if (ch != '\n' || i == 0 || text.charAt(i - 1) != '\r') {
                    mappings.append(';');
                }
                lineStart = i + 1;
                first = true;
                previousColumn = 0;
            } else if (active != null && (begins || i == lineStart)) {
                segment(file, i - lineStart, active.location);
            } else if (ended && !first) {
                segment(file, i - lineStart, null);
            }
        }
        if (next != spans.size() || sources.isEmpty()) {
            throw new IOException("No usable source spans");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("version", 3);
        result.put("file", file.getFileName().toString());
        result.put("sources", sources.keySet());
        result.put("names", names.keySet());
        result.put("mappings", mappings.toString());
        result.put("x_openapi_generator", true);
        return JSON.writeValueAsBytes(result);
    }
}
