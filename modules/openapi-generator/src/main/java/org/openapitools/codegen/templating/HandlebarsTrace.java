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

import com.github.jknack.handlebars.Context;
import com.github.jknack.handlebars.Handlebars;
import org.openapitools.codegen.CodegenModel;
import org.openapitools.codegen.api.TemplatingEngineAdapter.Trace;
import org.openapitools.codegen.api.TemplatingExecutor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Observe emitted fragments before Handlebars joins its nested buffers. */
final class HandlebarsTrace implements TemplatingExecutor {
    private static final Pattern TAG = Pattern.compile("\\{\\{!--.*?--}}|\\{\\{\\{.*?}}}|\\{\\{.*?}}", Pattern.DOTALL);
    private static final Pattern FIELD = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_-]*");
    private final TemplatingExecutor delegate;
    private final StringBuilder fragments = new StringBuilder();
    private final List<java.util.function.BiConsumer<int[], String>> events = new ArrayList<>();

    HandlebarsTrace(TemplatingExecutor delegate) {
        this.delegate = delegate;
    }

    void install(Handlebars engine, Trace trace) {
        engine.registerHelper("__oasSpan", (field, options) -> {
            String text = options.fn().toString();
            int start = fragments.length();
            fragments.append(text);
            if (!text.isEmpty() && !"".equals(field)) {
                Context parent = options.context;
                while (parent != null && !(parent.model() instanceof CodegenModel)) {
                    parent = parent.parent();
                }
                Object model = parent == null ? null : parent.model();
                Object context = options.context.model();
                events.add((offsets, output) -> {
                    int position = offsets[start];
                    if (position >= 0 && output.startsWith(text, position)) {
                        trace.expression(context, field.toString(), model, position, position + text.length());
                    }
                });
            }
            return new Handlebars.SafeString(text);
        });
    }

    boolean publish(String original, String instrumented) throws java.io.IOException {
        if (!instrumented.contentEquals(fragments)) {
            return false;
        }
        int[] offsets = org.openapitools.codegen.sourcemap.SourceSpans.whitespaceOffsets(instrumented, original);
        events.forEach(event -> event.accept(offsets, original));
        return true;
    }

    @Override
    public Path getFullTemplatePath(String name) {
        return delegate.getFullTemplatePath(name);
    }

    @Override
    public String getFullTemplateContents(String name) {
        String text = delegate.getFullTemplateContents(name);
        StringBuilder result = new StringBuilder();
        Matcher matcher = TAG.matcher(text);
        int cursor = 0;
        while (matcher.find()) {
            wrap(result, "", text.substring(cursor, matcher.start()));
            String tag = matcher.group();
            int width = tag.startsWith("{{{") ? 3 : 2;
            String expression = tag.substring(width, tag.length() - width).trim();
            if (expression.isEmpty() || "#/>!^~".indexOf(expression.charAt(0)) >= 0
                    || expression.startsWith("else")) {
                result.append(tag);
            } else {
                wrap(result, FIELD.matcher(expression).matches() ? expression : "", tag);
            }
            cursor = matcher.end();
        }
        wrap(result, "", text.substring(cursor));
        return result.toString();
    }

    private static void wrap(StringBuilder result, String field, String body) {
        if (!body.isEmpty()) {
            result.append("{{#__oasSpan \"").append(field).append("\"}}").append(body).append("{{/__oasSpan}}");
        }
    }
}
