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

package org.openapitools.codegen.templating;

import com.samskivert.mustache.Mustache;
import org.openapitools.codegen.CodegenModel;
import org.openapitools.codegen.CodegenProperty;
import org.openapitools.codegen.api.TemplatingEngineAdapter.Trace;

import java.io.StringWriter;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * A resolver lookup can be a section test or a lambda input. Commit a span only
 * when the same formatted object reaches the final writer, after escaping.
 */
final class MustacheTrace extends StringWriter implements Mustache.Collector {
    private final Mustache.Compiler compiler;
    private final Trace trace;
    private Object context;
    private Object fetched;
    private String key;
    // Nested sections can visit other models before returning to an outer property.
    private final Map<CodegenProperty, CodegenModel> owners = new IdentityHashMap<>();
    private CharSequence pending;

    MustacheTrace(Mustache.Compiler compiler, Trace trace) {
        this.compiler = compiler;
        this.trace = trace;
    }

    Mustache.Compiler instrument() {
        return compiler.withCollector(this).withFormatter(value -> {
            CharSequence formatted = compiler.formatter.format(value);
            // A unique identity prevents a buffered fragment from matching a later literal.
            pending = value == fetched && context != null ? new String(formatted.toString()) : null;
            return pending != null ? pending : formatted;
        }).withEscaper(new Mustache.Escaper() {
            @Override
            public String escape(String raw) {
                return escape((CharSequence) raw).toString();
            }

            @Override
            public CharSequence escape(CharSequence raw) {
                CharSequence text = compiler.escaper.escape(raw);
                if (raw == pending) {
                    pending = new String(text.toString());
                    return pending;
                }
                return text;
            }
        });
    }

    @Override
    public StringWriter append(CharSequence text) {
        int start = getBuffer().length();
        super.append(text);
        if (pending != null && pending == text && text.length() > 0) {
            CodegenModel owner = owners.get(context);
            if (owner != null || !owners.containsKey(context)) {
                trace.expression(context, key, owner, start, getBuffer().length());
            }
        }
        pending = null;
        return this;
    }

    @Override
    public Iterator<?> toIterator(Object value) {
        return compiler.collector.toIterator(value);
    }

    @Override
    public <K, V> Map<K, V> createFetcherCache() {
        return compiler.collector.createFetcherCache();
    }

    @Override
    public Mustache.VariableFetcher createFetcher(Object object, String name) {
        Mustache.VariableFetcher delegate = compiler.collector.createFetcher(object, name);
        if (delegate == null) {
            return null;
        }
        return (ctx, field) -> {
            Object result = delegate.get(ctx, field);
            context = ctx;
            key = field;
            fetched = result;
            if (ctx instanceof CodegenModel && result instanceof List<?>) {
                for (Object item : (List<?>) result) {
                    if (item instanceof CodegenProperty) {
                        CodegenProperty property = (CodegenProperty) item;
                        // A property shared by distinct owners cannot be attributed safely.
                        owners.put(property, owners.getOrDefault(property, (CodegenModel) ctx) == ctx
                                ? (CodegenModel) ctx : null);
                    }
                }
            }
            return result;
        };
    }
}
