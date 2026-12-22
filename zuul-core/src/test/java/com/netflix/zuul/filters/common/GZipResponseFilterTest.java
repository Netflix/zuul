/*
 * Copyright 2019 Netflix, Inc.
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

package com.netflix.zuul.filters.common;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.netflix.zuul.context.SessionContext;
import com.netflix.zuul.message.Headers;
import com.netflix.zuul.message.http.HttpHeaderNames;
import com.netflix.zuul.message.http.HttpRequestMessage;
import com.netflix.zuul.message.http.HttpResponseMessage;
import com.netflix.zuul.message.http.HttpResponseMessageImpl;
import io.netty.buffer.AdaptiveByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.DefaultLastHttpContent;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpContent;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GZipResponseFilterTest {
    private final SessionContext context = new SessionContext();
    private final Headers originalRequestHeaders = new Headers();

    @Mock
    private HttpRequestMessage request;

    @Mock
    private HttpRequestMessage originalRequest;

    GZipResponseFilter filter;
    HttpResponseMessage response;

    @BeforeEach
    void setup() {
        // when(request.getContext()).thenReturn(context);
        when(originalRequest.getHeaders()).thenReturn(originalRequestHeaders);

        filter = Mockito.spy(new GZipResponseFilter());
        response = new HttpResponseMessageImpl(context, request, 99);
        response.getHeaders().set(HttpHeaderNames.CONTENT_TYPE, "text/html");
        when(response.getInboundRequest()).thenReturn(originalRequest);
    }

    @Test
    void prepareResponseBody_NeedsGZipping() throws Exception {
        originalRequestHeaders.set("Accept-Encoding", "gzip");

        byte[] originBody = "blah".getBytes(UTF_8);
        response.getHeaders().set("Content-Length", Integer.toString(originBody.length));
        Mockito.when(filter.isRightSizeForGzip(response)).thenReturn(true); // Force GZip for small response
        response.setHasBody(true);
        assertThat(filter.shouldFilter(response)).isTrue();

        HttpResponseMessage result = filter.apply(response);
        // The filter chain runner owns the chunks it hands to the filter and releases them itself,
        // so mirror that here rather than letting the filter release them.
        HttpContent chunk1 = new DefaultHttpContent(Unpooled.wrappedBuffer(originBody));
        HttpContent hc1 = filter.processContentChunk(response, chunk1);
        chunk1.release();
        HttpContent chunk2 = new DefaultLastHttpContent();
        HttpContent hc2 = filter.processContentChunk(response, chunk2);
        chunk2.release();
        byte[] body = new byte[hc1.content().readableBytes() + hc2.content().readableBytes()];
        int hc1Len = hc1.content().readableBytes();
        int hc2Len = hc2.content().readableBytes();
        hc1.content().readBytes(body, 0, hc1Len);
        hc2.content().readBytes(body, hc1Len, hc2Len);

        String bodyStr;
        // Check body is a gzipped version of the origin body.
        try (ByteArrayInputStream bais = new ByteArrayInputStream(body);
                GZIPInputStream gzis = new GZIPInputStream(bais);
                ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            int b;
            while ((b = gzis.read()) != -1) {
                baos.write(b);
            }
            bodyStr = baos.toString("UTF-8");
        }
        assertThat(bodyStr).isEqualTo("blah");
        assertThat(result.getHeaders().getFirst("Content-Encoding")).isEqualTo("gzip");

        // Check Content-Length header has been removed
        assertThat(result.getHeaders().getAll("Content-Length").size()).isEqualTo(0);
    }

    @Test
    void prepareResponseBody_NeedsGZipping_gzipDeflate() throws Exception {
        originalRequestHeaders.set("Accept-Encoding", "gzip,deflate");

        byte[] originBody = "blah".getBytes(UTF_8);
        response.getHeaders().set("Content-Length", Integer.toString(originBody.length));
        Mockito.when(filter.isRightSizeForGzip(response)).thenReturn(true); // Force GZip for small response
        response.setHasBody(true);
        assertThat(filter.shouldFilter(response)).isTrue();

        HttpResponseMessage result = filter.apply(response);
        // The filter chain runner owns the chunks it hands to the filter and releases them itself,
        // so mirror that here rather than letting the filter release them.
        HttpContent chunk1 = new DefaultHttpContent(Unpooled.wrappedBuffer(originBody));
        HttpContent hc1 = filter.processContentChunk(response, chunk1);
        chunk1.release();
        HttpContent chunk2 = new DefaultLastHttpContent();
        HttpContent hc2 = filter.processContentChunk(response, chunk2);
        chunk2.release();
        byte[] body = new byte[hc1.content().readableBytes() + hc2.content().readableBytes()];
        int hc1Len = hc1.content().readableBytes();
        int hc2Len = hc2.content().readableBytes();
        hc1.content().readBytes(body, 0, hc1Len);
        hc2.content().readBytes(body, hc1Len, hc2Len);

        String bodyStr;
        // Check body is a gzipped version of the origin body.
        try (ByteArrayInputStream bais = new ByteArrayInputStream(body);
                GZIPInputStream gzis = new GZIPInputStream(bais);
                ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            int b;
            while ((b = gzis.read()) != -1) {
                baos.write(b);
            }
            bodyStr = baos.toString("UTF-8");
        }
        assertThat(bodyStr).isEqualTo("blah");
        assertThat(result.getHeaders().getFirst("Content-Encoding")).isEqualTo("gzip");

        // Check Content-Length header has been removed
        assertThat(result.getHeaders().getAll("Content-Length").size()).isEqualTo(0);
    }

    @Test
    void prepareResponseBody_alreadyZipped() throws Exception {
        originalRequestHeaders.set("Accept-Encoding", "gzip,deflate");

        byte[] originBody = "blah".getBytes(UTF_8);
        response.getHeaders().set("Content-Length", Integer.toString(originBody.length));
        response.getHeaders().set("Content-Type", "application/json");
        response.getHeaders().set("Content-Encoding", "gzip");
        response.setHasBody(true);
        assertThat(filter.shouldFilter(response)).isFalse();
    }

    @Test
    void prepareResponseBody_alreadyDeflated() throws Exception {
        originalRequestHeaders.set("Accept-Encoding", "gzip,deflate");

        byte[] originBody = "blah".getBytes(UTF_8);
        response.getHeaders().set("Content-Length", Integer.toString(originBody.length));
        response.getHeaders().set("Content-Type", "application/json");
        response.getHeaders().set("Content-Encoding", "deflate");
        response.setHasBody(true);
        assertThat(filter.shouldFilter(response)).isFalse();
    }

    @Test
    void prepareResponseBody_NeedsGZipping_butTooSmall() throws Exception {
        originalRequestHeaders.set("Accept-Encoding", "gzip");
        byte[] originBody = "blah".getBytes(UTF_8);
        response.getHeaders().set("Content-Length", Integer.toString(originBody.length));
        response.setHasBody(true);
        assertThat(filter.shouldFilter(response)).isFalse();
    }

    @Test
    void processContentChunkDoesNotReleaseTheChunkItWasGiven() {
        originalRequestHeaders.set("Accept-Encoding", "gzip");
        response.getHeaders().set("Transfer-Encoding", "chunked");
        response.setHasBody(true);
        assertThat(filter.shouldFilter(response)).isTrue();
        filter.apply(response);

        // Ownership of the chunk stays with the filter chain runner, which releases exactly one reference of it.
        // A chunk decoded by Netty may share its reference count with the codec's cumulation buffer, so a filter
        // releasing it as well would deallocate that buffer mid-response.
        HttpContent chunk = new DefaultHttpContent(Unpooled.wrappedBuffer("blah".getBytes(UTF_8)));
        HttpContent gzipped = filter.processContentChunk(response, chunk);

        assertThat(gzipped).isNotSameAs(chunk);
        assertThat(chunk.refCnt()).isEqualTo(1);

        chunk.release();
        gzipped.release();
    }

    @Test
    void chunkedOriginResponseIsFullyGzippedWhileCodecStillDecodes() throws Exception {
        originalRequestHeaders.set("Accept-Encoding", "gzip");
        response.getHeaders().set("Transfer-Encoding", "chunked");
        response.setHasBody(true);
        assertThat(filter.shouldFilter(response)).isTrue();
        filter.apply(response);

        // Drive a real origin-side HttpClientCodec so the chunks handed to the filter are what Netty actually
        // produces: retained slices of the decoder's cumulation buffer, sharing their reference count with it.
        EmbeddedChannel origin = new EmbeddedChannel(new HttpClientCodec());
        // Pin the allocator rather than relying on the JVM default. Only a pooled allocator hands out slices with
        // an independent reference count; with the adaptive allocator Netty 4.2 defaults to, the slice shares its
        // count with the cumulation buffer, which is what makes over-releasing a chunk fatal. Without this the
        // test would silently stop covering the regression under -Dio.netty.allocator.type=pooled.
        origin.config().setAllocator(new AdaptiveByteBufAllocator());
        origin.writeOutbound(new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/"));
        origin.releaseOutbound();

        // Deliberately split mid-chunk so the decoder must keep its cumulation buffer alive across reads.
        // Over-releasing a processed chunk deallocates that buffer and the rest of the response is lost.
        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: text/plain\r\n"
                + "Transfer-Encoding: chunked\r\n"
                + "\r\n"
                + "4\r\nabcd\r\n"
                + "4\r\nef";
        String tail = "gh\r\n0\r\n\r\n";

        ByteArrayOutputStream gzippedBody = new ByteArrayOutputStream();
        origin.writeInbound(Unpooled.copiedBuffer(head.getBytes(UTF_8)));
        drainThroughFilter(origin, gzippedBody);
        origin.writeInbound(Unpooled.copiedBuffer(tail.getBytes(UTF_8)));
        drainThroughFilter(origin, gzippedBody);

        assertThat(origin.finish()).isFalse();

        byte[] body;
        try (GZIPInputStream gzis = new GZIPInputStream(new ByteArrayInputStream(gzippedBody.toByteArray()));
                ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            gzis.transferTo(baos);
            body = baos.toByteArray();
        }
        assertThat(new String(body, UTF_8)).isEqualTo("abcdefgh");
    }

    @Test
    void prepareChunkedEncodedResponseBody_NeedsGZipping() throws Exception {
        originalRequestHeaders.set("Accept-Encoding", "gzip");
        response.getHeaders().set("Transfer-Encoding", "chunked");
        response.setHasBody(true);
        assertThat(filter.shouldFilter(response)).isTrue();
    }

    /**
     * Reads everything the origin codec has decoded so far, runs each content chunk through the filter and
     * releases the single reference owned by the caller, exactly as the filter chain runner does.
     */
    private void drainThroughFilter(EmbeddedChannel origin, ByteArrayOutputStream gzippedBody) {
        Object msg;
        while ((msg = origin.readInbound()) != null) {
            if (!(msg instanceof HttpContent chunk)) {
                continue;
            }
            HttpContent gzipped = filter.processContentChunk(response, chunk);
            chunk.release();
            byte[] bytes = new byte[gzipped.content().readableBytes()];
            gzipped.content().readBytes(bytes);
            gzippedBody.writeBytes(bytes);
            gzipped.release();
        }
    }
}
