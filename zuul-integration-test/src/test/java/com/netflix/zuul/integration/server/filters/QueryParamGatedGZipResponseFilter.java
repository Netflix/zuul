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

package com.netflix.zuul.integration.server.filters;

import com.netflix.zuul.Filter;
import com.netflix.zuul.context.CommonContextKeys;
import com.netflix.zuul.filters.FilterType;
import com.netflix.zuul.filters.common.GZipResponseFilter;
import com.netflix.zuul.message.http.HttpResponseMessage;

/**
 * Runs {@link GZipResponseFilter} only for requests with {@code gzipResponse=true}, so that other integration tests
 * are unaffected. Gzip is forced through {@link CommonContextKeys#OVERRIDE_GZIP_REQUESTED} rather than the client's
 * Accept-Encoding, because WireMock would otherwise compress the origin response itself and the filter would skip it.
 */
@Filter(order = 110, type = FilterType.OUTBOUND)
public class QueryParamGatedGZipResponseFilter extends GZipResponseFilter {
    @Override
    public boolean shouldFilter(HttpResponseMessage response) {
        if (!response.getInboundRequest().getQueryParams().contains("gzipResponse", "true")) {
            return false;
        }
        response.getContext().set(CommonContextKeys.OVERRIDE_GZIP_REQUESTED, true);
        return super.shouldFilter(response);
    }
}
