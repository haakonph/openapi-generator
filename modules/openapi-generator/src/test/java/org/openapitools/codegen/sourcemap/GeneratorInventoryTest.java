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

import org.apache.commons.io.FileUtils;
import org.openapitools.codegen.ClientOptInput;
import org.openapitools.codegen.CodegenConfig;
import org.openapitools.codegen.CodegenConfigLoader;
import org.openapitools.codegen.DefaultCodegen;
import org.openapitools.codegen.DefaultGenerator;
import org.openapitools.codegen.api.TemplateProcessor;
import org.openapitools.codegen.config.CodegenConfigurator;
import org.openapitools.codegen.config.GlobalSettings;
import org.testng.annotations.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNull;

public class GeneratorInventoryTest {
    static final String SPEC = "src/test/resources/sourcemap/pets.yaml";
    private static final Path REGISTRY = Path.of("src/main/resources/META-INF/services", CodegenConfig.class.getName());

    @Test
    public void discoverGenerators() throws Exception {
        Set<String> registered = new TreeSet<>();
        for (String line : Files.readAllLines(REGISTRY)) {
            String provider = line.split("#", 2)[0].trim();
            if (!provider.isEmpty()) {
                registered.add(provider);
            }
        }
        Map<String, CodegenConfig> generators = new TreeMap<>();
        Set<String> loaded = new TreeSet<>();
        for (CodegenConfig config : CodegenConfigLoader.getAll()) {
            String provider = config.getClass().getName();
            if (registered.contains(provider)) {
                assertNull(generators.put(config.getName(), config), "Duplicate name " + config.getName());
                loaded.add(provider);
            }
        }
        assertEquals(loaded, registered);
        assertFalse(loaded.isEmpty());

        // Keep hundreds of full generation runs out of the normal unit test suite.
        if (Boolean.getBoolean("sourceMap.inventory") || System.getProperty("sourceMap.samples") != null) {
            List<String> rows = new ArrayList<>();
            rows.add("generator\tlibrary\tengine\tfile types\toutside processor\tserialized spec in bundle\tfile hook\tfinal hook\tfixture");
            AssertionError failures = new AssertionError("Generator inventory failed");
            for (CodegenConfig generator : generators.values()) {
                Set<String> variants = new TreeSet<>(generator.supportedLibraries().keySet());
                variants.add("");
                for (String variant : variants) {
                    try {
                        rows.add(probe(generator.getName(), variant));
                    } catch (Exception e) {
                        failures.addSuppressed(new IllegalStateException(generator.getName() + "/" + variant, e));
                    } finally {
                        GlobalSettings.reset();
                    }
                }
            }
            Files.createDirectories(Path.of("target"));
            Files.write(Path.of("target/source-map-inventory.tsv"), rows);
            if (failures.getSuppressed().length > 0) {
                throw failures;
            }
        }
    }

    private String probe(String name, String variant) throws Exception {
        String samples = System.getProperty("sourceMap.samples");
        Path output;
        if (samples == null) {
            output = Files.createTempDirectory("generator-inventory").toAbsolutePath().normalize();
        } else {
            Path root = Path.of(samples).toAbsolutePath().normalize();
            String key = name + "@" + (variant.isEmpty() ? "default" : variant);
            output = root.resolve(key).normalize();
            if (!root.equals(output.getParent())) {
                throw new IllegalArgumentException("Invalid inventory directory " + key);
            }
            Files.createDirectory(output);
        }
        try {
            CodegenConfigurator setup = new CodegenConfigurator().setGeneratorName(name)
                    .setInputSpec(SPEC).setSourceMap(samples != null).setOutputDir(output.toString());
            if (!variant.isEmpty()) {
                setup.setLibrary(variant);
                if ("kotlin".equals(name)) {
                    if (variant.startsWith("jvm-spring-")) {
                        setup.addAdditionalProperty("serializationLibrary", "jackson");
                        setup.addAdditionalProperty("useSpringBoot3", true);
                    } else if ("jvm-volley".equals(variant)) {
                        setup.addAdditionalProperty("serializationLibrary", "gson");
                    } else if ("multiplatform".equals(variant)) {
                        setup.addAdditionalProperty("dateLibrary", "kotlinx-datetime");
                    }
                }
            }
            ClientOptInput input = setup.toClientOptInput();
            CodegenConfig config = input.getConfig();
            ObservedGenerator generator = new ObservedGenerator();
            generator.opts(input);
            generator.setGenerateMetadata(false);
            generator.generate();

            Set<String> types = new TreeSet<>();
            Set<String> outside = new TreeSet<>();
            try (Stream<Path> files = Files.walk(output)) {
                files.filter(Files::isRegularFile).forEach(file -> {
                    String filename = file.getFileName().toString();
                    int dot = filename.lastIndexOf('.');
                    types.add(dot <= 0 ? filename : filename.substring(dot));
                    if (!generator.written.contains(file.normalize())) {
                        outside.add(output.relativize(file).toString().replace(File.separatorChar, '/'));
                    }
                });
            }
            if (types.isEmpty()) {
                throw new IllegalStateException("No output");
            }
            return String.join("\t", name, variant.isEmpty() ? "default" : variant,
                    config.getTemplatingEngine().getIdentifier(), String.join(",", types),
                    String.join(",", outside), String.join(",", generator.serialized),
                    hook(config, "postProcessFile", File.class, String.class), hook(config, "postProcess"), SPEC);
        } finally {
            if (samples == null) {
                FileUtils.deleteDirectory(output.toFile());
            }
        }
    }

    private static String hook(CodegenConfig config, String method, Class<?>... parameters) throws Exception {
        Class<?> owner = config.getClass().getMethod(method, parameters).getDeclaringClass();
        return owner == DefaultCodegen.class ? "-" : owner.getSimpleName();
    }

    private static class ObservedGenerator extends DefaultGenerator {
        final Set<Path> written = new HashSet<>();
        final Set<String> serialized = new TreeSet<>();

        @Override
        public DefaultGenerator opts(ClientOptInput input) {
            super.opts(input);
            TemplateProcessor delegate = templateProcessor;
            templateProcessor = new TemplateProcessor() {
                @Override
                public File write(Map<String, Object> data, String template, File target) throws IOException {
                    for (String key : List.of("openapi-yaml", "openapi-json")) {
                        if (data.get(key) instanceof String) {
                            serialized.add(key);
                        }
                    }
                    return record(delegate.write(data, template, target));
                }

                @Override
                public File writeToFile(String path, byte[] bytes) throws IOException {
                    return record(delegate.writeToFile(path, bytes));
                }

                @Override
                public void ignore(Path path, String context) {
                    delegate.ignore(path, context);
                }

                @Override
                public void skip(Path path, String context) {
                    delegate.skip(path, context);
                }
            };
            return this;
        }

        private File record(File file) {
            if (file != null) {
                written.add(file.toPath().toAbsolutePath().normalize());
            }
            return file;
        }
    }
}
