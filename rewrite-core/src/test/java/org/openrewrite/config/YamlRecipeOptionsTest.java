/*
 * Copyright 2026 the original author or authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.config;

import org.junit.jupiter.api.Test;
import org.openrewrite.Recipe;
import org.openrewrite.config.RecipeDescriptor;
import org.openrewrite.rpc.RpcRecipe;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Collectors;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptySet;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Declarative recipe list entries that name a recipe with options, where the recipe is provided
 * by the host (not loadable as a class by the YAML loader) and is supplied later via initialize().
 */
class YamlRecipeOptionsTest {

    /** Stands in for a host-provided recipe: its name is the host recipe name, its class is local. */
    public static class HostProvidedStandIn extends Recipe {
        public String oldModule;
        public String oldMember;
        public String newModule;
        public boolean enabled;

        @Override
        public String getName() {
            return "org.openrewrite.javascript.change-import";
        }

        @Override
        public String getDisplayName() {
            return "Host stand-in";
        }

        @Override
        public String getDescription() {
            return "Stand-in for a host-provided recipe.";
        }
    }

    @Test
    void loadDoesNotRecordCannotBeFoundForDeferredName() {
        DeclarativeRecipe recipe = load();
        assertThat(recipe.validate().failures())
                .noneMatch(v -> v.getMessage().contains("cannot be found"));
    }

    @Test
    void nullMappingValueStaysAnError() {
        DeclarativeRecipe recipe = loadYaml("  - org.openrewrite.javascript.change-import:\n");
        assertThat(recipe.validate().isValid()).isFalse();
        assertThat(recipe.validate().failures().get(0).getMessage())
                .contains("Declarative recipeList entries are expected to be strings or mappings");
    }

    @Test
    void deferredEntryIsPendingBeforeInitialize() {
        DeclarativeRecipe recipe = load();
        assertThat(recipe.validate().failures())
                .anyMatch(v -> v.getMessage().contains("has not been initialized"));
    }

    @Test
    void initializeConfiguresDeferredRecipeWithOptions() {
        DeclarativeRecipe recipe = load();
        recipe.initialize(List.of(new HostProvidedStandIn()));
        Recipe configured = recipe.getRecipeList().get(0);
        assertThat(((HostProvidedStandIn) configured).oldModule).isEqualTo("react-dom/test-utils");
        assertThat(recipe.validate().isValid()).isTrue();
    }

