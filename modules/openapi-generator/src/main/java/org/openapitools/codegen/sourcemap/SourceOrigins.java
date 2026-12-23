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

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.openapitools.codegen.CodegenModel;
import org.openapitools.codegen.CodegenOperation;
import org.openapitools.codegen.CodegenParameter;
import org.openapitools.codegen.CodegenProperty;
import org.openapitools.codegen.CodegenResponse;
import org.openapitools.codegen.sourcemap.SourceIndex.Entry;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Associations belong to a single generator invocation, never to serialized model data. */
public final class SourceOrigins {
    private final Map<Object, Location> customNames = new IdentityHashMap<>();
    private final Map<Object, Entry> origins = new IdentityHashMap<>();
    public final SourceIndex index;

    public SourceOrigins(SourceIndex index, OpenAPI api) {
        this.index = index;
        if (api.getComponents() != null && api.getComponents().getSchemas() != null) {
            api.getComponents().getSchemas().forEach((name, schema) ->
                    schema(schema, modelEntry(name)));
        }
        paths(api.getPaths(), "/paths");
        paths(api.getWebhooks(), "/webhooks");
    }

    private Entry modelEntry(String name) {
        Entry entry = index.get(SourceIndex.child("/components/schemas", name));
        return entry != null ? entry : index.get(SourceIndex.child("/definitions", name));
    }

    private void paths(Map<String, PathItem> paths, String prefix) {
        if (paths == null) {
            return;
        }
        paths.forEach((path, item) -> {
            Entry location = index.definition(index.get(SourceIndex.child(prefix, path)));
            parameters(item.getParameters(), location);
            item.readOperationsMap().forEach((method, operation) -> {
                Entry op = index.get(location, method.name().toLowerCase(Locale.ROOT));
                remember(operation, op);
                parameters(operation.getParameters(), op);
                if (operation.getRequestBody() != null) {
                    Entry body = index.get(op, "requestBody");
                    remember(operation.getRequestBody(), body);
                    content(operation.getRequestBody().getContent(), index.definition(body));
                }
                if (operation.getResponses() != null) {
                    operation.getResponses().forEach((code, response) -> {
                        Entry entry = index.get(index.get(op, "responses"), code);
                        remember(response, entry);
                        content(response.getContent(), index.definition(entry));
                    });
                }
            });
        });
    }

    private void content(Content content, Entry owner) {
        if (content != null) {
            content.forEach((type, media) -> schema(media.getSchema(),
                    index.get(index.get(index.get(owner, "content"), type), "schema")));
        }
    }

    private void parameters(List<Parameter> params, Entry parent) {
        if (params == null) {
            return;
        }
        for (int i = 0; i < params.size(); i++) {
            Entry parameter = index.definition(index.get(index.get(parent, "parameters"), String.valueOf(i)));
            remember(params.get(i), parameter);
            schema(params.get(i).getSchema(), index.get(parameter, "schema"));
        }
    }

    private void schema(Schema<?> schema, Entry entry) {
        if (schema == null || entry == null || origins.containsKey(schema)) {
            return;
        }
        remember(schema, entry);
        Entry definition = index.definition(entry);
        if (schema.getProperties() != null) {
            schema.getProperties().forEach((name, property) ->
                    schema(property, index.get(index.get(definition, "properties"), name)));
        }
        schema(schema.getItems(), index.get(definition, "items"));
        if (schema.getAdditionalProperties() instanceof Schema) {
            schema((Schema<?>) schema.getAdditionalProperties(), index.get(definition, "additionalProperties"));
        }
        children(schema.getAllOf(), index.get(definition, "allOf"));
        children(schema.getOneOf(), index.get(definition, "oneOf"));
        children(schema.getAnyOf(), index.get(definition, "anyOf"));
    }

    private void children(List<Schema> schemas, Entry parent) {
        if (schemas != null) {
            for (int i = 0; i < schemas.size(); i++) {
                schema(schemas.get(i), index.get(parent, String.valueOf(i)));
            }
        }
    }

    private void remember(Object object, Entry entry) {
        if (object != null && entry != null) {
            if (origins.containsKey(object) && origins.get(object) != entry) {
                origins.put(object, null);
            } else {
                origins.put(object, entry);
            }
        }
    }

    public void copy(Object source, Object target) {
        remember(target, origins.get(source));
    }

    public void model(String name, Schema<?> schema, CodegenModel model) {
        Entry entry = modelEntry(name);
        if (entry == null) {
            entry = origins.get(schema);
        }
        remember(model, entry);
        // Deduplication clones each property list independently. Bind the final copies by
        // declaration before enum processing, even when fromProperty reused a cached object.
        Entry properties = index.get(index.definition(entry), "properties");
        if (properties != null) {
            for (List<CodegenProperty> fields : List.of(model.vars, model.allVars, model.optionalVars,
                    model.requiredVars, model.nonNullableVars, model.parentVars, model.readOnlyVars, model.readWriteVars)) {
                for (CodegenProperty property : fields) {
                    if (property.baseName != null) {
                        remember(property, index.get(properties, property.baseName));
                    }
                }
            }
        }
    }

