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
import org.openapitools.codegen.sourcemap.SourceSpans.Span;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Finalize maps only after all generator-specific file transformations. */
public final class SourceMaps {
    private static final Logger LOG = LoggerFactory.getLogger(SourceMaps.class);
    private final SourceOrigins origins;
    private final Predicate<File> allowed;
    private final Map<Path, Candidate> pending = new LinkedHashMap<>();

    private static final class Candidate {
        final String text;
        final SourceSpans trace;

        Candidate(String text, SourceSpans trace) {
            this.text = text;
            this.trace = trace;
        }
    }

    public SourceMaps(SourceOrigins origins, Predicate<File> allowed) {
        this.origins = origins;
        this.allowed = allowed;
    }

    public SourceSpans trace() {
        return new SourceSpans(origins);
    }

    public void register(File target, String text, SourceSpans trace) {
        Path path = target.toPath().toAbsolutePath().normalize();
        try {
            trace.finish(text);
            pending.put(path, new Candidate(text, trace));
        } catch (IOException | RuntimeException error) {
            LOG.warn("Cannot index serialized output in {}", path);
            pending.put(path, new Candidate(text, trace()));
        }
    }

    public void serialized(File target, String text) {
        SourceSpans trace = trace();
        trace.expression(null, "openapi-json", null, 0, text.length());
        register(target, text, trace);
    }

    private final List<File> directFiles = new ArrayList<>();

    public void directFile(File file) {
        directFiles.add(file);
    }

    public List<File> finish() {
        List<File> result = new ArrayList<>(directFiles);
        directFiles.clear();
        pending.forEach((file, candidate) -> {
            Path map = file.resolveSibling(file.getFileName() + ".map");
            if (!allowed.test(map.toFile()) || Files.isSymbolicLink(map) || pending.containsKey(map)) {
                return;
            }
            boolean owned = false;
            try {
                if (Files.exists(map, LinkOption.NOFOLLOW_LINKS)) {
                    if (!Files.isRegularFile(map, LinkOption.NOFOLLOW_LINKS)) {
                        return;
                    }
                    JsonNode existing = MapEncoder.JSON.readTree(map.toFile());
                    owned = existing != null && existing.path("x_openapi_generator").asBoolean()
                            && file.getFileName().toString().equals(existing.path("file").asText());
                    if (!owned) {
                        LOG.warn("Preserving unrelated source map {}", map);
                        return;
                    }
                }
                List<Span> spans = candidate.trace.spans;
                if (spans.isEmpty() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    if (owned) {
                        Files.deleteIfExists(map);
                    }
                    return;
                }
                String actual = Files.readString(file);
                if (!candidate.text.equals(actual)) {
                    // gofmt inserts blank comment separators between paragraphs in Go doc comments.
                    String comparable = file.toString().endsWith(".go")
                            ? actual.replaceAll("(?m)^//(?=\\r?$)", "  ") : actual;
                    String original = file.toString().endsWith(".go")
                            ? candidate.text.replaceAll("(?m)^//(?=\\r?$)", "  ") : candidate.text;
                    spans = alignWhitespace(original, comparable, spans);
                }
                byte[] bytes = new MapEncoder().encode(file, actual, spans);
                if (!owned || !Arrays.equals(bytes, Files.readAllBytes(map))) {
                    Path temporary = Files.createTempFile(map.getParent(), ".oas-map-", ".tmp");
                    try {
                        Files.write(temporary, bytes);
                        if (owned) {
                            Files.move(temporary, map, StandardCopyOption.REPLACE_EXISTING);
                        } else {
                            Files.move(temporary, map);
                        }
                    } finally {
                        Files.deleteIfExists(temporary);
                    }
                }
                result.add(map.toFile());
            } catch (IOException | RuntimeException failure) {
                LOG.warn("Cannot safely map {} ({})", file, failure.getMessage());
                if (owned) {
                    try {
                        Files.deleteIfExists(map);
                    } catch (IOException error) {
                        LOG.warn("Could not remove stale map {}", map, error);
                    }
                }
            }
        });
        pending.clear();
        return result;
    }

    // Only rebase intact expressions if every non-whitespace code unit is preserved in order.
    static List<Span> alignWhitespace(String original, String actual, List<Span> spans) throws IOException {
        int[] positions = whitespaceOffsets(original, actual);
        List<Span> result = new ArrayList<>();
        for (Span span : spans) {
            int start = positions[span.start];
            int length = span.end - span.start;
            if (start >= 0 && actual.regionMatches(start, original, span.start, length)) {
                result.add(new Span(start, start + length, span.location));
            }
        }
        return result;
    }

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
