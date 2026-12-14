/*
 * Copyright 2022 Netflix, Inc.
 *
 *      Licensed under the Apache License, Version 2.0 (the "License");
 *      you may not use this file except in compliance with the License.
 *      You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 *      Unless required by applicable law or agreed to in writing, software
 *      distributed under the License is distributed on an "AS IS" BASIS,
 *      WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *      See the License for the specific language governing permissions and
 *      limitations under the License.
 */

package com.netflix.zuul.netty.ssl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.netflix.netty.common.ssl.ServerSslConfig;
import com.netflix.spectator.api.DefaultRegistry;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.ssl.OpenSslContextOption;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.SslHandler;
import io.netty.handler.ssl.SslProvider;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import io.netty.handler.ssl.util.SelfSignedCertificate;
import io.netty.util.ReferenceCountUtil;
import java.nio.channels.ClosedChannelException;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link BaseSslContextFactory}.
 */
class BaseSslContextFactoryTest {
    @Test
    void testDefaultSslProviderIsOpenSsl() {
        assertThat(BaseSslContextFactory.chooseSslProvider()).isEqualTo(SslProvider.OPENSSL);
    }

    @Test
    @SuppressWarnings("deprecation")
    void defaultContextSupportsPostQuantumAndClassicalNamedGroups() throws Exception {
        SelfSignedCertificate cert = new SelfSignedCertificate("localhost");
        SslContext serverContext = null;
        try {
            ServerSslConfig config = ServerSslConfig.builder()
                    .protocols(new String[] {"TLSv1.3"})
                    .ciphers(ServerSslConfig.getDefaultCiphers())
                    .certChainFile(cert.certificate())
                    .keyFile(cert.privateKey())
                    .build();

            BaseSslContextFactory factory = new BaseSslContextFactory(new DefaultRegistry(), config);
            serverContext = factory.createBuilderForServer().build();

            assertThat(handshakeSucceeded(serverContext, "X25519MLKEM768")).isTrue();
            assertThat(handshakeSucceeded(serverContext, "x25519")).isTrue();
            assertThat(handshakeSucceeded(serverContext, "secp256r1")).isTrue();
        } finally {
            ReferenceCountUtil.release(serverContext);
            cert.delete();
        }
    }

    @Test
    @SuppressWarnings("deprecation")
    void subclassCanOverrideNamedGroups() throws Exception {
        SelfSignedCertificate cert = new SelfSignedCertificate("localhost");
        SslContext serverContext = null;
        try {
            ServerSslConfig config = ServerSslConfig.builder()
                    .protocols(new String[] {"TLSv1.3"})
                    .ciphers(ServerSslConfig.getDefaultCiphers())
                    .certChainFile(cert.certificate())
                    .keyFile(cert.privateKey())
                    .build();

            BaseSslContextFactory factory = new BaseSslContextFactory(new DefaultRegistry(), config) {
                @Override
                protected String[] getNamedGroups() {
                    return new String[] {"secp256r1"};
                }
            };
            serverContext = factory.createBuilderForServer().build();

            assertThat(handshakeSucceeded(serverContext, "secp256r1")).isTrue();
            SslContext restrictedContext = serverContext;
            assertThatThrownBy(() -> handshakeSucceeded(restrictedContext, "X25519MLKEM768"))
                    .hasRootCauseInstanceOf(SSLHandshakeException.class)
                    .hasMessageContaining("NO_SHARED_GROUP");
        } finally {
            ReferenceCountUtil.release(serverContext);
            cert.delete();
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean handshakeSucceeded(SslContext serverContext, String clientNamedGroup) throws Exception {
        SslContext clientContext = SslContextBuilder.forClient()
                .sslProvider(SslProvider.OPENSSL)
                .protocols("TLSv1.3")
                .trustManager(InsecureTrustManagerFactory.INSTANCE)
                .option(OpenSslContextOption.GROUPS, new String[] {clientNamedGroup})
                .build();

        SslHandler clientHandler = clientContext.newHandler(ByteBufAllocator.DEFAULT);
        SslHandler serverHandler = serverContext.newHandler(ByteBufAllocator.DEFAULT);
        EmbeddedChannel clientChannel = new EmbeddedChannel(clientHandler);
        EmbeddedChannel serverChannel = new EmbeddedChannel(serverHandler);
        try {
            for (int step = 0; step < 50; step++) {
                clientChannel.runPendingTasks();
                serverChannel.runPendingTasks();

                boolean transferred = false;
                ByteBuf msg;
                while ((msg = clientChannel.readOutbound()) != null) {
                    serverChannel.writeInbound(msg);
                    transferred = true;
                }
                while ((msg = serverChannel.readOutbound()) != null) {
                    clientChannel.writeInbound(msg);
                    transferred = true;
                }

                if (clientHandler.handshakeFuture().isDone()
                        && serverHandler.handshakeFuture().isDone()) {
                    if (!serverHandler.handshakeFuture().isSuccess()) {
                        Throwable cause = serverHandler.handshakeFuture().cause();
                        if (cause instanceof Exception ex) {
                            throw ex;
                        }
                        throw new RuntimeException(cause);
                    }
                    if (!clientHandler.handshakeFuture().isSuccess()) {
                        Throwable cause = clientHandler.handshakeFuture().cause();
                        if (cause instanceof Exception ex) {
                            throw ex;
                        }
                        throw new RuntimeException(cause);
                    }
                    return true;
                }
                if (!transferred) {
                    Thread.sleep(10);
                }
            }
            throw new AssertionError("TLS handshake did not complete within 50 steps");
        } catch (ClosedChannelException e) {
            throw new SSLHandshakeException(e.getMessage());
        } finally {
            clientChannel.finishAndReleaseAll();
            serverChannel.finishAndReleaseAll();
            ReferenceCountUtil.release(clientContext);
        }
    }
}