    public void operation(String path, String method, Object operation, CodegenOperation generated) {
        Entry entry = origins.get(operation);
        if (entry == null && path != null && method != null) {
            entry = index.get(index.get(SourceIndex.child("/paths", path)), method.toLowerCase(Locale.ROOT));
        }
        remember(generated, entry);
    }

    public void enumValues(Object owner, List<?> values, List<?> variables) {
        Entry enumeration = index.get(index.definition(origins.get(owner)), "enum");
        for (int i = 0; i < Math.min(values.size(), variables.size()); i++) {
            Entry value = index.get(enumeration, String.valueOf(i));
            if (value != null && String.valueOf(values.get(i)).equals(value.scalar)) {
                remember(variables.get(i), value);
            }
        }
    }

    public static final class Location {
        public final Entry entry;
        public final int offset;
        public final String name;

        public Location(Entry entry, boolean key) {
            this.entry = entry;
            this.offset = key && entry.key >= 0 ? entry.key : entry.value;
            this.name = key ? entry.name : ("operationId".equals(entry.name) || "name".equals(entry.name)
                    || entry.pointer.contains("/enum/") ? entry.scalar : null);
        }
    }

    private static Location location(Entry entry, boolean key) {
        return entry == null ? null : new Location(entry, key);
    }

    private static final Set<String> NAMES = Set.of("name", "baseName", "paramName", "classname",
            "className", "nameInCamelCase", "nameInPascalCase", "nameInSnakeCase", "getter", "setter",
            "nameInLowerCase", "nameInUpperCase", "classFilename");

    public void bindName(Object target, Object context, CodegenModel owner) {
        customNames.put(target, resolve(context, "name", owner));
    }

    public Location resolve(Object context, String field, CodegenModel owner) {
        if ("name".equals(field) && customNames.containsKey(context)) {
            return customNames.get(context);
        }
        Entry entry = origins.get(context);
        if (context instanceof CodegenModel) {
            CodegenModel model = (CodegenModel) context;
            if (entry == null && model.name != null) {
                entry = modelEntry(model.name);
            }
            if (NAMES.contains(field)) {
                Entry target = index.definition(entry);
                return location(target != null && target.key >= 0 ? target : entry, true);
            }
        } else if (context instanceof CodegenProperty && owner != null) {
            CodegenProperty property = (CodegenProperty) context;
            Entry parent = origins.get(owner);
            if (parent == null && owner.name != null) {
                parent = modelEntry(owner.name);
            }
            if (property.baseName != null) {
                Entry local = index.get(index.get(index.definition(parent), "properties"), property.baseName);
                if (local != null) {
                    entry = local;
                }
            }
        }
        if (entry != null && "operationId".equals(field) && !(context instanceof CodegenOperation)) {
            return location(index.get(entry, "operationId"), false);
        }
        if (context instanceof CodegenOperation) {
            CodegenOperation operation = (CodegenOperation) context;
            if (entry == null && operation.path != null && operation.httpMethod != null) {
                entry = index.get(index.get(SourceIndex.child("/paths", operation.path)),
                        operation.httpMethod.toLowerCase(Locale.ROOT));
            }
            if (field.startsWith("operationId") || "nickname".equals(field)) {
                Entry id = index.get(entry, "operationId");
                return id == null ? location(entry, true) : location(id, false);
            }
            if ("httpMethod".equals(field)) {
                return location(entry, true);
            }
            if ("path".equals(field) && operation.path != null) {
                return location(index.get(SourceIndex.child("/paths", operation.path)), true);
            }
        }
        if (entry == null) {
            return null;
        }
        if (context instanceof CodegenParameter && NAMES.contains(field)) {
            Entry name = index.get(entry, "name");
            return name == null ? location(entry, true) : location(name, false);
        }
        if (context instanceof CodegenProperty && NAMES.contains(field)
                || context instanceof CodegenResponse && "code".equals(field)) {
            return location(entry, true);
        }
        if (context instanceof Map && ("name".equals(field) || "value".equals(field))) {
            return location(entry, false);
        }
        if ("dataType".equals(field) || "datatype".equals(field) || "baseType".equals(field)) {
            return location(index.get(entry, "$ref"), false);
        }
        if ("description".equals(field) || "summary".equals(field)) {
            return location(index.get(entry, field), false);
        }
        return null;
    }
}
