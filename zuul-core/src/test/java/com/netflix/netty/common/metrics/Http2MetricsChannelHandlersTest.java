/*
 * Copyright 2026 Netflix, Inc.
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

package com.netflix.netty.common.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.netflix.spectator.api.DefaultRegistry;
import com.netflix.spectator.api.Registry;
import com.netflix.spectator.api.Tag;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http2.DefaultHttp2GoAwayFrame;
import io.netty.handler.codec.http2.DefaultHttp2PingFrame;
import io.netty.handler.codec.http2.DefaultHttp2ResetFrame;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class Http2MetricsChannelHandlersTest {

    private Registry registry;
    private EmbeddedChannel channel;

    @BeforeEach
    void setup() {
        registry = new DefaultRegistry();
        Http2MetricsChannelHandlers handlers = new Http2MetricsChannelHandlers(registry, "server", "http2-test");
        channel = new EmbeddedChannel(handlers.inbound(), handlers.outbound());
    }

    @AfterEach
    void teardown() {
        channel.finishAndReleaseAll();
    }

    @ParameterizedTest
    @CsvSource({
        "0, NO_ERROR",
        "8, CANCEL",
        "13, HTTP_1_1_REQUIRED",
        "14, unknown",
        "4294966394, unknown",
        "4294967295, unknown"
    })
    void errorCodesAreTaggedBySpecNameOrUnknown(long code, String expectedTag) {
        channel.pipeline().fireUserEventTriggered(new DefaultHttp2ResetFrame(code));
        channel.writeInbound(new DefaultHttp2GoAwayFrame(code));
        channel.writeOutbound(new DefaultHttp2ResetFrame(code));

        assertThat(errorCodeTags("server.http2.frame.inbound")).containsExactly(expectedTag, expectedTag);
        assertThat(errorCodeTags("server.http2.frame.outbound")).containsExactly(expectedTag);
    }

    @Test
    void framesWithoutAnErrorCodeAreTaggedMinusOne() {
        channel.writeInbound(new DefaultHttp2PingFrame(1L));

        assertThat(errorCodeTags("server.http2.frame.inbound")).containsExactly("-1");
    }

    private List<String> errorCodeTags(String counterName) {
        return registry.counters()
                .filter(c -> c.id().name().equals(counterName))
                .flatMap(c -> StreamSupport.stream(c.id().tags().spliterator(), false))
                .filter(tag -> tag.key().equals("error_code"))
                .map(Tag::value)
                .toList();
    }
}
