/*
 * Copyright 2020 Netflix, Inc.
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

package com.netflix.zuul.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.netflix.config.ConfigurationManager;
import com.netflix.spectator.api.DefaultRegistry;
import com.netflix.spectator.api.Registry;
import com.netflix.spectator.api.histogram.PercentileTimer;
import com.netflix.zuul.Attrs;
import com.netflix.zuul.netty.server.Server;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

class ConnTimerTest {
    @Test
    void record() {
        EmbeddedChannel chan = new EmbeddedChannel();
        Attrs attrs = Attrs.newInstance();
        chan.attr(Server.CONN_DIMENSIONS).set(attrs);
        Registry registry = new DefaultRegistry();
        ConnTimer timer = ConnTimer.install(chan, registry, registry.createId("foo"));

        timer.record(1000L, "start");
        timer.record(2000L, "middle");
        Attrs.newKey("bar").put(attrs, "baz");
        timer.record(4000L, "end");

        PercentileTimer meter1 = PercentileTimer.get(registry, registry.createId("foo.start-middle"));
        assertThat(meter1).isNotNull();
        assertThat(meter1.totalTime()).isEqualTo(1000L);

        PercentileTimer meter2 = PercentileTimer.get(registry, registry.createId("foo.middle-end", "bar", "baz"));
        assertThat(meter2).isNotNull();
        assertThat(meter2.totalTime()).isEqualTo(2000L);

        PercentileTimer meter3 = PercentileTimer.get(registry, registry.createId("foo.start-end", "bar", "baz"));
        assertThat(meter3).isNotNull();
        assertThat(meter3.totalTime()).isEqualTo(3000L);
    }

    @Test
    void preciseTimingRecordsEachDurationOncePerMetric() {
        var config = ConfigurationManager.getConfigInstance();
        String key = "zuul.conn.precise_timing";
        Object previous = config.getProperty(key);
        EmbeddedChannel chan = new EmbeddedChannel();
        try {
            config.setProperty(key, true);
            chan.attr(Server.CONN_DIMENSIONS).set(Attrs.newInstance());
            Registry registry = new DefaultRegistry();
            ConnTimer timer = ConnTimer.install(chan, registry, registry.createId("foo", "region", "west"));

            timer.record(1000L, "start");
            timer.record(5000L, "end");

            assertThat(registry.timer("foo.start-end", "region", "west").count())
                    .isEqualTo(1L);
            assertThat(registry.timer("foo.pct.start-end", "region", "west").count())
                    .isEqualTo(1L);
        } finally {
            chan.finishAndReleaseAll();
            if (previous == null) {
                config.clearProperty(key);
            } else {
                config.setProperty(key, previous);
            }
        }
    }
}
