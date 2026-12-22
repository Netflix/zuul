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

package com.netflix.zuul.util;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.HttpContent;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;

class GzipperTest {

    private static String gunzipAndRelease(ByteBuf gzipped) throws Exception {
        try {
            byte[] bytes = new byte[gzipped.readableBytes()];
            gzipped.readBytes(bytes);
            try (GZIPInputStream gzis = new GZIPInputStream(new ByteArrayInputStream(bytes));
                    ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                gzis.transferTo(baos);
                return baos.toString(UTF_8);
            }
        } finally {
            gzipped.release();
        }
    }

    @Test
    void compressesOnlyTheReadableRegionOfAnArrayBackedBuffer() throws Exception {
        // An array-backed buffer whose readable region does not start at the beginning of the backing array.
        // The readable bytes are "hello"; reading from arrayOffset() alone would compress "XXXXh" instead.
        ByteBuf content = Unpooled.wrappedBuffer("XXXXhello".getBytes(UTF_8));
        content.skipBytes(4);
        assertThat(content.hasArray()).isTrue();
        assertThat(content.readerIndex()).isNotZero();

        Gzipper gzipper = new Gzipper();
        HttpContent chunk = new DefaultHttpContent(content);
        try {
            gzipper.write(chunk);
            gzipper.finish();

            assertThat(gunzipAndRelease(gzipper.getByteBuf())).isEqualTo("hello");
        } finally {
            chunk.release();
        }
    }

    @Test
    void compressesTheSameBytesRegardlessOfBufferBacking() throws Exception {
        // A direct buffer takes the copying branch, which has always honoured readerIndex. Both branches must
        // produce identical output for the same readable region.
        ByteBuf direct = Unpooled.directBuffer().writeBytes("XXXXhello".getBytes(UTF_8));
        direct.skipBytes(4);
        assertThat(direct.hasArray()).isFalse();

        Gzipper gzipper = new Gzipper();
        HttpContent chunk = new DefaultHttpContent(direct);
        try {
            gzipper.write(chunk);
            gzipper.finish();

            assertThat(gunzipAndRelease(gzipper.getByteBuf())).isEqualTo("hello");
        } finally {
            chunk.release();
        }
    }

    @Test
    void writeDoesNotTakeOwnershipOfTheChunk() {
        // Ownership stays with the caller. A chunk decoded by Netty may share its reference count with the
        // codec's cumulation buffer, so releasing it here would deallocate that buffer mid-response.
        Gzipper gzipper = new Gzipper();
        HttpContent chunk = new DefaultHttpContent(Unpooled.wrappedBuffer("hello".getBytes(UTF_8)));

        gzipper.write(chunk);

        assertThat(chunk.refCnt()).isEqualTo(1);
        chunk.release();
        gzipper.getByteBuf().release();
    }

    @Test
    void compressesMultipleChunksIntoASingleStream() throws Exception {
        Gzipper gzipper = new Gzipper();
        for (String part : new String[] {"abcd", "efgh"}) {
            HttpContent chunk = new DefaultHttpContent(Unpooled.wrappedBuffer(part.getBytes(UTF_8)));
            gzipper.write(chunk);
            chunk.release();
        }
        gzipper.finish();

        assertThat(gunzipAndRelease(gzipper.getByteBuf())).isEqualTo("abcdefgh");
    }
}
