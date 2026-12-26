/*
 * Copyright (c) 2023-2026 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.mima.runtime.standalonestatic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.maveniverse.maven.mima.context.Context;
import eu.maveniverse.maven.mima.context.ContextOverrides;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import org.eclipse.aether.ConfigurationProperties;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.repository.RepositoryPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies that user {@code settings.xml} is honored. All tests are offline (nothing is resolved).
 */
public class SettingsXmlTest {
    private static final String THREADS = "aether.connector.basic.threads";

    private static final String SERVER = "<servers><server><id>repo</id><configuration>"
            + "<httpHeaders><property><name>X-Foo</name><value>bar</value></property></httpHeaders>"
            + "<connectTimeout>1234</connectTimeout></configuration></server></servers>";

    @TempDir
    Path userHome;

    private ContextOverrides.Builder overrides(String settings) throws IOException {
        write("settings.xml", "<settings>" + settings + "</settings>");
        return ContextOverrides.create()
                .withUserSettings(true)
                .withMavenUserHomeOverride(userHome)
                .withLocalRepositoryOverride(userHome.resolve("repository"));
    }

    private void write(String name, String content) throws IOException {
        Files.write(userHome.resolve(name), content.getBytes(StandardCharsets.UTF_8));
    }

    private static Context create(ContextOverrides.Builder overrides) {
        return new StandaloneStaticRuntime().create(overrides.build());
    }

    private static String proxy(String id, boolean active, String extra) {
        return "<proxy><id>" + id + "</id><active>" + active + "</active><protocol>http</protocol><host>" + id
                + ".example.com</host><port>8080</port>" + extra + "</proxy>";
    }

    private static String profile(String content) {
        return "<profiles><profile><id>p</id>" + content + "</profile></profiles>"
                + "<activeProfiles><activeProfile>p</activeProfile></activeProfiles>";
    }

    private static RemoteRepository httpRepository() {
        return new RemoteRepository.Builder("repo", "default", "http://repo.example.com/").build();
    }

    @Test
    void inactiveProxyIsNotUsed() throws IOException {
        try (Context context = create(overrides("<proxies>" + proxy("inactive", false, "") + "</proxies>")
                .repositories(Collections.singletonList(httpRepository())))) {
            assertNull(context.remoteRepositories().get(0).getProxy());
            assertNull(context.httpProxy());
        }
    }

    @Test
    void activeProxyIsUsedEvenIfInactiveIsFirst() throws IOException {
        try (Context context =
                create(overrides("<proxies>" + proxy("inactive", false, "") + proxy("active", true, "") + "</proxies>")
                        .repositories(Collections.singletonList(httpRepository())))) {
            assertEquals(
                    "active.example.com",
                    context.remoteRepositories().get(0).getProxy().getHost());
            assertEquals("active.example.com", context.httpProxy().getHost());
        }
    }

    @Test
    void httpProxyPasswordIsDecrypted() throws IOException {
        // master password is "secret"
        write(
                "settings-security.xml",
                "<settingsSecurity><master>{P8rgcUTZPzQH2RqE0DEC2iydOMk0bdnA7uyONZ6VnTQ=}</master></settingsSecurity>");
        try (Context context = create(overrides("<proxies>"
                + proxy(
                        "active",
                        true,
                        "<username>user</username>"
                                + "<password>{BnJray6RajsHJ1EO0G6owUQBV3DNG/bWKiyipdTKeyA=}</password>")
                + "</proxies>"))) {
            assertEquals("user", context.httpProxy().getData().get("username"));
            assertEquals("server-secret", context.httpProxy().getData().get("password"));
        }
    }

