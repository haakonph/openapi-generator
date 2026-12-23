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

import org.openapitools.codegen.CodegenConfig;
import org.openapitools.codegen.CodegenConfigLoader;
import org.openapitools.codegen.DefaultGenerator;
import org.openapitools.codegen.config.CodegenConfigurator;
import org.openapitools.codegen.config.GlobalSettings;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertTrue;

public class SourceMapCoverageTest {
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

        String samples = System.getProperty("sourceMap.samples");
        if (samples == null) {
            return;
        }
        Path root = Path.of(samples).toAbsolutePath().normalize();
        for (CodegenConfig generator : generators.values()) {
            Set<String> variants = new TreeSet<>(generator.supportedLibraries().keySet());
            variants.add("");
            for (String variant : variants) {
                String name = generator.getName();
                String key = name + "@" + (variant.isEmpty() ? "default" : variant);
                Path output = root.resolve(key).normalize();
                if (!root.equals(output.getParent())) {
                    throw new IllegalArgumentException("Invalid sample directory " + key);
                }
                try {
                    Files.createDirectory(output);
                    DefaultGenerator run = new DefaultGenerator();
                    run.opts(configure(name, variant, output).toClientOptInput());
                    run.setGenerateMetadata(false);
                    assertTrue(run.generate().stream().anyMatch(file -> file != null && file.getName().endsWith(".map")),
                            "No source maps for " + key);
                } finally {
                    GlobalSettings.reset();
                }
            }
        }
    }

    private CodegenConfigurator configure(String name, String variant, Path output) {
        CodegenConfigurator setup = new CodegenConfigurator().setGeneratorName(name)
                .setInputSpec(SPEC).setSourceMap(true).setOutputDir(output.toString());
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
        return setup;
    }
}
