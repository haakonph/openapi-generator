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

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Run-local RFC 6901 index. All offsets refer to the original UTF-16 text. */
public final class SourceIndex {
    public static final class Entry {
        public final Path file;
        public final String pointer;
        public final String name;
        public final String scalar;
        public final int key;
        public final int value;
        public final int end;
        private final int[] lines;

        private Entry(Document doc, String pointer, String name, String scalar, int key, int value, int end) {
            this.file = doc.file;
            this.lines = doc.lines;
            this.pointer = pointer;
            this.name = name;
            this.scalar = scalar;
            this.key = key;
            this.value = value;
            this.end = end;
        }

        public int line(int offset) {
            int i = java.util.Arrays.binarySearch(lines, offset);
            return i < 0 ? -i - 2 : i;
        }

        public int column(int offset) {
            return offset - lines[line(offset)];
        }
    }

    private static final class Document {
        final Path file;
        final Map<String, Entry> entries = new LinkedHashMap<>();
        final int[] lines;
        private int[] points;

        Document(Path file, String text) throws IOException {
            this.file = file;
            java.util.stream.IntStream.Builder starts = java.util.stream.IntStream.builder().add(0);
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (ch == '\n' || (ch == '\r' && !text.startsWith("\r\n", i))) {
                    starts.add(i + 1);
                }
            }
            lines = starts.build().toArray();
            if (text.stripLeading().startsWith("{") || text.stripLeading().startsWith("[")) {
                try (JsonParser parser = new JsonFactory().createParser(text)) {
                    parser.nextToken();
                    json(parser, "", null, -1);
                    points = null;
                    return;
                } catch (com.fasterxml.jackson.core.JsonProcessingException flowYaml) {
                    entries.clear();
                }
            }
            // SnakeYAML marks count Unicode code points, not UTF-16 units.
            points = new int[text.codePointCount(0, text.length()) + 1];
            for (int i = 1; i < points.length; i++) {
                points[i] = points[i - 1] + Character.charCount(text.codePointAt(points[i - 1]));
            }
            Node root = new Yaml().compose(new StringReader(text));
            if (root != null) {
                yaml(root, "", null, -1, Collections.newSetFromMap(new IdentityHashMap<>()));
                points = null;
            }
        }

        void json(JsonParser parser, String pointer, String name, int key) throws IOException {
            int start = (int) parser.currentTokenLocation().getCharOffset();
            String scalar = parser.currentToken().isScalarValue() ? parser.getText() : null;
            if (parser.isExpectedStartObjectToken()) {
                while (parser.nextToken() != JsonToken.END_OBJECT) {
                    String field = parser.currentName();
                    int position = (int) parser.currentTokenLocation().getCharOffset();
                    parser.nextToken();
                    json(parser, child(pointer, field), field, position);
                }
            } else if (parser.isExpectedStartArrayToken()) {
                int i = 0;
                while (parser.nextToken() != JsonToken.END_ARRAY) {
                    json(parser, pointer + "/" + i++, null, -1);
                }
            }
            entries.put(pointer, new Entry(this, pointer, name, scalar, key, start,
                    (int) parser.currentLocation().getCharOffset()));
        }

        void yaml(Node node, String pointer, String name, int key, Set<Node> active) throws IOException {
            if (!active.add(node)) {
                return;
            }
            if (entries.size() > points.length * 2L) {
                throw new IOException("YAML alias expansion exceeds source index limit");
            }
            entries.put(pointer, new Entry(this, pointer, name,
                    node instanceof ScalarNode ? ((ScalarNode) node).getValue() : null, key,
                    points[node.getStartMark().getIndex()], points[node.getEndMark().getIndex()]));
            if (node instanceof MappingNode) {
                for (NodeTuple tuple : ((MappingNode) node).getValue()) {
                    if (tuple.getKeyNode() instanceof ScalarNode) {
                        ScalarNode field = (ScalarNode) tuple.getKeyNode();
                        yaml(tuple.getValueNode(), child(pointer, field.getValue()), field.getValue(),
                                points[field.getStartMark().getIndex()], active);
                    }
                }
            } else if (node instanceof SequenceNode) {
                int i = 0;
                for (Node item : ((SequenceNode) node).getValue()) {
                    yaml(item, pointer + "/" + i++, null, -1, active);
                }
            }
            active.remove(node);
        }
    }

    private final Map<Path, Document> documents = new HashMap<>();
    public final Path root;

    public SourceIndex(Path file, String text) throws IOException {
        root = file.toAbsolutePath().normalize();
        add(root, text);
    }

    public void add(Path file, String text) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        documents.put(path, new Document(path, text));
    }

    public static String child(String parent, String name) {
        return parent + "/" + name.replace("~", "~0").replace("/", "~1");
    }

    public Map<String, Entry> entries() {
        return Collections.unmodifiableMap(documents.get(root).entries);
    }

    public Entry get(String pointer) {
        return entries().get(pointer);
    }

    public Entry get(Entry parent, String field) {
        return parent == null ? null : documents.get(parent.file).entries.get(child(parent.pointer, field));
    }

    /** Resolve only requested local references. Never pass remote input to a second downloader. */
    public Entry definition(Entry entry) {
        Set<Entry> seen = new HashSet<>();
        while (entry != null && seen.add(entry)) {
            Entry ref = get(entry, "$ref");
            if (ref == null || ref.scalar == null) {
                return entry;
            }
            try {
                URI uri = entry.file.toUri().resolve(ref.scalar);
                if (!"file".equals(uri.getScheme()) || uri.getAuthority() != null || uri.getQuery() != null) {
                    return null;
                }
                Path file = Path.of(new URI("file", null, uri.getPath(), null)).normalize();
                if (!documents.containsKey(file)) {
                    if (!Files.isRegularFile(file) || !file.toRealPath().startsWith(root.getParent().toRealPath())) {
                        return null;
                    }
                    add(file, Files.readString(file));
                }
                entry = documents.get(file).entries.get(uri.getFragment() == null ? "" : uri.getFragment());
            } catch (IOException | IllegalArgumentException | java.net.URISyntaxException e) {
                return null;
            }
        }
        return null;
    }
}