    @Test
    void customizeKeepsServerConfiguration() throws IOException {
        try (Context context = create(overrides(SERVER))) {
            // customization based on effective overrides, and on brand-new overrides, and nested
            try (Context derived = context.customize(
                            context.contextOverrides().toBuilder().offline(true).build());
                    Context fresh = context.customize(
                            ContextOverrides.create().offline(true).build());
                    Context nested = derived.customize(derived.contextOverrides().toBuilder()
                            .offline(false)
                            .build())) {
                for (Context c : new Context[] {context, derived, fresh, nested}) {
                    Map<String, Object> config = c.repositorySystemSession().getConfigProperties();
                    assertEquals(
                            Collections.singletonMap("X-Foo", "bar"),
                            config.get(ConfigurationProperties.HTTP_HEADERS + ".repo"));
                    assertEquals(1234, config.get(ConfigurationProperties.CONNECT_TIMEOUT + ".repo"));
                    assertNotNull(config.get(ConfigurationProperties.USER_AGENT));
                }
            }
        }
    }

    @Test
    void customizeCanChangeAndRemoveConfiguration() throws IOException {
        String timeout = ConfigurationProperties.CONNECT_TIMEOUT + ".repo";
        try (Context context =
                create(overrides(SERVER).configProperties(Collections.singletonMap("user.supplied", "value")))) {
            assertEquals(
                    "value",
                    context.repositorySystemSession().getConfigProperties().get("user.supplied"));
            try (Context derived = context.customize(ContextOverrides.create()
                    .configProperties(Collections.singletonMap(timeout, 5))
                    .build())) {
                Map<String, Object> config = derived.repositorySystemSession().getConfigProperties();
                assertEquals(5, config.get(timeout));
                assertFalse(config.containsKey("user.supplied"));
            }
        }
    }

    @Test
    void profilePropertiesConfigureResolver() throws IOException {
        String settings = profile("<properties><" + THREADS + ">7</" + THREADS + "></properties>");
        try (Context context = create(overrides(settings))) {
            assertEquals(
                    "7", context.repositorySystemSession().getConfigProperties().get(THREADS));
            try (Context derived =
                    context.customize(context.contextOverrides().toBuilder().build())) {
                assertEquals(
                        "7",
                        derived.repositorySystemSession().getConfigProperties().get(THREADS));
            }
        }
        // overrides win over profile
        try (Context context = create(overrides(settings).userProperties(Collections.singletonMap(THREADS, "3")))) {
            assertEquals(
                    "3", context.repositorySystemSession().getConfigProperties().get(THREADS));
        }
        try (Context context = create(overrides(settings).configProperties(Collections.singletonMap(THREADS, "3")))) {
            assertEquals(
                    "3", context.repositorySystemSession().getConfigProperties().get(THREADS));
        }
    }

    @Test
    void profileRepositoryPoliciesAreHonored() throws IOException {
        String settings = profile("<repositories><repository><id>repo</id><url>http://repo.example.com/</url>"
                + "<releases><updatePolicy>never</updatePolicy><checksumPolicy>fail</checksumPolicy></releases>"
                + "<snapshots><enabled>true</enabled></snapshots></repository></repositories>");
        try (Context context =
                create(overrides(settings).addRepositoriesOp(ContextOverrides.AddRepositoriesOp.APPEND))) {
            RemoteRepository repository = context.remoteRepositories().stream()
                    .filter(r -> "repo".equals(r.getId()))
                    .findFirst()
                    .get();
            assertEquals(
                    new RepositoryPolicy(
                            true, RepositoryPolicy.UPDATE_POLICY_NEVER, RepositoryPolicy.CHECKSUM_POLICY_FAIL),
                    repository.getPolicy(false));
            // unspecified: defaults
            assertEquals(
                    new RepositoryPolicy(
                            true, RepositoryPolicy.UPDATE_POLICY_DAILY, RepositoryPolicy.CHECKSUM_POLICY_WARN),
                    repository.getPolicy(true));
        }
    }

    @Test
    void offlineIsHonored() throws IOException {
        String settings = "<offline>true</offline>";
        try (Context context = create(overrides(settings))) {
            assertTrue(context.repositorySystemSession().isOffline());
        }
        // override wins
        try (Context context = create(overrides(settings).offline(false))) {
            assertFalse(context.repositorySystemSession().isOffline());
        }
    }
}
