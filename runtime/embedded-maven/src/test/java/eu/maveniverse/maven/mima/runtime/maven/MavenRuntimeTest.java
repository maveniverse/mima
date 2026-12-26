/*
 * Copyright (c) 2023-2026 Maveniverse Org.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License v2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-v20.html
 */
package eu.maveniverse.maven.mima.runtime.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import eu.maveniverse.maven.mima.context.HTTPProxy;
import org.apache.maven.settings.Proxy;
import org.apache.maven.settings.crypto.SettingsDecrypter;
import org.apache.maven.settings.crypto.SettingsDecryptionResult;
import org.codehaus.plexus.PlexusContainer;
import org.codehaus.plexus.component.repository.exception.ComponentLookupException;
import org.eclipse.aether.RepositorySystem;
import org.junit.jupiter.api.Test;

class MavenRuntimeTest {
    private final PlexusContainer container = mock(PlexusContainer.class);

    private final MavenRuntime runtime = new MavenRuntime(mock(RepositorySystem.class), container, () -> null, null);

    private static Proxy proxy(String password) {
        Proxy proxy = new Proxy();
        proxy.setHost("proxy.example.com");
        proxy.setUsername("user");
        proxy.setPassword(password);
        return proxy;
    }

    @Test
    void httpProxyPasswordIsDecrypted() throws Exception {
        SettingsDecryptionResult result = mock(SettingsDecryptionResult.class);
        when(result.getProxy()).thenReturn(proxy("plain"));
        SettingsDecrypter decrypter = mock(SettingsDecrypter.class);
        when(decrypter.decrypt(any())).thenReturn(result);
        when(container.lookup(SettingsDecrypter.class)).thenReturn(decrypter);

        HTTPProxy httpProxy = runtime.toHTTPProxy(proxy("{encrypted}"));
        assertEquals("proxy.example.com", httpProxy.getHost());
        assertEquals("plain", httpProxy.getData().get("password"));
    }

    @Test
    void httpProxyWithoutDecrypter() throws Exception {
        when(container.lookup(SettingsDecrypter.class))
                .thenThrow(new ComponentLookupException("none", SettingsDecrypter.class.getName(), "default"));

        assertEquals("as-is", runtime.toHTTPProxy(proxy("as-is")).getData().get("password"));
    }
}