    @Test
    void descriptorIncludesConfiguredChild() {
        String yaml = "type: specs.openrewrite.org/v1beta/recipe\n" +
                      "name: test.WithHostOptions\n" +
                      "displayName: With host options\n" +
                      "description: Declarative recipe whose list entry carries options.\n" +
                      "recipeList:\n" +
                      "  - org.openrewrite.javascript.change-import:\n" +
                      "      oldModule: react-dom/test-utils\n" +
                      "      oldMember: act\n" +
                      "      newModule: react\n";
        YamlResourceLoader loader = new YamlResourceLoader(
                new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)),
                URI.create("rewrite.yml"),
                new Properties(),
                YamlRecipeOptionsTest.class.getClassLoader());
        RecipeDescriptor descriptor = loader.listRecipeDescriptors(List.of(new HostProvidedStandIn())).stream()
                .filter(d -> d.getName().equals("test.WithHostOptions"))
                .findFirst()
                .orElseThrow();
        assertThat(descriptor.getRecipeList())
                .anyMatch(child -> child.getName().equals("org.openrewrite.javascript.change-import"));
    }

    @Test
    void deferredEntryKeepsOptionsUntilInitialize() {
        DeclarativeRecipe recipe = new DeclarativeRecipe("test.Keep", "Keep", "d", emptySet(), null,
                URI.create("rewrite.yml"), false, emptyList());
        recipe.addUninitialized("org.openrewrite.javascript.change-import", Map.of("oldModule", "a"));
        recipe.initialize(List.of(new HostProvidedStandIn()));
        assertThat(((HostProvidedStandIn) recipe.getRecipeList().get(0)).oldModule).isEqualTo("a");
    }

    @Test
    void declarativeHostRecipeWithOptionsIsRejected() {
        // Host supplies a DeclarativeRecipe whose name is the YAML key. Options name oldModule,
        // which matches no constructor parameter.
        DeclarativeRecipe declared = new DeclarativeRecipe("org.host.Declared", "D", "d", emptySet(), null,
                URI.create("host.yml"), false, emptyList());
        DeclarativeRecipe recipe = loadYaml("  - org.host.Declared:\n      oldModule: a");
        recipe.initialize(List.of(declared));
        assertThat(recipe.validate().failures().get(0).getMessage())
                .contains("is a declarative recipe and takes no options");
        assertThat(recipe.getRecipeList()).isEmpty();
    }

    @Test
    void declarativeHostRecipeWithOptionsNamedLikeConstructorParametersIsRejected() {
        // Same as above, with options named name, displayName, description (matching constructor parameters).
        DeclarativeRecipe declared = new DeclarativeRecipe("org.host.Declared", "D", "d", emptySet(), null,
                URI.create("host.yml"), false, emptyList());
        DeclarativeRecipe recipe = loadYaml("  - org.host.Declared:\n      name: a\n      displayName: b\n      description: c");
        recipe.initialize(List.of(declared));
        assertThat(recipe.validate().failures().get(0).getMessage())
                .contains("is a declarative recipe and takes no options");
        assertThat(recipe.getRecipeList()).isEmpty();
    }

    @Test
    void rpcHostRecipeWithOptionsIsRejected() {
        // Same direct RpcRecipe construction as RecipesThatMadeChangesTest; the guard runs before any RPC call,
        // so the remote is not needed and rpc is null.
        RecipeDescriptor descriptor = new RecipeDescriptor("org.openrewrite.javascript.change-import", "Remote", "Remote", "",
                emptySet(), null, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
                emptyList(), URI.create("test:rpc"));
        RpcRecipe rpc = new RpcRecipe(null, "remote-id", descriptor, "EditVisitor", null, null, null, emptyList(), false);
        DeclarativeRecipe recipe = load();
        recipe.initialize(List.of(rpc));
        assertThat(recipe.validate().failures().get(0).getMessage())
                .contains("is provided by a host and cannot be configured with the options given");
        assertThat(recipe.getRecipeList()).isEmpty();
    }

    @Test
    void wrongTypedOptionValueIsAnError() {
        DeclarativeRecipe recipe = loadYaml("  - org.openrewrite.javascript.change-import:\n      enabled: not-a-boolean");
        recipe.initialize(List.of(new HostProvidedStandIn()));
        assertThat(recipe.validate().isValid()).isFalse();
        assertThat(recipe.validate().failures().get(0).getMessage())
                .contains("cannot be configured with the options given");
        assertThat(recipe.getRecipeList()).isEmpty();
    }

    @Test
    void emptyOptionsMapConfiguresWithDefaults() {
        DeclarativeRecipe recipe = loadYaml("  - org.openrewrite.javascript.change-import: {}");
        recipe.initialize(List.of(new HostProvidedStandIn()));
        assertThat(recipe.validate().isValid()).isTrue();
        assertThat(((HostProvidedStandIn) recipe.getRecipeList().get(0)).oldModule).isNull();
    }

    @Test
    void hostInstanceIsNotMutated() {
        HostProvidedStandIn host = new HostProvidedStandIn();
        DeclarativeRecipe recipe = load();
        recipe.initialize(List.of(host));
        assertThat(host.oldModule).isNull();
        assertThat(((HostProvidedStandIn) recipe.getRecipeList().get(0)).oldModule).isEqualTo("react-dom/test-utils");
    }

    @Test
    void initializeTwiceDoesNotReconfigure() {
        DeclarativeRecipe recipe = load();
        recipe.initialize(List.of(new HostProvidedStandIn()));
        Recipe first = recipe.getRecipeList().get(0);
        recipe.initialize(List.of(new HostProvidedStandIn()));
        assertThat(recipe.getRecipeList()).hasSize(1);
        assertThat(recipe.getRecipeList().get(0)).isSameAs(first);
    }

    @Test
    void jacksonOnlyHostRecipeConfiguresThroughItsOwnLoader() throws Exception {
        // The host class exists only in HostClassLoader, so rewrite-core's loader (used by ObjectMappers when
        // RecipeLoader gets null) resolves the same name to a different Class. Configuration passes only when
        // the resolved recipe's own loader builds the instance.
        String hostName = JacksonOnlyHostRecipe.class.getName();
        HostClassLoader child = new HostClassLoader(hostName, bytesOf(JacksonOnlyHostRecipe.class));
        Class<?> hostClass = child.loadClass(hostName);
        assertThat(hostClass.getClassLoader()).isSameAs(child);
        Constructor<?> hostConstructor = hostClass.getDeclaredConstructor();
        hostConstructor.setAccessible(true);
        Recipe host = (Recipe) hostConstructor.newInstance();

        DeclarativeRecipe recipe = loadYaml("  - org.openrewrite.javascript.change-import:\n      oldModule: react-dom/test-utils");
        recipe.initialize(List.of(host));
        Recipe configured = recipe.getRecipeList().get(0);
        assertThat(configured.getClass()).isSameAs(hostClass);
        Field oldModule = hostClass.getField("oldModule");
        oldModule.setAccessible(true);
        assertThat(oldModule.get(configured)).isEqualTo("react-dom/test-utils");
        assertThat(recipe.validate().isValid()).isTrue();
    }

    private static byte[] bytesOf(Class<?> c) throws IOException {
        try (InputStream in = c.getResourceAsStream("/" + c.getName().replace('.', '/') + ".class")) {
            assertThat(in).isNotNull();
            return in.readAllBytes();
        }
    }

    /**
     * Defines {@code hostName} from the given bytes, child-first, so the class is visible only through this
     * loader. Every other name is delegated to the test's own loader (the platform loader cannot see rewrite-core).
     */
    private static final class HostClassLoader extends ClassLoader {
        private final String hostName;
        private final byte[] hostBytes;

        HostClassLoader(String hostName, byte[] hostBytes) {
            super(ClassLoader.getPlatformClassLoader());
            this.hostName = hostName;
            this.hostBytes = hostBytes;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (!name.equals(hostName)) {
                    return YamlRecipeOptionsTest.class.getClassLoader().loadClass(name);
                }
                Class<?> defined = findLoadedClass(name);
                return defined != null ? defined : defineClass(name, hostBytes, 0, hostBytes.length);
            }
        }
    }

    @Test
    void unknownOptionNameOnDeferredEntryIsAnError() {
        DeclarativeRecipe recipe = loadYaml("  - org.openrewrite.javascript.change-import:\n      oldModulee: react-dom/test-utils");
        recipe.initialize(List.of(new HostProvidedStandIn()));
        assertThat(recipe.validate().isValid()).isFalse();
        assertThat(recipe.validate().failures())
                .anyMatch(v -> v.getMessage().contains("is not an option of this recipe; valid options are: "));
    }

    @Test
    void deferredEntryInPreconditionsIsConfigured() {
        DeclarativeRecipe recipe = loadYaml("  - org.openrewrite.javascript.change-import:\n      oldModule: react-dom/test-utils",
                "preconditions", YamlRecipeOptionsTest.class.getClassLoader());
        recipe.initialize(List.of(new HostProvidedStandIn()));
        assertThat(recipe.getPreconditions().get(0)).isInstanceOf(HostProvidedStandIn.class);
        assertThat(((HostProvidedStandIn) recipe.getPreconditions().get(0)).oldModule).isEqualTo("react-dom/test-utils");
    }

    @Test
    void unresolvedDeferredNameIsAnErrorAtInitialize() {
        DeclarativeRecipe recipe = load();
        assertThat(recipe.validate().failures())
                .noneMatch(v -> v.getMessage().contains("cannot be found"));
        recipe.initialize(List.of());
        assertThat(recipe.validate().failures())
                .anyMatch(v -> v.getMessage().contains("refers to a recipe that doesn't exist."));
    }

    private static DeclarativeRecipe load() {
        return loadYaml("""
                  - org.openrewrite.javascript.change-import:
                      oldModule: react-dom/test-utils
                      oldMember: act
                      newModule: react
                """);
    }

    private static DeclarativeRecipe loadYaml(String recipeListEntry) {
        return loadYaml(recipeListEntry, "recipeList", YamlRecipeOptionsTest.class.getClassLoader());
    }

    private static DeclarativeRecipe loadYaml(String recipeListEntry, ClassLoader classLoader) {
        return loadYaml(recipeListEntry, "recipeList", classLoader);
    }

    private static DeclarativeRecipe loadYaml(String recipeListEntry, String property, ClassLoader classLoader) {
        String yaml = "type: specs.openrewrite.org/v1beta/recipe\n" +
                      "name: test.WithHostOptions\n" +
                      "displayName: With host options\n" +
                      "description: Declarative recipe whose list entry carries options.\n" +
                      (property.equals("preconditions") ? "preconditions:\n" + recipeListEntry + "\nrecipeList: []\n"
                              : "recipeList:\n" + recipeListEntry + "\n");
        YamlResourceLoader loader = new YamlResourceLoader(
                new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)),
                URI.create("rewrite.yml"),
                new Properties(),
                classLoader);
        List<DeclarativeRecipe> recipes = loader.listRecipes().stream()
                .map(r -> (DeclarativeRecipe) r)
                .collect(Collectors.toList());
        assertThat(recipes).hasSize(1);
        return recipes.get(0);
    }
}

/**
 * Top-level, not nested: a nested class defined by a second loader would disagree with its enclosing class on
 * the InnerClasses attribute. Reflective construction cannot satisfy non-empty options (the only constructor takes
 * no parameters), so RecipeLoader falls back to Jackson, which binds the public field and resolves @c by name.
 */
class JacksonOnlyHostRecipe extends Recipe {
    public String oldModule;

    @Override
    public String getName() {
        return "org.openrewrite.javascript.change-import";
    }

    @Override
    public String getDisplayName() {
        return "Jackson-only stand-in";
    }

    @Override
    public String getDescription() {
        return "Stand-in constructible only through Jackson.";
    }
}
